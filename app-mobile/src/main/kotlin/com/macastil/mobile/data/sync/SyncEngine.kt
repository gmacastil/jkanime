package com.macastil.mobile.data.sync

import android.content.Context
import com.macastil.mobile.R
import com.macastil.mobile.data.local.FavoriteEntity
import com.macastil.mobile.data.local.LibraryRepository
import com.macastil.mobile.data.local.ProgressEntity
import com.macastil.mobile.data.local.SyncCredentialsEntity
import com.macastil.tv.model.normalizePairingCode
import com.macastil.tv.model.normalizeRecoveryKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

/**
 * Resultado de una sincronización.
 */
sealed interface SyncResult {
    data object NotPaired : SyncResult
    data object NotConfigured : SyncResult
    data class Success(val favorites: Int, val progress: Int) : SyncResult

    /**
     * [error] viaja aparte de [message] para que la pantalla pueda formatear el
     * texto con el idioma del perfil (`@StringRes`) en vez de con el del
     * Application que capturó el motor.
     */
    data class Failure(val message: String, val error: SyncException? = null) : SyncResult
}

/**
 * Motor de sincronización multi-dispositivo para app-mobile.
 */
class SyncEngine(
    private val library: LibraryRepository,
    private val client: SupabaseSyncClient,
    private val context: android.content.Context,
) {

    private val appScope = kotlinx.coroutines.CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Serializa los syncs. Sin esto, al abrir la app coinciden el de `onCreate`,
     * el de `onResume` y el de Home/Favoritos: dos pull+push intercalados se
     * pisan entre sí (uno empuja el estado viejo antes de haber visto lo que
     * bajó el otro) y la biblioteca queda a medias.
     */
    private val syncMutex = Mutex()

    /**
     * Marca (ms) del último sync automático reservado. Base del throttle de
     * [syncIfStaleInBackground]: navegar entre Home y Favoritos no dispara una
     * sincronización por cada pantalla.
     */
    private val lastAutoSyncAt = AtomicLong(0L)

    private fun currentCredentials(): SyncCredentials? {
        return runBlocking {
            library.getCredentials()?.let { SyncCredentials(it.code, it.token) }
        }
    }

    suspend fun createSpace(): SyncCredentials {
        val credentials = client.createSpace()
        runBlocking {
            library.setCredentials(credentials.code, credentials.token)
        }
        return credentials
    }

    suspend fun createPairingCode(): PairingCode {
        val credentials = currentCredentials()
            ?: throw SyncException(res = R.string.sync_msg_need_space)
        return client.newPairingCode(credentials)
    }

    suspend fun setRecoveryKey(recoveryKey: String): RecoveryKey {
        val credentials = currentCredentials()
            ?: throw SyncException(res = R.string.sync_msg_need_space)
        return client.setRecoveryKey(credentials, normalizeRecoveryKey(recoveryKey))
    }

    suspend fun joinSpace(pairingCode: String) {
        val credentials = client.joinWithCode(normalizePairingCode(pairingCode))
        runBlocking {
            library.setCredentials(credentials.code, credentials.token)
        }
    }

    suspend fun recoverSpace(recoveryKey: String) {
        val credentials = client.recoverWithKey(normalizeRecoveryKey(recoveryKey))
        runBlocking {
            library.setCredentials(credentials.code, credentials.token)
        }
    }

    suspend fun clearSpace() {
        runBlocking {
            library.clearCredentials()
        }
    }

    suspend fun syncNow(): SyncResult = syncMutex.withLock { doSync() }

    /**
     * Sync automático con throttle y single-flight.
     *
     * Reserva el turno de forma atómica **antes** de lanzar el trabajo, así que
     * varias llamadas seguidas (arranque + `onResume` + Home + Favoritos) no
     * encolan cuatro sincronizaciones: la primera gana y las demás se omiten
     * hasta que pasen [minIntervalMs]. El trabajo real corre en [appScope], de
     * vida del proceso, para que no se cancele al cambiar de pantalla.
     */
    fun syncIfStaleInBackground(
        context: android.content.Context,
        minIntervalMs: Long = AUTO_SYNC_INTERVAL_MS,
    ) {
        if (!tryReserveAutoSync(minIntervalMs)) return
        appScope.launch { runCatching { syncNow() } }
    }

    /**
     * Reserva el próximo sync automático si el anterior ya venció. Es
     * `compareAndSet` en bucle para que dos llamadas simultáneas no pasen
     * ambas la comprobación.
     */
    private fun tryReserveAutoSync(minIntervalMs: Long): Boolean {
        val now = System.currentTimeMillis()
        while (true) {
            val last = lastAutoSyncAt.get()
            if (last != 0L && now - last < minIntervalMs) return false
            if (lastAutoSyncAt.compareAndSet(last, now)) return true
        }
    }

    private suspend fun doSync(): SyncResult {
        val credentials = currentCredentials()
            ?: return SyncResult.NotPaired
        if (!client.isConfigured) return SyncResult.NotConfigured

        return runCatching {
            // 1) pull: traer la foto remota
            val remote = client.pull(credentials)

            // 2) merge local: last-write-wins por `updatedAt`, con tombstones
            remote.favorites.forEach { library.upsertFavorite(it) }
            remote.progress.forEach { library.upsertProgress(it) }

            // 3) push: subir la biblioteca ya mergeada (los tombstones viajan
            //    dentro de `getAllFavorites()` para borrar en los demás)
            val localFavorites = library.getAllFavorites()
            val localProgress = library.getAllProgress()
            client.push(credentials, localFavorites, localProgress)

            context.getSharedPreferences("jk-sync", android.content.Context.MODE_PRIVATE)
                .edit()
                .putLong("last_sync_at", System.currentTimeMillis())
                .apply()

            SyncResult.Success(
                favorites = localFavorites.count { it.deletedAt == null },
                progress = localProgress.size,
            )
        }.getOrElse {
            SyncResult.Failure(
                message = it.message ?: it::class.java.simpleName,
                error = it as? SyncException,
            )
        }
    }

    /** Compatibilidad: sync inmediato en background (arranque de la app). */
    fun syncInBackground(context: android.content.Context) {
        syncIfStaleInBackground(context, minIntervalMs = 0L)
    }

    companion object {
        /** Ventana del throttle para los sync disparados por navegación. */
        const val AUTO_SYNC_INTERVAL_MS = 60_000L
    }
}

/** Función de fábrica para crear el motor de sync. */
fun createSyncEngine(
    context: android.content.Context,
    library: LibraryRepository = LibraryRepository(context),
): SyncEngine {
    val client = createSyncClient(context)
    return SyncEngine(
        library = library,
        client = client,
        context = context,
    )
}
