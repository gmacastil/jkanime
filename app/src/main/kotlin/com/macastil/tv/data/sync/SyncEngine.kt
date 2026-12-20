package com.macastil.tv.data.sync

import android.content.Context
import com.macastil.tv.R
import com.macastil.tv.data.local.LibraryRepository
import com.macastil.tv.data.local.ProfileManager
import com.macastil.tv.model.normalizePairingCode
import com.macastil.tv.model.normalizeRecoveryKey
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

/**
 * Motor de sincronización: pull → merge local → push.
 *
 * El orden importa. Primero se trae lo remoto y se mergea en Room (gana el
 * `updatedAt` más nuevo), y solo después se empuja el estado local ya
 * mergeado. Si se empujara primero, un dispositivo con datos viejos
 * sobrescribiría cambios hechos en otro antes de haberlos visto.
 *
 * El push va protegido además del lado del servidor
 * (`where excluded.updated_at >= tabla.updated_at`), así que un push
 * concurrente nunca pisa algo más nuevo.
 *
 * **Multiusuario (F11):** las credenciales viven en el perfil activo
 * (`ProfileManager`); las de SharedPreferences quedan como modo legacy para
 * dispositivos sin perfiles. Al crear el primer perfil, el espacio hereda
 * automáticamente las credenciales legacy del dispositivo (claim).
 */
class SyncEngine(
    private val library: LibraryRepository,
    private val client: SupabaseSyncClient,
    private val store: SyncCredentialsStore,
    private val profiles: ProfileManager,
    // Solo para localizar mensajes de error que llegan a la UI (menú del
    // avatar / elección de sync), nunca para abrir pantallas.
    context: Context,
) {

    private val appContext = context.applicationContext

    /**
     * Serializa los syncs. Al arrancar coinciden el de `JkApp`, el de la puerta
     * de perfiles, el de `MainActivity` y el de Home: sin esto dos pull+push se
     * intercalan y uno empuja el estado viejo antes de ver lo que bajó el otro.
     */
    private val syncMutex = Mutex()

    /** Marca (ms) del último sync automático reservado; base del throttle. */
    private val lastAutoSyncAt = AtomicLong(0L)

    val isConfigured: Boolean get() = client.isConfigured

    /**
     * Credenciales vigentes: las del perfil activo; si el perfil aún no
     * tiene espacio, hereda las legacy del dispositivo (una sola vez); si no
     * hay perfil, las legacy directamente.
     */
    suspend fun currentCredentials(): SyncCredentials? {
        val profile = profiles.activeProfile() ?: return store.credentials
        val code = profile.spaceCode
        val token = profile.spaceToken
        if (code != null && token != null) return SyncCredentials(code, token)

        // Primer perfil del dispositivo: el espacio del dispositivo pasa a
        // ser del perfil y las credenciales legacy dejan de usarse.
        val legacy = store.credentials ?: return null
        profiles.setSpace(profile.id, legacy.code, legacy.token)
        store.credentials = null
        return legacy
    }

    /** Crea un espacio nuevo y lo guarda en el perfil activo (o en legacy). */
    suspend fun createSpace(): SyncCredentials {
        val credentials = client.createSpace()
        val profile = profiles.activeProfile()
        if (profile != null) {
            profiles.setSpace(profile.id, credentials.code, credentials.token)
        } else {
            store.credentials = credentials
        }
        return credentials
    }

    /** Genera un código temporal para vincular otro dispositivo. */
    suspend fun createPairingCode(): PairingCode {
        val credentials = currentCredentials()
            ?: throw IllegalStateException(appContext.getString(R.string.sync_device_not_linked))
        return client.newPairingCode(credentials)
    }

    suspend fun setRecoveryKey(recoveryKey: String): RecoveryKey {
        val credentials = currentCredentials()
            ?: throw IllegalStateException(appContext.getString(R.string.sync_device_not_linked))
        return client.setRecoveryKey(credentials, normalizeRecoveryKey(recoveryKey))
    }

    /**
     * Une este dispositivo a un espacio existente usando solo el código
     * temporal: el token lo entrega el servidor, nunca se teclea.
     */
    suspend fun joinSpace(pairingCode: String) {
        val credentials = client.joinWithCode(normalizePairingCode(pairingCode))
        val profile = profiles.activeProfile()
        if (profile != null) {
            profiles.setSpace(profile.id, credentials.code, credentials.token)
        } else {
            store.credentials = credentials
        }
    }

    suspend fun recoverSpace(recoveryKey: String) {
        val credentials = client.recoverWithKey(normalizeRecoveryKey(recoveryKey))
        val profile = profiles.activeProfile()
        if (profile != null) {
            profiles.setSpace(profile.id, credentials.code, credentials.token)
        } else {
            store.credentials = credentials
        }
    }

    /** Desvincula el espacio del perfil activo (los remotos no se borran). */
    suspend fun clearSpace() {
        val profile = profiles.activeProfile()
        if (profile != null) {
            profiles.clearSpace(profile.id)
        } else {
            store.credentials = null
        }
    }

    suspend fun syncNow(): SyncResult = syncMutex.withLock { doSync() }

    private suspend fun doSync(): SyncResult {
        val credentials = currentCredentials()
            ?: return SyncResult.NotPaired
        if (!client.isConfigured) return SyncResult.NotConfigured

        return runCatching {
            val remote = client.pull(credentials)

            // 1) Merge remoto antes de empujar (last-write-wins por updatedAt)
            remote.favorites.forEach { library.mergeFavorite(it) }
            remote.progress.forEach { library.mergeProgress(it) }

            // 2) Empujar biblioteca mergeada:
            //    - Favoritos: incluye tombstones para que se eliminen en otros dispositivos
            //    - Progreso: todos los registros
            client.push(
                credentials = credentials,
                favorites = library.favoritesForPush(),
                progress = library.allProgress(),
            )

            // 3) Registrar momento del sync (prefs para la UI + store del perfil)
            val now = System.currentTimeMillis()
            appContext.getSharedPreferences("jk-sync", Context.MODE_PRIVATE).edit()
                .putLong("last_sync_at", now)
                .apply()
            store.lastSyncAt = now
            SyncResult.Success(
                favorites = remote.favorites.count { it.deletedAt == null },
                progress = remote.progress.size,
            )
        }.getOrElse { SyncResult.Failure(it.message ?: it::class.java.simpleName) }
    }

    /**
     * Reserva el próximo sync automático si el anterior ya venció. Se usa
     * `compareAndSet` en bucle para que dos llamadas simultáneas no pasen
     * ambas la comprobación.
     */
    fun tryReserveAutoSync(minIntervalMs: Long): Boolean {
        val now = System.currentTimeMillis()
        while (true) {
            val last = lastAutoSyncAt.get()
            if (last != 0L && now - last < minIntervalMs) return false
            if (lastAutoSyncAt.compareAndSet(last, now)) return true
        }
    }

    /**
     * Refresca desde la nube sin empujar nada: favoritos (episodios emitidos)
     * y progreso hecho en otros dispositivos. Solo se ejecuta si hay
     * credenciales de sync configuradas. No bloquea la UI y se ignora
     * cualquier error (fail-open).
     */
    suspend fun syncFavoritesIfConfigured() {
        val credentials = currentCredentials() ?: return
        if (!client.isConfigured) return

        syncMutex.withLock {
            runCatching {
                val remote = client.pull(credentials)
                // Los contadores de emisión (last_aired/total/status) y el
                // progreso de otros dispositivos se mergean sin tocar el
                // updated_at del usuario (ver mergeFavorite).
                remote.favorites.forEach { library.mergeFavorite(it) }
                remote.progress.forEach { library.mergeProgress(it) }
            }.onFailure { /* fail-open: si falla, la app sigue con datos locales */ }
        }
    }

    companion object {
        /** Ventana del throttle para los sync disparados por navegación. */
        const val AUTO_SYNC_INTERVAL_MS = 60_000L
    }
}

sealed interface SyncResult {
    data class Success(val favorites: Int, val progress: Int) : SyncResult
    data class Failure(val message: String) : SyncResult
    data object NotPaired : SyncResult
    data object NotConfigured : SyncResult
}
