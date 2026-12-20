package com.macastil.mobile

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.macastil.mobile.data.local.AppLocale
import com.macastil.tv.ui.theme.JkTextSecondary
import com.macastil.mobile.ui.detail.DetailScreen
import com.macastil.mobile.ui.directorio.DirectorioScreen
import com.macastil.mobile.ui.favorites.FavoritesScreen
import com.macastil.mobile.ui.home.HomeScreen
import com.macastil.mobile.ui.player.PlayerScreen
import com.macastil.mobile.ui.sync.SyncScreen
import com.macastil.mobile.update.AppUpdate
import com.macastil.mobile.update.InstallLaunch
import com.macastil.mobile.update.UpdateManager
import com.macastil.tv.ui.theme.JkBackground
import com.macastil.tv.ui.theme.JkOrange
import com.macastil.tv.ui.theme.JkSurface
import com.macastil.tv.ui.theme.JkSurfaceHigh
import com.macastil.tv.ui.theme.JkTextPrimary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Pantallas de la app móvil.
 *
 * Navegación por estado propio (sin Navigation Compose): son 5 destinos
 * lineales y así se evita arrastrar el grafo de navegación y sus rutas.
 */
sealed interface Screen {
    data object Home : Screen
    data object Directorio : Screen
    data object Favorites : Screen
    data object Sync : Screen
    data class Detail(val slug: String) : Screen
    data class Player(
        val slug: String,
        val episodeNumber: Int,
        val episodeUrl: String,
        val episodeTitle: String,
    ) : Screen
}

class MainActivity : ComponentActivity() {

    /**
     * Contador de `onResume` observado por Compose: es el único momento en que
     * se puede lanzar el instalador tras volver de Ajustes, porque con la app
     * en segundo plano Android bloquea los inicios de actividad.
     */
    private var resumeTick by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeTick++
        // Al volver de background (o de otra app) se trae lo nuevo de la nube.
        // Throttle de 60 s dentro del motor: el arranque ya sincronizó.
        JkGraph.syncEngine.syncIfStaleInBackground(applicationContext)
    }

    /**
     * Idioma elegido en el perfil (AppLocale): hay que envolver el Context base
     * aquí, antes de que se resuelvan los recursos, igual que en la app TV.
     * Al cambiarlo desde el menú se recrea la activity para volver a pasar.
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase?.let { AppLocale.wrap(it) } ?: newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        JkGraph.init(applicationContext)
        // Paridad con la TV: al entrar al perfil se sincroniza en segundo plano
        // (en la TV lo dispara el gate de perfiles). Sin esto la biblioteca del
        // teléfono solo se actualizaba con el botón "Sincronizar ahora".
        JkGraph.syncEngine.syncInBackground(applicationContext)
        setContent {
            MaterialTheme(colorScheme = JkMobileColors) {
                var updateCheckRequests by remember { mutableIntStateOf(0) }
                var update by remember { mutableStateOf<AppUpdate?>(null) }
                var updateMessage by remember { mutableStateOf<String?>(null) }
                var checkingUpdate by remember { mutableStateOf(false) }
                var installingUpdate by remember { mutableStateOf(false) }
                var updateNeedsPermission by remember { mutableStateOf(false) }
                var updateError by remember { mutableStateOf<String?>(null) }
                val scope = rememberCoroutineScope()

                // Descarga el APK y lanza el instalador. Si el sistema aún no
                // permite instalar apps desconocidas, se abre Ajustes y el
                // diálogo queda en modo "Permitir" (ver el reintento de abajo).
                val startInstall: (AppUpdate, Boolean) -> Unit = { candidate, retry ->
                    installingUpdate = true
                    updateError = null
                    scope.launch {
                        try {
                            val result = if (retry) {
                                UpdateManager.installDownloaded(this@MainActivity, candidate)
                            } else {
                                UpdateManager.downloadAndInstall(this@MainActivity, candidate)
                            }
                            when (result) {
                                InstallLaunch.STARTED -> {
                                    installingUpdate = false
                                    updateNeedsPermission = false
                                    update = null
                                }
                                InstallLaunch.NEEDS_PERMISSION -> {
                                    installingUpdate = false
                                    updateNeedsPermission = true
                                }
                                InstallLaunch.NO_INSTALLER -> {
                                    installingUpdate = false
                                    updateError = getString(R.string.update_no_installer)
                                }
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            installingUpdate = false
                            updateError = error.message
                                ?: getString(R.string.update_start_error)
                        }
                    }
                }

                // Reintento al volver de Ajustes: el APK ya está descargado,
                // así que en cuanto el permiso aparece se instala solo. Tiene
                // que dispararse en onResume y no desde un bucle: lanzar el
                // instalador con la app en segundo plano lo bloquea Android
                // ("Background activity launch blocked") y la actualización se
                // perdería.
                LaunchedEffect(resumeTick) {
                    if (resumeTick == 0) return@LaunchedEffect
                    if (updateNeedsPermission && UpdateManager.canInstall(this@MainActivity)) {
                        updateNeedsPermission = false
                        update?.let { startInstall(it, true) }
                    }
                }

                // El disparador es un contador, no un booleano: con un booleano
                // el efecto se reiniciaba al ponerlo a `false` y **cancelaba su
                // propia comprobación**, así que `runCatching` recibía un
                // CancellationException y la pantalla mostraba siempre "no se
                // pudo comprobar si hay actualizaciones".
                LaunchedEffect(updateCheckRequests) {
                    if (updateCheckRequests == 0) return@LaunchedEffect
                    checkingUpdate = true
                    update = null
                    updateMessage = null
                    updateError = null
                    try {
                        val candidate = UpdateManager.check(this@MainActivity, force = true)
                        update = candidate
                        if (candidate == null) {
                            updateMessage = getString(R.string.update_none_available)
                        }
                    } catch (cancel: CancellationException) {
                        // La Activity se está yendo: no es un error de red.
                        throw cancel
                    } catch (error: Exception) {
                        updateError = getString(R.string.update_check_error)
                    } finally {
                        checkingUpdate = false
                    }
                }

                MobileApp(
                    onLanguageChanged = {
                        AppLocale.set(applicationContext, it)
                        recreate()
                    },
                    onCheckUpdate = {
                        // El menú dispara una comprobación forzada: no se
                        // aplica la ventana de caché de la comprobación inicial.
                        updateCheckRequests++
                    },
                )
                if (!checkingUpdate && (update != null || updateMessage != null || updateError != null)) {
                    MobileUpdateDialog(
                        update = update,
                        installing = installingUpdate,
                        needsPermission = updateNeedsPermission,
                        message = updateMessage ?: updateError,
                        onInstall = {
                            update?.let { startInstall(it, false) }
                        },
                        onDismiss = {
                            update = null
                            updateNeedsPermission = false
                            updateMessage = null
                            updateError = null
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MobileUpdateDialog(
    update: AppUpdate?,
    installing: Boolean,
    needsPermission: Boolean,
    message: String?,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = if (installing) ({}) else onDismiss,
        title = {
            Text(
                text = if (update != null) {
                    stringResource(R.string.update_new_version)
                } else {
                    stringResource(R.string.update_check_manual)
                },
            )
        },
        text = {
            Text(
                text = when {
                    update == null -> message.orEmpty()
                    installing -> stringResource(R.string.update_downloading)
                    needsPermission -> stringResource(R.string.update_permission_needed)
                    else ->
                        stringResource(R.string.update_version_label, update.versionName) +
                            "\n\n" + stringResource(R.string.update_body) +
                            // Un fallo del instalador se mostraba solo cuando no
                            // había actualización, así que parecía que el botón
                            // no hacía nada.
                            (message?.let { "\n\n$it" } ?: "")
                },
            )
        },
        confirmButton = {
            if (update != null) {
                TextButton(onClick = onInstall, enabled = !installing) {
                    Text(
                        when {
                            installing -> stringResource(R.string.update_downloading)
                            needsPermission -> stringResource(R.string.update_permission_action)
                            else -> stringResource(R.string.update_action)
                        },
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !installing) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

/**
 * Paleta de la app móvil. Se reutilizan los colores de `:core:ui` (los mismos
 * de la TV) sobre un esquema **oscuro** de Material3: `JkTextPrimary` y
 * `JkTextSecondary` están pensados para fondo oscuro y sobre el tema claro por
 * defecto quedaban casi invisibles.
 */
private val JkMobileColors = darkColorScheme(
    primary = JkOrange,
    onPrimary = Color(0xFF141414),
    background = JkBackground,
    onBackground = JkTextPrimary,
    surface = JkSurface,
    onSurface = JkTextPrimary,
    surfaceVariant = JkSurfaceHigh,
    onSurfaceVariant = JkTextSecondary,
)

@Composable
fun MobileApp(
    onLanguageChanged: (String) -> Unit = {},
    onCheckUpdate: () -> Unit = {},
) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }

    // Botón/gesto "atrás" de Android: cierra el reproductor y el detalle en
    // lugar de sacar al usuario de la app (síntoma reportado como "se sale").
    BackHandler(enabled = screen != Screen.Home) {
        screen = when (val current = screen) {
            is Screen.Player -> Screen.Detail(current.slug)
            is Screen.Detail -> Screen.Home
            else -> Screen.Home
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        when (val current = screen) {
            Screen.Home -> HomeScreen(
                onOpenDetail = { slug -> screen = Screen.Detail(slug) },
                onOpenFavorites = { screen = Screen.Favorites },
                onOpenDirectorio = { screen = Screen.Directorio },
                onOpenSync = { screen = Screen.Sync },
                onLanguageChanged = onLanguageChanged,
                onCheckUpdate = onCheckUpdate,
            )

            Screen.Directorio -> DirectorioScreen(
                onOpenDetail = { slug -> screen = Screen.Detail(slug) },
                onBack = { screen = Screen.Home },
            )

            Screen.Favorites -> FavoritesScreen(
                onOpenDetail = { slug -> screen = Screen.Detail(slug) },
                onBack = { screen = Screen.Home },
            )

            Screen.Sync -> SyncScreen(
                onBack = { screen = Screen.Home },
            )

            is Screen.Detail -> DetailScreen(
                slug = current.slug,
                onPlay = { slug, episodeNumber, episodeUrl, episodeTitle ->
                    screen = Screen.Player(slug, episodeNumber, episodeUrl, episodeTitle)
                },
                onBack = { screen = Screen.Home },
            )

            is Screen.Player -> PlayerScreen(
                slug = current.slug,
                episodeNumber = current.episodeNumber,
                episodeUrl = current.episodeUrl,
                episodeTitle = current.episodeTitle,
                onExit = { screen = Screen.Detail(current.slug) },
            )
        }
    }
}
