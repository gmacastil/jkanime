# jkanime (apps Android TV + móvil para jkanime.net)

## Descripción
Dos apps en el mismo repo, con el mismo scraping y parsers:

| App | Módulo | Paquete | UI |
|---|---|---|---|
| **JK TV** | `:app` | `com.macastil.tv` | Leanback + Compose for TV, D-pad |
| **JK Mobile** | `:app-mobile` | `com.macastil.mobile` | Compose Material3 táctil, vertical |

Listan "Programación", muestran detalle y capítulos, reproducen, guardan
favoritos/progreso y sincronizan con Supabase. La TV añade perfiles locales,
WorkManager de 6 h, Directorio, búsqueda y reproductor nativo HLS. Sideload
únicamente (sin Play Store, contenido no licenciado). Validación sin hardware:
emulador Android TV (`jktv`) y emulador de teléfono (`jkphone`).

- **Paquete TV: `com.macastil.tv`** (antes `net.jkanime.tv`; el cambio implica
  instalación nueva, no actualización — los datos se recuperan con Supabase).
- **Paquete móvil: `com.macastil.mobile`** (app independiente, instalable en
  paralelo con la de TV).
- **Versión centralizada y compartida** en `VERSION_NAME` de
  `gradle.properties` (actual `1.5.3`, versionCode derivado: `100 + nº de
  commits`). Cada versión = commit `X.Y.Z` + tag anotado `vX.Y.Z`, que publica
  **dos releases separados** (ver más abajo).

## Repositorio
`/data/codigo/jkanime` — remoto `https://github.com/gmacastil/jkanime.git`,
rama `main` (hay CI de GitHub Actions que compila con Java 21).
Último commit: `bdf8387` (1.5.3, fix del vídeo negro en móvil: documento
colapsado a 0 px) + tag `v1.5.3`. Antes `2765dd0` (1.5.2, modos de
sincronización de la TV en el móvil) + tag `v1.5.2`, `0b472a2` (1.5.1, bump)
sobre `0a87a4c` (app móvil al
nivel de la TV: menú con perfil/idioma/sync, reproductor usable, grilla
completa) + tag `v1.5.1`, y `1ac2c32` (1.5.0, fix del crash de la app móvil
por `key` duplicada en la grilla + iconos nuevos generados con
`tools/make-icons.py`). Antes `49c044f` (1.4.9, actualizador de TV con
releases separados), `7fce5c8` (app móvil operativa + releases por
dispositivo), `4ac525b` (1.4.8), `cb3de3d` (1.4.7), `f48a7a6` (1.4.1, F20
fix temblor de grilla), `08a6dcd` (F19), `f7e339e` (paginado real de capítulos),
`fd1aac5` (15 ajustes de interacción), `70c8236`/`a0dbece`/`45832f8`/
`4bcf3c9` (paquete `com.macastil.tv`, splash, versión centralizada, tests de
URLs, Java 21, fix Supabase en CI), `6c3e7ef` (F11.3), `9c5fe22` (F11.2),
`0d1044a` (F11.1), `73edea3` (F11), `2c3235f` (F10), `6a45989` (F9),
`4c8f2c4` (F8), `858423b` (F7), `5a9344d`/`21b47bb` (F6), `ff5d12e` (F5),
`a4290f1` (F4), `e0a6d9a` (bloqueo de anuncios), `41ce25e` (scaffold F0-F3).

## Releases separados por dispositivo (desde 1.4.8)
Un tag `vX.Y.Z` dispara `.github/workflows/release.yml`, que compila las dos
APKs y publica **dos releases**, cada uno con una sola APK:

| Tag | APK | Para |
|---|---|---|
| `vX.Y.Z-tv` | `jkanime-tv-X.Y.Z.apk` | Android TV (Leanback) |
| `vX.Y.Z-mobile` | `jkanime-mobile-X.Y.Z.apk` | teléfono / tablet |

Motivo: con un release único de dos assets, desde el celular se descargaba la
primera APK (la de TV, Leanback sin táctil) y la app "se trababa y se salía";
y el `UpdateManager` de la TV pedía `/releases/latest`, que podía ser el de
móvil. El job verifica con `aapt2 dump badging` que la de TV declara Leanback y
la móvil no, y aborta si se cruzan; los tags `-tv`/`-mobile` están excluidos
del disparador.

```bash
# publicar versión nueva
sed -i 's/^VERSION_NAME=.*/VERSION_NAME=X.Y.Z/' gradle.properties
git commit -am "feat(version): update VERSION_NAME to X.Y.Z" && git push origin main
git tag -a vX.Y.Z -m "jkanime X.Y.Z" && git push origin vX.Y.Z
gh run watch "$(gh run list --limit 1 --json databaseId -q '.[0].databaseId')" --exit-status
gh release list --limit 4
```

## Stack y decisiones de arquitectura
- Kotlin + Compose for TV (`androidx.tv:tv-material:1.1.0`), AGP 8.13.2,
  Gradle 8.14.3, Kotlin 2.2.20, compileSdk/targetSdk 36, minSdk 23.
- **Reproducción: WebView sobre el embed del servidor de terceros**, no
  ExoPlayer — los hosts (Streamwish, VOE, Filemoon, Vidhide...) no exponen
  MP4/m3u8, solo un player JS ofuscado por host que se rompe cada semana con
  un extractor dedicado.
- DI manual vía objeto `Graph` (sin Hilt).
- `core:model`, `core:network`, `data:catalog` son módulos JVM puros.
- **Reproductor híbrido:** `NativePlayer` (Media3/ExoPlayer) cuando el
  extractor resuelve un m3u8 directo; si no, `WebPlayer` (WebView). Ambos
  exponen las mismas callbacks (`onProgress`/`onEnded`/`onReady`), y el nativo
  además `onPlayingChanged` — **de ahí sale el estado real de pausa/play**.
- UI TV en `androidx.tv.material3` (no `androidx.compose.material3`); la app
  móvil sí usa `androidx.compose.material3` con tema oscuro propio.
- Cliente HTTP: rate limit 1 req/700ms + jitter, User-Agent de TV, cookie jar
  en memoria, extracción de token CSRF, cache con TTL y fail-open.
- Compose for TV: `FocusRequester` debe preceder a `.clickable(...)` en la
  cadena de `Modifier`, con reintento multi-frame (`withFrameNanos{}`) para
  el foco inicial.
- **`:app-mobile` es deliberadamente independiente de la TV en tres puntos:**
  1. **DI propia `JkGraph`** (objeto único por proceso) en vez de construir
     `JkanimeRepository()` dentro de cada composición — eso duplicaba el
     ViewModel y multiplicaba las peticiones.
  2. **Sin Room:** persiste en `SharedPreferences` + JSON con
     `kotlinx.serialization`. **KSP/Room no compila en este módulo** (falla el
     procesado de anotaciones), así que `LibraryRepository` móvil es una
     implementación aparte con `upsertFavorite`/`upsertProgress` (no
     `toggleFavorite`, ver trampas).
  3. **Reproductor:** `WebPlayer` copiado/adaptado del de TV (mismo
     `HOOK_SCRIPT` anti-anuncios y mismo `JkBridge`), sin `ExoPlayer` ni
     `NativePlayer`.
- Módulos compartidos: `:core:model`, `:core:network`, `:core:ui` y
  `:data:catalog` (parsers, DTOs, cliente HTTP). Todo el scraping es común.

## Build y validación (sin TV física → emulador)
```bash
cd /data/codigo/jkanime
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew :app:assembleDebug
# incremental: 1-3s

# APK de release firmada (keystore permanente) → dist/
set -a; . /tmp/opencode/ks.env; set +a
./tools/build-apk.sh --release
# dist/jkanimetv-<VERSION_NAME>-release-<timestamp>.apk
```
- SDK en `/data/codigo/android-sdk` (fuera del repo); adb:
  `/data/codigo/android-sdk/platform-tools/adb`.
- AVD `jktv` (`tv_1080p`, API 36, `android-tv x86_64`), gestionado por
  `tools/run-emulator.sh`. `/dev/kvm` accesible → corre a velocidad usable.
- **AVD móvil `jkphone`** (`pixel_6`, API 36, `system-images;android-36;default;x86_64`):
  ```bash
  emulator -avd jkphone -no-snapshot-save -no-boot-anim \
    -gpu swiftshader_indirect -no-audio &
  ADB=/data/codigo/android-sdk/platform-tools/adb
  $ADB install -r app-mobile/build/outputs/apk/debug/app-mobile-debug.apk
  $ADB shell am start -n com.macastil.mobile/.MainActivity
  ```
  Compilar: `./gradlew :app-mobile:assembleDebug` (debug) o
  `./gradlew :app-mobile:assembleRelease` (release, firma con keystore).
- Repro flow estándar vía adb:
  ```bash
  ADB=/data/codigo/android-sdk/platform-tools/adb
  $ADB install -r app/build/outputs/apk/debug/app-debug.apk
  $ADB shell am force-stop com.macastil.tv
  $ADB shell monkey -p com.macastil.tv -c android.intent.category.LEANBACK_LAUNCHER 1
  # Home: KEYCODE_DPAD_DOWN (foco primera card) → KEYCODE_DPAD_CENTER (Detail)
  # Detail: foco inicial en el último capítulo con progreso → KEYCODE_DPAD_CENTER
  # Player: el overlay arranca visible; DOWN entra al botón de pausa
  ```
- **Navegación determinista al header (F8/F9):** reiniciar → `DPAD_UP` cae en
  `☰` → `DPAD_RIGHT` va al campo de búsqueda (el header ya no tiene fila de
  botones; Animes/Donghuas/OVAs viven en el menú lateral). Teclas más rápidas
  que ~0.8 s se pierden.
- **Trampa de captura de pantalla**: `adb exec-out screencap -p` devuelve
  **negro solo en la superficie de vídeo del WebView** (la capa hardware no se
  captura). En pantallas Compose normales (Home, Detail, Sync, overlay del
  player) `screencap` funciona y da PNGs de ~700-800 KB — sirve para verificar
  colores muestreando píxeles con PIL (p. ej. insignia de capítulo visto
  `(61,220,132)` vs en curso `(255,107,53)`).
  Para el vídeo del player: no intentar capturarlo; verificar con
  `uiautomator dump` (posición/duración en los `text=`) o con el progreso
  guardado en Room.
- Anime de prueba: "Hyouken no Majutsushi ga Sekai wo Suberu II" (primera card
  del grid Home, 5 caps; el ep. 4 se fuerza `completed` en Room para verificar
  el verde). También "Kikansha no Mahou wa Tokubetsu desu 2nd Season" ep. 5.
  Servidores observados rotando entre Streamwish (`hgcloud.to`) →
  `vibuxer.com/e/<id>`, `hanerix.com/e/<id>`, `audinifer.com/e/<id>`.

## Bloqueo de anuncios/overlays en el reproductor (RESUELTO)
El reproductor WebView mostraba, tras ~100-180s de reproducción, un overlay
de imagen+botón de cierre (anuncio de contenido adulto) encima del `<video>`,
además de un falso "captcha" grande al cargar. **Root cause confirmado**: el
anuncio de imagen+cierre se pinta en un contexto invisible a TODO recorrido
de árbol DOM desde JS (`querySelectorAll` recursivo, bajando por
`shadowRoot`, por `iframe.contentDocument`) — probablemente un shadow root
`closed` o documento `srcdoc` fuera de alcance. Se descartó explícitamente
la hipótesis de "contexto JS destruido" con un heartbeat que corrió sin
interrupción 417+ segundos con el mismo ID de contexto, atravesando varios
ciclos de aparición del anuncio.

**Fix** (`WebPlayer.kt`, función `HOOK_SCRIPT`), tres capas:
1. `sweepOverlaysInDoc` (tree-walk): heurística de ancestro
   `position:fixed/absolute` + tamaño/`zIndex`, baja por shadow-DOM e
   iframes same-origin. Cubre el falso captcha y los iframes-tracker (0-2px).
2. Bloqueo de red en `shouldInterceptRequest`: listas `AD_HOSTS` (incluye
   `janitorprecisiontrio.com`, `subduepaler.cyou`, dominios "doorway" que
   rotan) y `AD_URL_PATTERNS` (`/sn/pr/`, `zoneid=`).
3. **`hitTestSweep`/`pierceElementAt`** (defensa principal): cada 1200ms
   recorre una grilla 14×10 de puntos sobre el viewport y pregunta a
   Chromium qué pinta realmente ahí con `document.elementFromPoint(x, y)`
   (lo mismo que un toque real), comparando el resultado "superficial" con
   el "perforado" (repitiendo la consulta dentro de shadow roots con
   retargeting y de iframes same-origin con traducción de coordenadas). Si
   difieren, el elemento superficial es el contenedor del anuncio y se
   elimina con `.remove()`. Esto encuentra el nodo real sin depender de
   recorrer el árbol en absoluto — técnica reutilizable para cualquier otro
   WebView con anuncios inyectados de forma similar.

Validado en dos pruebas de reproducción continua ≥200s (una de 417s) sin
reaparición del anuncio tras el fix, con audio/vídeo y D-pad funcionando
con normalidad durante y después.

## Estado del plan de fases
- **F0-F3** (scaffold, parsers, HTTP client, WebView player, UI
  Home/Detail/Player con Compose for TV): completo y committeado.
- **Bloqueo de anuncios + fixes de foco/selección de servidor**: completo y
  committeado (`e0a6d9a`).
- **F4 (completo, `a4290f1`)**: favoritos + progreso persistente con Room
  2.8.5 + KSP. DB `jk-tv.db` (tablas `favorites`, `progress`).
  `LibraryRepository` es la fachada única. Reproductor guarda progreso cada
  ~5s de avance real y reanuda con `WebPlayerController.seekTo()` gateado a
  `onReady`. Detalle: botón favorito + "Continuar Ep N". Home: botón
  "★ Favoritos" con grilla y badge `+N`.
- **F5 (completo)**: `FavoritesSyncWorker` (WorkManager 2.10.5 — 2.12 exige
  minSdk 24) corre cada 6h con `ExistingPeriodicWorkPolicy.KEEP`,
  registrado en `JkApp.onCreate()`. Refresca `last_aired_episode`/
  `total_episodes`/`status_label` de cada favorito. Badge `+N` =
  `last_aired_episode - last_watched_episode`.

- **F6 (completo, `21b47bb`)**: sync multi-dispositivo de favoritos +
  progreso vía **Supabase** (Postgres + PostgREST, sin Supabase Auth).
  Identidad = "sync space" (código de 8 dígitos + token) validado por RPC
  `SECURITY DEFINER`. Tablas `sync_spaces`/`favorites`/`progress` con RLS sin
  políticas. Esquema en `docs/supabase/schema.sql`, guía en
  `docs/supabase/README.md`.
  - `SyncEngine`: pull → merge local → push (el orden importa).
  - Merge last-write-wins por `updated_at` + tombstones (`deleted_at`).
  - Room v2 con MIGRATION_1_2 (`updated_at`, `deleted_at` en favorites).
  - Sync al arrancar (JkApp) + dentro de FavoritesSyncWorker + botón manual.
  - **Requiere config del usuario**: `JK_SUPABASE_URL` y
    `JK_SUPABASE_ANON_KEY` en `local.properties` (ignorado por git; también
    se aceptan en `gradle.properties`) → `BuildConfig`. Sin eso la pantalla
    Sync muestra "Falta configurar el backend".
  - **OJO con la clave:** debe ser la *publishable* (`sb_publishable_…`), NO
    la `sb_secret_…`. La secreta salta RLS y quedaría compilada dentro del
    APK; si se detecta una, hay que rotarla en el dashboard.
  - **Emparejamiento (F6, `5a9344d`)**: el token del espacio nunca se teclea.
    Un dispositivo ya vinculado genera un código de 8 dígitos de un solo uso
    y 15 min (`sync_new_pairing`); el nuevo solo escribe ese código
    (`sync_join`). Las RPC de pairing están al final de `schema.sql`: si
    falta ejecutarlas, PostgREST responde `PGRST202` y la app muestra
    "Falta ejecutar docs/supabase/schema.sql (funcion ausente)".
  - SQL validado contra Postgres 16 local (docker): create, push,
    push-viejo-no-pisa, push-nuevo-pisa, tombstone, token inválido, merge de
    progreso.

- **F7 (completo, `858423b`)**: rework de UI pedido por el usuario.
  - **Home**: botón `🔍 Buscar` que filtra **en memoria** lo ya cargado de
    Programación (animes + donghuas + ovas), sin red. `searchKey()` = NFD +
    quita diacríticos + minúsculas ("majutsu" → "Majutsushi"). El campo
    intercepta `DPAD_DOWN` en fase *preview* y baja el foco a la primera
    tarjeta. **(Sustituido en F9 por el buscador real del sitio.)**
  - **Detail**: dos columnas — póster + `Estado / Tipo / Próx. cap /
    Capítulos` a la izquierda, lista de capítulos a la derecha (descendente
    por defecto, con botón para invertir). Vistos en verde
    (`JkGreen = 0xFF3DDC84`), empezados en naranja con barra de avance.
    Fuera "Ver último" y "Primer episodio"; "Continuar Ep N" apunta al último
    episodio **empezado y sin terminar**. Favorito = estrella junto al título.
  - **Player**: servidores ocultos; arranca con **Desu** (`jkplayer/um`;
    `umv` = Magi — verificado en dos animes). Vigilante de 20 s: si no
    engancha un `<video>`, avisa y abre la lista con Desu/Magi primero.
    El WebView ya no acepta foco.

- **F8 (completo, `4c8f2c4`)**: cabecera con menú lateral y buscador fijo.
  - **Home**: fuera el texto "Programación" y la fila de filtros. Queda
    `☰` + marca + campo de búsqueda, **siempre visible** y con el ancho
    restante (estilo widget de búsqueda). La búsqueda deja de ser un modo: si
    hay consulta gana sobre sección y favoritos.
  - **Home**: filtros en `SideDrawer` de 260 dp sobre velo al 60 % —
    Animes/Donghuas/OVAs + separador + Favoritos + Sync. Se abre con `☰`,
    se cierra con `BACK` (`BackHandler`) o al elegir. `Favoritos` ahora
    **muestra** favoritos (antes era un toggle).
  - **Detail**: el botón de orden pasa a estar pegado a `Capítulos (N)`, con
    etiqueta del orden actual a la derecha de la fila.

- **F9 (completo, `6a45989`)**: búsqueda contra el buscador del sitio e
  iconos Material.
  - **Buscador real**: `GET /buscar/{q}` (HTML server-rendered, hasta **30**
    fichas, **sin paginación**) en lugar del filtro en memoria de F7. Se pide
    la ruta final directamente porque `/buscar?q=` responde 302 y el rate
    limit es de 700 ms por petición. Se descartó `POST /ajax_search` (JSON,
    CSRF) porque devuelve solo **5** fichas.
  - Nuevos: `AnimeSearchHit` (core:model), `Jk.searchUrl()`,
    `SearchParser` (`div.anime__item`, fixture `search.html`,
    `SearchParserTest`), `JkanimeCatalogDataSource.loadSearch()`,
    `JkanimeRepository.search()` con TTL de 10 min.
  - `HomeViewModel`: `SearchUiState` (query/loading/hits/error), debounce
    550 ms, mínimo 2 letras, `searchJob.cancel()` para que una respuesta vieja
    no pise a la nueva, `retrySearch()` y `clearQuery()`.
  - `HomeScreen`: `SearchGrid`, contador en la barra (`buscando…` / `N` /
    `sin resultados`), `pendingGridFocus` para bajar a la primera tarjeta si
    `▼` se pulsa antes de que lleguen los resultados.
  - **Iconos Material** en vez de emojis: barra con radio de **10 dp** (antes
    píldora de 26), `Icons.Filled.Menu`/`Search`, `Star` en Favoritos,
    `Refresh` en Sync. `TvIconButton` pasa a recibir `ImageVector`; nuevo
    `SortArrowsIcon` compuesto con `KeyboardArrowUp` + `KeyboardArrowDown`.
  - **Detalle**: orden con flechas Material (naranja = descendente) y
    estrella en círculo de 48 dp (gris/naranja).
  - Dependencia nueva: `androidx.compose.material:material-icons-core`
    (vía compose-bom). **No** `material-icons-extended`.

- **F10 (completo, `2c3235f`)**: foco en el último capítulo visto + Directorio
  real del sitio.
  - **Detail**: el foco inicial de la lista de capítulos ya no es siempre el
    primero. `Content()` calcula `initialFocusIndex`: 1) `resumeEpisode` si
    hay uno empezado y sin terminar, 2) si no, el episodio de número **más
    alto** con progreso (`completed` o `positionMs > 0`) en
    `progressByEpisode`, 3) si no hay ninguno, índice 0. El
    `FocusRequester` se asigna por índice dentro del `itemsIndexed`
    (antes solo `index == 0` lo tenía). La clave del `LaunchedEffect`
    incluye `initialFocusIndex`.
  - **Directorio**: nuevo feature (`DirectorioScreen` + `DirectorioViewModel`)
    que reemplaza "Donghuas"/"OVAs" en el `SideDrawer` por una entrada única
    "Directorio" (icono `Icons.Filled.List`). Consulta `GET /directorio`
    del sitio real con panel de filtros (`TvDropdown` D-pad-friendly por
    cada `<select>`: Ordenar por, Género, Letra, Demografía, Categoría,
    Tipo, Estado, Año, Temporada, Dirección) y grilla con paginación
    Anterior/Siguiente. Cambiar cualquier filtro reinicia a página 1.
  - **`DirectorioParser`** (data:catalog): los resultados NO están en el DOM
    de `/directorio` — se inyectan por JS desde `var animes = {…};`
    (JSON paginado de Laravel). Se extrae con escaneo de llaves consciente
    de cadenas (`extractAnimesJson`), no regex, porque las sinopsis traen
    comillas/llaves sin escapar. `letra` y `fecha` no traen atributo
    `value` en sus `<option>` (a diferencia del resto) — se usa `.text()`.
    Fixture `directorio.html` + `DirectorioParserTest`.
  - `Jk.directorioUrl(filters, page)`: omite filtros en blanco, agrega
    `p=` solo si `page > 1`.
  - Verificado en emulador con progreso inyectado en Room (ep. 9
    `completed`, ep. 10 al 25%): el foco cae en Ep 10, no en Ep 12
    (primero/más nuevo). Confirmado con `screencap` (Compose for TV no
    siempre marca `focused="true"` en el dump de `uiautomator`).

- **F11 (completo, `73edea3`)**: perfiles locales tipo Netflix
  (multiusuario en la MISMA TV). Google/Device Flow quedó descartado
  (sin Google Cloud por ahora); login por email OTP queda como fase
  posterior si se quiere portabilidad.
  - **Room v2→v3** (`MIGRATION_2_3`): SQLite no permite ALTER de PK →
    `favorites`/`progress` se **recrean** con `owner` como primera
    columna de la PK (`(owner, slug)` / `(owner, slug, episode)`); filas
    existentes quedan `owner=0` (legacy) y se crea `profiles` (name,
    pin_hash, space_code, space_token, created_at, last_used_at).
    `pin_hash` listo pero **sin UI de PIN** (pendiente documentado).
  - **`ProfileManager`** (nuevo): perfil activo en SharedPreferences
    (`jk-profiles`/`active_profile_id`; `0` = legacy). `create()` del
    primer perfil hace `claimLegacy()` (toma los datos `owner=0`);
    `delete()` borra solo datos locales y **activa el siguiente** perfil
    (si no, quedaría `owner=0` y la biblioteca se vería vacía);
    `setSpace/clearSpace` por perfil.
  - **`LibraryRepository`**: lecturas = `activeId.flatMapLatest { dao…
    (owner) }` → cambiar de perfil re-emite Home/Detalle/Sync sin tocar
    ViewModels; escrituras con `profiles.owner()`; `merge*` hace
    `remote.copy(owner=…)` (el JSON remoto llega con `owner=0` default).
  - **`SyncEngine`**: credenciales por perfil; el primer perfil hereda
    el espacio legacy del dispositivo (`currentCredentials()` ahora es
    `suspend` y limpia `jk-sync.xml`); `createSpace/joinSpace/clearSpace`
    escriben en el perfil activo.
  - **UI**: entrada "Perfiles" en el drawer (icono `AccountBox`), ruta
    `Routes.PROFILES`, `ProfilesScreen` (crear/activar/eliminar con
    confirmación de dos pasos). La app usa `androidx.tv.material3`, no
    `androidx.compose.material3`.
  - **Verificado en emulador** (migración sobre DB v2 con datos reales):
    7 favs + 7 progresos conservados → primer perfil los reclama + hereda
    espacio `07951576` → sync real OK → segundo perfil con biblioteca
    vacía y Sync sin vincular → cambio en caliente (favoritos
    aparecen/desaparecen sin recargar) → borrado con reactivación.
    Detalle y trampas en `docs/emulator-testing.md`.

- **F11.1 (completo, `0d1044a`)**: puerta de entrada de perfiles tipo
  Netflix al arrancar la app (requisito explícito del usuario, encima de
  F11). `ProfileGateScreen` (nuevo) con 3 modos según cuántos perfiles
  existan al leer `ProfileManager.profiles`:
  - **0 perfiles** → formulario "Crea tu perfil para empezar" (reclama
    legacy `owner=0` + espacio de sync del dispositivo, igual que el
    primer `create()` de F11).
  - **1 perfil** → autoactivación silenciosa (`activate()` sin UI), entra
    directo a Home.
  - **2+ perfiles** → selector "¿Quién está viendo?" con tiles (inicial
    del nombre) + tile "+ Nuevo perfil".
  - `JkNavHost`: `startDestination` ya no es fijo — se calcula leyendo
    `Graph.profiles(context).activeId.value` de forma síncrona al
    componerse (`PROFILE_GATE` si es `0`, si no `HOME`). Nueva ruta
    `Routes.PROFILE_GATE`.
  - Verificado en emulador los 3 escenarios (2 perfiles, 1 perfil, 0
    perfiles con formulario completo navegado por D-pad). Detalle y
    trampas en `docs/emulator-testing.md` (sección "Puerta de entrada de
    perfiles").

- **F11.2 (completo, `9c5fe22`)**: sync automático al entrar a un perfil.
  Antes de este cambio el único pull/push automático era el de
  `JkApp.onCreate()` al arrancar el proceso, que corre ANTES de que el
  gate decida el perfil (con `activeId=0` normalmente) — el perfil recién
  activado podía quedarse sin ver lo último de la nube hasta sync manual o
  el ciclo de 6h. `Graph.appScope` + `Graph.syncInBackground(context)`
  (scope de vida de app, no se cancela al navegar); se dispara justo
  después de `activate()`/`create()` en los 3 flujos del gate y también al
  cambiar de perfil desde `ProfilesScreen`, sin bloquear la navegación
  (los Flows de `LibraryRepository` ya refrescan la UI solos si hay
  cambios). Verificado: `last_sync_at` cambia tras autoactivar el único
  perfil.

- **F11.3 (completo, `6c3e7ef`)**: tarjetas Material Design 3 en el gate
  de perfiles, pedido explícito del usuario ("usa tarjetas para mostrar
  los perfiles y crearlos, con estilo Material Design 3"). `ProfileTile`/
  `NewProfileTile` reescritos sobre `androidx.tv.material3.Card` (no
  `ClassicCard`/`CompactCard` — los tiles solo muestran inicial o "+", sin
  imagen); `Card` recibe `onClick`/`interactionSource` directo, ya no hace
  falta `.clickable()` aparte. Estilo: `CardDefaults.shape(RoundedCornerShape(12.dp))`,
  `.colors(containerColor=JkSurface, focusedContainerColor=JkSurfaceHigh,
  focusedContentColor=JkOrange)`, `.scale(focusedScale=1.05f)`,
  `.border(focusedBorder=Border(BorderStroke(3.dp, JkOrange),
  shape=RoundedCornerShape(12.dp)))`, `.glow(focusedGlow=Glow(elevationColor=
  JkOrange, elevation=8.dp))`. El formulario `Mode.CREATE` se envuelve en un
  `androidx.tv.material3.Surface` no interactivo (`SurfaceDefaults.colors`,
  `shape=RoundedCornerShape(16.dp)`, `fillMaxWidth(0.6f)`) en vez del
  `Box`+`background` suelto de antes. `focusRequester()` sigue antes del
  `Card` en la cadena de modificadores (misma trampa F11). Verificado en
  emulador con 2º perfil de prueba insertado en DB: chooser con 3 Card
  (borde+glow naranja en foco), D-pad entre tarjetas, formulario dentro de
  la Surface, foco de `DPAD_DOWN` al botón "Crear perfil" confirmado con
  `uiautomator dump`, creación y navegación a Home sin regresión del
  auto-sync F11.2. `Border(border, inset, shape)` y `Glow(elevationColor,
  elevation)` son constructores públicos de `tv-material3` 1.1.0
  (confirmado por `javap` + docs). Detalle en `docs/emulator-testing.md`
  (sección "Tarjetas Material Design 3 en el gate de perfiles").

- **F19 (completo, `fd1aac5` + `f7e339e`, release `1.4.0` / tag `v1.4.0`)**
  — la numeración sigue la de `docs/emulator-testing.md` (F12–F18 ya estaban
  usadas allí para avatares, F13 sync, F14–F18 reproductor/i18n):
  15 ajustes de UX pedidos por el usuario.
  Reproductor:
  1. Adelantar/retroceder (◀ ▶) muestra los controles y reinicia el
     temporizador de auto-ocultar (`overlayInteraction++`).
  2. Auto-ocultar **solo mientras reproduce**: en pausa, con aviso de
     servidor o con el overlay enfocado, se queda visible.
  3. Fuera los botones de salto ±10 s y el de salir: se busca con las flechas
     del D-pad y se sale con `BACK`.
  4. Pausa/play grande (96 dp) centrado sobre el vídeo; desaparece al
     reanudar. **El icono sale del estado real** (`onPlayingChanged` de
     ExoPlayer); invertirlo a mano lo dejaba al revés.
  Home/tarjetas:
  5. OK sostenido en una tarjeta añade/quita el favorito sin entrar al
     detalle (`combinedClickable`); si la tarjeta no traía datos de emisión,
     `completeFavorite()` pide el detalle justo después para calcular
     pendientes.
  6. Avatar y nombre del perfil pasan al `SideDrawer`; la cabecera queda solo
     con menú + buscador.
  7. Animación del póster con `tween(110)` + escala 1.06. **Ojo:** se cambió
     del spring por defecto a `tween` creyendo que eso quitaba el temblor de
     la grilla; no era así, la causa real era otra (ver F20).
  8. Color de estado: naranja "En emisión", verde "Concluido"
     (`airingStatusColor`), igual en Home, búsqueda, Directorio, detalle y
     favoritos.
  9. Títulos a 1 línea en la grilla de búsqueda (`titleMaxLines`).
  10. Favoritos sin datos de emisión (`pendingEpisodes == null`) dejan de
      contarse como "Al día": van a Pendientes y sin badge verde.
  Detalle:
  11. OK sostenido en un capítulo lo marca/desmarca visto conservando el foco
      (`markWatched`/`unmarkWatched`, y `bumpLastWatched` con `MAX(...)` para
      no bajar `last_watched_episode`).
  12. Botón "Todo visto" (`markAllWatched`).
  13. Ordenar capítulos no roba el foco ni salta a mitad de lista: el
      `LaunchedEffect` de foco inicial lleva **solo** `detail.slug` como
      clave, el scroll va a 0 y `toggleSort()` reancla.
  14. "Cargar más" con paginado real (ver trampas) y **foco al primer
      capítulo recién cargado** (no al botón, que se sale del viewport).
  Directorio:
  15. "Ir a página" pasa al final del panel de filtros y el diálogo pierde
      Cancelar (se cierra con `BACK`, devolviendo el foco). De paso se
      arregló el foco atrapado de las filas de filtro.

- **F20 (completo, `f48a7a6`, release `1.4.1` / tag `v1.4.1`)**: fix del
  "temblor" de la grilla del Home al navegar **en horizontal** entre pósters.
  - **Síntoma:** al pulsar RIGHT/LEFT todo el contenido de la grilla (pósters,
    títulos, fila 2 y pie) se desplazaba ~5-8 px en vertical y volvía; la
    cabecera no. Duraba ~200 ms, así que un `screencap` antes/después salía
    idéntico y no se podía diagnosticar a ojo.
  - **Diagnóstico:** `screenrecord` + extracción a 30 fps + **correlación de
    fase** (`np.fft.rfft2` y pico del `irfft2`) por bandas de la pantalla.
    Resultado tras cada pulsación: `dy = +5, +3, -1, -4, -2, 0` **idéntico en
    todas las bandas de la grilla**, `dy = 0` en la cabecera y `dx = 0`
    siempre ⇒ se desplaza el contenido del `LazyVerticalGrid` completo, y la
    secuencia no monótona delata un spring, no un `tween`.
  - **Causa:** `PosterCard` aplicaba `Modifier.scale(animateFloatAsState(1.06f))`
    al **mismo nodo que tiene el `combinedClickable`**, o sea al nodo que
    recibe el foco. Al cambiar el foco ese nodo cambiaba de tamaño y Compose
    pedía `bringIntoView`; el `LazyVerticalGrid` respondía con un scroll
    animado (spring) de unos px que movía todo su contenido y volvía.
    Confirmado con prueba A/B: con la escala fija a `1f`, 234-236 fotogramas
    dan `dy = 0`.
  - **Fix:** el foco (`focusRequester` + `combinedClickable`) va en un `Box`
    **exterior** de tamaño de layout constante; la escala se aplica a un `Box`
    **hijo** (`fillMaxSize().scale(scale).clip(...).border(...)`). El zoom, el
    borde naranja y el badge se conservan.
  - **Herramienta nueva:** `tools/measure-jitter.sh [etiqueta]` — reinicia la
    app, graba 16 s pulsando RIGHT ×4 / LEFT ×4, extrae fotogramas y mide
    grilla vs cabecera; sale con código 1 si detecta temblor. Verificación
    final de la release: `0 eventos, max |dy| = 0` en 234 fotogramas.
  - Documentado en `docs/emulator-testing.md` (sección F20).

### App móvil `:app-mobile` (completo, `7fce5c8`, release 1.4.8)
- **Origen:** la "app que se traba y se sale" en el celular era la **TV**
  (Leanback, sin táctil) instalada desde el release único de dos APKs.
- **Pantallas:** Home (grilla vertical de pósters), Detalle (póster, estado,
  sinopsis, filas de episodio con miniatura/barra/color), Player (WebView +
  chips de servidor + barra de tiempo), Favoritos, Sync (crear espacio,
  generar código, vincular, sincronizar, desvincular).
- **Persistencia y sync propias** (SharedPreferences + JSON; `SyncEngine` con
  merge last-write-wins y `SupabaseSyncClient` con `p_favorites`/`p_progress`).
- **Verificado en emulador `jkphone`** con la APK release firmada: reproducción
  H.264 (`0:12 / 23:39` en el overlay), BACK sin salir de la app, favoritos
  persistentes tras reiniciar y sync `1 favoritos · 1 progresos`.
- Detalle y trampas en `docs/emulator-testing.md` ("App móvil (`:app-mobile`) —
  verificado 2026-11-13").

### 1.5.0 — crash en teléfono real por `key` duplicada + iconos nuevos
- **Síntoma:** en el Pixel 7 (Android 17) la 1.4.9 se quedaba en **pantalla
  negra**; en el emulador (API 36) la misma APK arrancaba bien y `logcat` no
  mostraba excepción.
- **Causa:** el Home móvil aplanaba las secciones y usaba el `slug` como `key`
  de la `LazyVerticalGrid`, pero **el sitio publica un card por episodio**: ese
  día `bai-jia-jue-zhi-jianghu-gui-shi-lu` tenía Ep 11, 13 y 12 en portada →
  `IllegalArgumentException: Key "..." was already used` y el proceso muere.
  Era intermitente (depende del contenido del día); en TV no pasa porque su
  grilla usa `key = section.name + episodeUrl`.
- **Fix:** `HomeViewModel.mergeSections()` (pura, 8 tests) deja **un card por
  anime** en la posición de la primera aparición y con el **capítulo más
  alto**; `DetailViewModel` hace `episodes.distinctBy { it.id }` y
  `FavoritesScreen` `distinctBy { it.slug }`.
- **Iconos:** el de móvil era un vector de 48 dp con círculo verde y trazo
  negro relleno (invisible) → en el launcher se veía **un punto verde**. Ahora
  `python3 tools/make-icons.py` genera para las dos apps el icono de marca
  (conejo enmascarado naranja `#FF6B35` sobre `#0E0E11`): adaptive icon con
  capa `<monochrome>`, PNG legacy por densidad y `CONTENT_RATIO = 0.52` (con
  0.58 la máscara circular recortaba los hombros). La app móvil pasa a
  llamarse **"jkanime"** (antes "jkanime mobile", el launcher lo recortaba).
- **Verificado en el Pixel 7 real:** arranque en frío 565 ms, home con pósters,
  detalle con "Capítulos (7)", reproducción (`video/avc`, `00:15 / 23:39`,
  audio focus). Release publicada como `v1.5.0-tv` / `v1.5.0-mobile`.

### 1.5.1 — la app móvil al nivel de la TV (`0a87a4c`, tag `v1.5.1`)
Cuatro fallos reportados por el usuario, corregidos y verificados en
`jkphone` (API 36, es/en + inglés del sistema):
1. **Primera fila cortada**: `HomeContent` descartaba el `padding` del
   `Scaffold`; la `TopAppBar` tapaba la grilla. Fix: `.padding(padding)` en
   el `LazyVerticalGrid`.
2. **Menú lateral** con el mismo `ModalDrawerSheet` que la TV
   (`ui/menu/AppDrawer.kt`): **perfil único** (nombre renombrable en
   `data/local/ProfileStore.kt`, prefs `jk-mobile-settings`/`profile_name`;
   vacío = nombre por defecto traducido), `Idioma / <actual>` →
   `LanguageDialog` (Sistema/Español/English) y `Sincronización / <estado>`
   → `SyncScreen`. Grupos PERFIL / BIBLIOTECA (Favoritos, Actualizar,
   versión). `AppLocale` propio del módulo + `attachBaseContext` +
   `recreate()`.
3. **Reproducción**: dos causas en `WebPlayer` — usaba el **User-Agent de la
   TV** (los hosts servían un player sin zonas táctiles) y el `hitTestSweep`
   borraba el **contenedor del `<video>`** cuando el anuncio resultaba ser un
   ancestro. Fix: `WebSettings.getDefaultUserAgent(context)` sin `"; wv"` y
   `findVideo()`/`containsVideo()` en `HOOK_SCRIPT` con `continue` si el
   candidato contiene vídeo (3 niveles, shadow DOM e iframes same-origin).
4. **Controles**: la barra de transporte va **debajo** del vídeo (overlay
   sobre el WebView no recibía los toques): `Slider` arrastrable, `−10 s`,
   `+10 s`, pausa/play 52 dp y `✕` que detiene y vuelve al detalle. En
   apaisado el vídeo lleva `weight(1f)`, se oculta la `TopAppBar` y una barra
   mínima se superpone; se quita la etiqueta "Servidor".
   `PauseGlyph` dibujado a mano (`Icons.Filled.Pause` no existe en
   `material-icons-core`).
- **i18n**: 78 claves en `values/` y `values-en/` del módulo. Los mensajes de
  los ViewModel pasan a `UiText(@StringRes, args)` resuelto con
  `stringResource` en la pantalla.
- `./gradlew test` → 76 tests, 0 fallos, 1 skipped.

### 1.5.2 — modos de sincronización de la TV en el móvil (`2765dd0`, tag `v1.5.2`)
El motor móvil ya tenía `setRecoveryKey`/`recoverSpace`, pero la pantalla solo
ofrecía crear espacio y vincular con código. Ahora replica los modos del cajón
del avatar de la TV:
- **Sin espacio**: crear, vincular con código temporal (8 dígitos, 15 min) o
  **recuperar con clave** (6 hex).
- **Con espacio**: sincronizar ahora (+ "última sincronización"),
  **generar código** para otro dispositivo, **configurar clave de vinculación**
  y desvincular.
- **Crear el espacio abre el panel de la clave** (con "Ahora no"), igual que la
  TV: sin clave, perder el token es perder el espacio.
- **Auto-sync al arrancar**: `JkGraph.syncEngine.syncInBackground()` en
  `MainActivity.onCreate` (en la TV lo dispara el gate de perfiles).
- Clave y código se normalizan (`SyncKeys.kt`, con 6 tests): hex en mayúsculas
  y corte a 6, dígitos y corte a 8 — la RPC exige `length = 6` y `^[0-9A-F]+$`.
- Errores: `SupabaseSyncClient.rpc` ahora comprueba el HTTP y lanza
  `SyncException(@StringRes)`; antes un fallo saltaba en `getString("code")`
  como "No value for code". Mapea `PGRST202` → falta `schema.sql`,
  `invalid_pairing_code`, `invalid_recovery_key` (y `_format`).
- Verificado en `jkphone` contra el Supabase real: crear → clave → generar
  código → vincular con ese código → desvincular → recuperar con la clave →
  clave errónea ("Clave de recuperación inválida"), en es y en.
- `./gradlew test` → 88 tests, 0 fallos, 1 skipped.

### 1.5.3 — vídeo negro en el móvil: `html/body` a 0 px (`bdf8387`, tag `v1.5.3`)
Síntoma: **se escuchaba el audio y el tiempo avanzaba, pero la imagen no
aparecía**. Causa: el embed de `jkplayer` (DPlayer) maqueta con
`html, body { height:100%; overflow:hidden }`, y en el WebView del móvil ese
`100%` —y también `100vh`— **se resuelve a 0 px** aunque la vista mida 818x235
(CDP: `innerHeight`=235, `clientHeight`=235, pero un `div` con `height:100vh`
mide 0). El documento queda en 818x0 con `overflow:hidden` → no se pinta nada;
el `<video>` sigue decodificando y sonando.
- **Fix**: `fitDocumentHeight()` en el `HOOK_SCRIPT` del móvil. Si `html`/`body`
  miden <1 px se les pone la altura real de la vista en px (`!important`);
  se reaplica en `resize`/`orientationchange` y en el bucle de 1.2 s. En un
  WebView sano no toca nada. **Solo móvil**: la TV resuelve bien los porcentajes
  y usa `NativePlayer` para los m3u8.
- **Diagnóstico permanente**: la línea `video info` incluye
  `doc=<alto html>/<alto body>`; `doc=0/0` = documento colapsado.
- **Extra**: en horizontal la caja del vídeo se limita a 16:9 y se centra (el
  embed ajusta por altura; con la caja a todo el ancho quedaban franjas negras
  enormes a los lados).
- En debug se habilita `WebView.setWebContentsDebuggingEnabled(true)` para
  inspeccionar el player por CDP.
- Verificado con **foto de la ventana del emulador en el host** (ver trampas):
  antes `(0,0,0)` en todo el documento, después vídeo reproduciendo y a los
  204 s sigue pintando. `./gradlew test` → 88 tests, 0 fallos.

## Pendiente jkanime (nov 2026)

1. **Rotar la clave `sb_secret_…` vieja en el dashboard de Supabase**:
   viajó compilada en APKs anteriores (era la `JK_SUPABASE_ANON_KEY`).
   Dashboard → Project Settings → API keys → Legacy API keys → Rotate.
   La app ya usa `sb_publishable_iDyLZ…` en `local.properties`.
2. **Probar con un segundo dispositivo real** el intercambio de códigos:
   el flujo completo (generar código → join desde la app → sync) está
   verificado en un solo emulador, incluida la RPC vía curl.
3. **Usuarios de TV con 1.4.8 o anterior deben actualizar a mano una vez**:
   esos builds piden `/releases/latest`, que hoy es `v1.5.0-mobile`, así que
   el auto-actualizador no verá la de TV. Desde 1.4.9 (`ReleaseSelector`) ya
   se resuelve solo. Descargar la APK del release `v1.5.0-tv` e instalar
   encima.
4. **Favoritos/progreso del móvil:** la app se reinstaló varias veces durante
   las pruebas del crash; si en el teléfono aparecen datos de prueba, basta
   desinstalar e instalar la última versión.
   (Ya está verificado en un teléfono real: Pixel 7, Android 17.)
5. **La contraseña del keystore de release está perdida** (`/tmp/opencode/ks.env`
   ya no existe y no está en `~/.bashrc`, `~/.gradle/gradle.properties` ni
   scripts). **Los APK release se construyen con el CI** (GitHub Actions tiene
   los secrets `ANDROID_KEYSTORE_*`): `git tag -a vX.Y.Z && git push origin
   vX.Y.Z`. Verificado que el APK del CI instala encima del anterior sin perder
   datos (`adb install -r`, misma firma `CN=jkanimetv`,
   SHA-256 `90e6b01b…`). Antes de instalar en un teléfono real, comprobar que
   no está bloqueado (`dumpsys power | grep mWakefulness`); con PIN no se puede
   verificar la UI por adb.

**Supabase resuelto (2026-11-08):** bloque de emparejamiento ejecutado en
el SQL Editor del proyecto `imbquhejcckjgyxtgurw` (`sync_pairings` +
`sync_new_pairing` + `sync_join` — verificado con curl: ya no hay
`PGRST202`) y clave publishable correcta en `local.properties` + APK
recompilado. Verificación end-to-end (generar código, join por app y por
curl, un solo uso, sync 6 favs/7 progresos) documentada en
`docs/emulator-testing.md`.

## Trampas conocidas jkanime
- **Bounds obsoletos en `uiautomator dump`:** tras cambiar el estado de una
  pantalla (p. ej. aparece la fila del código de emparejamiento en Sync),
  los `bounds=` de nodos de **texto** no enfocados pueden quedar desfasados
  ~115 px de su posición real, y los `input tap` en esas coordenadas no
  caen en el elemento. El contenedor con foco sí suele ser correcto. Si un
  tap "no hace nada": `screencap` + recorte PIL de la franja para ver dónde
  está realmente el elemento antes de reintentar.
- **Formulario de código de emparejamiento:** `input text` no llega (no hay
  `BasicTextField` enfocado, el formulario usa su propio teclado numérico en
  pantalla). Hay que teclear con `input tap` en las coordenadas del keypad.
- **Un botón `✕` dentro del campo de búsqueda es inalcanzable.** El
  `BasicTextField` de una línea consume `DirectionLeft/Right` para mover el
  cursor, así que el foco nunca llega al icono de la derecha. Limpiar la
  búsqueda es `BACK` (`BackHandler` con `query.isNotEmpty()`), no un botón.
- **`BACK` en Home tiene tres niveles:** cierra el menú lateral si está
  abierto → limpia la búsqueda si hay consulta → deja que el sistema cierre la
  app. Dos `BackHandler` con `enabled` mutuamente excluyentes.
- **`material-icons-core` trae muy pocos iconos** (AccountBox, Add, ArrowBack,
  Check, Clear, Close, Favorite, KeyboardArrow*, Menu, PlayArrow, Refresh,
  Search, Settings, Star, Warning…). No hay `SwapVert`, `StarBorder` ni
  `SearchOff`. `material-icons-extended` pesa decenas de MB, así que los
  iconos compuestos se arman a mano (p. ej. `SortArrowsIcon` = dos chevrons
  apilados con `Arrangement.spacedBy((-8).dp)`).
- **Buscador del sitio:** máximo 30 resultados y sin paginación; el matching
  es laxo (`one` devuelve 23 fichas incluyendo Food Wars) y `q=a` devuelve 5
  resultados raros. Los espacios van como `%20` o `+`, ambos funcionan.
- **`PlayerScreen.kt`: el `Box` raíz debe usar `onKeyEvent`** (no
  `onPreviewKeyEvent`) para que los botones del overlay reaccionen a
  Enter/DirectionCenter antes que el contenedor.
- **El WebView se traga todo el D-pad.** Chromium pide el foco al cargar y
  navega su propio reproductor; los botones de Compose quedan inalcanzables.
  `isFocusable = false` **no basta** (Chromium llama `requestFocus()` por
  dentro). Solución: subclase `NonFocusableWebView` que sobrescribe
  `requestFocus(direction, rect)` devolviendo `false` (la sobrecarga de la que
  depende `View.requestFocus()`; la de cero argumentos es `final`).
- **Colisión de nombres en el puente JS→Kotlin.** `private val onReady: () ->
  Unit` + `fun onReady()` hacen que `handler.post { onReady() }` llame al
  **método** (recursión infinita en el hilo principal) en vez de a la lambda.
  Síntoma: el vídeo reproduce pero `playerReady` nunca pasa a `true` y sale
  "no cargó". Los callbacks se llaman `onReadyEvent`/`onEndedEvent`. Pista:
  `onProgress` sí funcionaba porque `Long, Long` no encaja con
  `Double, Double` y Kotlin resolvía a la propiedad.
- **`BasicTextField` de una línea consume `DirectionDown`** para mover el
  cursor: el foco nunca baja a la grilla. Interceptar en el padre con
  `onPreviewKeyEvent` (fase pre) y pedir el foco a mano.
- **Vista vacía = D-pad muerto.** Una pantalla sin elementos enfocables
  (p. ej. Favoritos sin favoritos) deja el control sin destino. Siempre hay
  que devolver el foco a algo (en Home, al botón `☰` del header).
- **Menú lateral: el ítem enfocado desaparece al elegir.** Sin un
  `focusNonce` en la clave del `LaunchedEffect` que pide el foco de la primera
  tarjeta, el efecto no se relanza (las tarjetas son las mismas) y el D-pad
  queda muerto. El nonce se incrementa en cada selección del menú.
- **El velo del menú no bloquea el foco.** `DPAD_RIGHT` desde un ítem del
  drawer puede aterrizar en una tarjeta de la grilla de detrás; la salida real
  es `BACK` o elegir una entrada. Para una modal estricta habría que sacar el
  contenido de la composición mientras el menú está abierto.
- **Foco inicial del detalle y orden:** el `LaunchedEffect` que enfoca el
  primer capítulo no debe llevar el orden en su clave; si lo lleva, tocar `⇅`
  manda el foco a la primera fila y no se puede invertir dos veces seguidas.
- **IME abierto = el D-pad es del teclado.** Aunque el padre intercepte
  `DirectionDown`, con el teclado en pantalla la tecla la consume el IME.
  En pruebas: `input text` → `KEYCODE_BACK` (cierra el IME, conserva el texto)
  → `DPAD_DOWN`.
- WebView: nunca remover código de diagnóstico sin confirmar primero el fix
  en producción con pruebas ≥200s (la ventana de reaparición del anuncio es
  ~100-180s, se necesita margen).
- El archivo `docs/emulator-testing.md` del repo documenta el detalle
  completo de diagnóstico y fix del bloqueo de anuncios — consultarlo antes
  de re-investigar el tema si reaparece con un dominio/patrón nuevo.
- **WorkManager:** fijado en 2.10.5. Subir a 2.11+/2.12 exige subir minSdk a
  24 (hoy es 23).
- **Verificación de DB en emulador:** no hay `sqlite3` en la shell del AVD.
  Extraer las 3 piezas (`jk-tv.db`, `-shm`, `-wal`) con
  `adb shell "run-as com.macastil.tv cat databases/<f>" > f` y leerlas con
  Python `sqlite3` en local (hay que bajar el `-wal` o no se ven los datos
  recientes).
- **Inyectar estado en Room:** `am force-stop`, bajar las 3 piezas, editar con
  Python `sqlite3`, `pragma wal_checkpoint(TRUNCATE)`, `adb push` a
  `/data/local/tmp`, y con `run-as` borrar `jk-tv.db-wal`/`-shm` y copiar el
  `.db`. Así se fuerza un episodio `completed` para ver el verde sin tener que
  verlo entero.
- **Verificación de UI:** `adb shell uiautomator dump /sdcard/ui.xml` y leer
  los `text=` — funciona bien con Compose TV y confirma qué botones/estados
  hay en pantalla. Ojo: se pierden los textos que contienen comillas JSON.
  Para colores, `screencap` + muestreo con PIL (ver arriba).
- **Forzar el sync de F5:** el job periódico no corre al instante. Con la app
  en foreground WorkManager lo ejecuta por `GreedyScheduler` al cumplirse
  las constraints; verificar con `adb logcat | grep JkSync`.
- **Validar SQL de Supabase sin proyecto:** se puede levantar
  `docker run postgres:16-alpine` y aplicar `docs/supabase/schema.sql`; los
  `grant ... to anon` van dentro de un `DO $$` que comprueba que el rol
  exista, así corre igual en Postgres pelado.
- **`jkplayer` devuelve `500 Server Error` en algunos episodios** (fallo del
  sitio, no de la app). Es el caso real que ejercita el fallback: el aviso
  aparece a los 20 s y elegir Magi lo resuelve.
- **`Modifier.focusRequester()` DEBE ir ANTES de `clickable`** (el focus
  target) en la cadena de modificadores. Si va después, `requestFocus()`
  devuelve `false` **en silencio** y el foco nunca llega a la fila: el
  D-pad queda atrapado. Síntoma en logcat (tag `JkProfiles`):
  `no se pudo enfocar el objetivo` en el `LaunchedEffect` de entrada.
- **Al enfocar un `BasicTextField` el IME se abre solo** y se traga
  DPAD_DOWN/CENTER. En `ProfilesScreen` se combate con
  `LocalSoftwareKeyboardController.hide()` al volver el foco a la lista, y
  `onPreviewKeyEvent` en el campo que intercepta `DirectionUp` (→ primera
  fila) y `DirectionDown` (→ botón Crear; si está deshabilitado, → lista).
- **`collectAsStateWithLifecycle` sobre un `Flow` común** (no `StateFlow`)
  exige `initialValue` explícito; con `initialValue = emptyList()` el
  `LaunchedEffect` arranca con la lista vacía y se relanza cuando Room
  emite (la clave `profiles.isEmpty()` cambia) — el foco inicial debe
  poder moverse del campo a la fila en esa segunda pasada.
- **La UI usa `androidx.tv.material3`** (`MaterialTheme`, `Text`), no
  `androidx.compose.material3`: importar el paquete equivocado da
  `Unresolved reference` en cascada sobre `Text`/`MaterialTheme`.
- **Borrar el perfil activo** debe reactivar el siguiente (`ProfileManager.delete`);
  si se queda en `owner=0` la biblioteca se ve vacía en pantalla (los datos
  siguen en la tabla, solo que con otro dueño).
- **`adb shell input text` puede concatenar sobre texto previo/sugerencias**
  del IME en vez de reemplazarlo (en `ProfileGateScreen` apareció
  `"macastilTestD"` en lugar de `"TestD"`). No es bug de la app: limpiar el
  campo con varios `KEYCODE_DEL` y confirmar con `screencap` que quedó
  vacío antes de `input text` en cualquier prueba de formulario.
- **`ProfileManager.create()` solo reclama datos legacy en `owner=0`.**
  Para simular "0 perfiles" (gate en modo `CREATE`) vaciando la tabla
  `profiles` de una DB con datos reales, si esos datos están en
  `owner=1` (de un perfil previo), el perfil nuevo creado por el gate
  arranca con biblioteca **vacía** — correcto, porque una instalación
  fresca real sí tiene el legacy en `owner=0`. Para una simulación fiel
  hay que mover también los favoritos/progreso de prueba a `owner=0`.
- **Paginado de capítulos: la página va en la RUTA, no en la query.** El JS
  del sitio pide `POST https://jkanime.net/ajax/episodes/{animeId}/{pagina}`;
  con `?page=N` **o** `?p=N` el servidor ignora el valor y devuelve siempre
  la página 1 (comprobado con curl: `/ajax/episodes/142/2` → caps 17-32,
  `/ajax/episodes/142/32` → 497-500, `per_page`=16). El JSON de paginación
  publica `next_page_url: ...?p=2`, que es una pista **falsa**. Si "Cargar
  más" repite el mismo bloque, es esto. `Jk.episodesAjaxUrl(animeId, page)`
  ya construye la URL correcta (test en `JkUrlTest`).
- **Ojo al probar el endpoint a mano:** `GET /ajax/episodes/{id}` responde
  HTML (no JSON); hace falta `POST` con `_token` + la cookie de la ficha del
  anime. La paginación del sitio va del capítulo 1 hacia arriba, así que
  "más nuevos primero" arranca en la **última** página y retrocede.
- **"Cargar más" y el foco:** devolver el foco al botón no funciona porque al
  crecer la lista el botón sale del viewport, la fila se descarta y
  `requestFocus()` falla **en silencio** (el D-pad acaba en el botón de atrás
  de la cabecera). Patrón que sí va: un `FocusRequester` por fila cacheado en
  un mapa por índice, `listState.scrollToItem(target)` y después reintento con
  `withFrameNanos{}` hasta que `requestFocus()` devuelve `true`. El objetivo
  es el **primer capítulo recién cargado**.
- **NUNCA combinar `focusable()` con `clickable()` en el mismo nodo.** Son dos
  focus targets anidados: ARRIBA/ABAJO se mueven entre el target externo y el
  interno **sin cambiar de elemento** y el foco queda atrapado (pasó en las
  filas de filtro del Directorio: era imposible recorrer el panel y llegar a
  "Ir a página"). Con `clickable()` basta; si hace falta capturar CENTER antes
  del scroll, usar `onPreviewKeyEvent` sobre el mismo nodo.
- **Icono de pausa/play:** no invertir `isPlaying` a mano cuando hay player
  nativo. `NativePlayer` ya emite `onPlayingChanged` de forma síncrona dentro
  de `pause()`/`play()`, así que el flip manual pisaba el valor real y el
  botón quedaba al revés. Con el `WebPlayer` (sin callbacks) sí hay que
  invertirlo. Comprobación: pausar y mirar `content-desc` (`Play` con el vídeo
  congelado) más `ImageChops.difference` de dos capturas.
- **Verificar "está reproduciendo" en el emulador:** `screencap` del vídeo
  nativo sí funciona; el del WebView sale negro. Para saber si avanza, dos
  capturas separadas ~2 s y `ImageChops.difference(...).getbbox()`:
  `None` = congelado (pausa).
- **Pulsación sostenida por adb:** `adb shell input keyevent --longpress
  KEYCODE_DPAD_CENTER` (equivale a OK mantenido en `combinedClickable`).
- **La APK de release NO es debuggable:** `run-as com.macastil.tv` falla con
  "package not debuggable", así que la verificación de Room (inyectar progreso
  para probar verdes, focos iniciales, etc.) exige compilar/instalar el build
  **debug**, o conformarse con verificación visual.
- **NUNCA animes la escala del nodo que recibe el foco dentro de un
  `LazyVerticalGrid`/`LazyColumn`.** El nodo que escala tiene que ser un
  **hijo**; el `focusRequester` + `combinedClickable` van en un contenedor de
  tamaño constante. Si el nodo enfocado crece, cada cambio de foco dispara un
  `bringIntoView` con spring que desplaza **todo** el listado unos px y vuelve:
  eso es el "temblor" de la grilla al navegar en horizontal (fue el bug de
  `PosterCard` en 1.4.0, arreglado en 1.4.1). Aplica igual a
  `CardDefaults.scale(focusedScale=…)` de `tv-material3` dentro de listas.
- **Un desplazamiento transitorio (~200 ms) no se ve con `screencap`:** antes y
  después sale idéntico y los `bounds` de `uiautomator` también. Hay que grabar
  con `screenrecord`, extraer a 30 fps y medir con **correlación de fase**
  (`np.fft.rfft2` + pico de `irfft2`) **por bandas de la pantalla**, para
  distinguir "se mueve el listado" de "se mueve la ventana/layout". Script
  listo: `tools/measure-jitter.sh [etiqueta]` (sale con código 1 si hay temblor).
- **Instalar un build debug encima de la release sin perder datos:** el debug
  sale con `versionCode=1` (la release usa `100 + commits`) y con la firma de
  debug, así que Android rechaza por downgrade y/o firma. Solución: compilar
  con `-PVERSION_CODE=<actual+1>` y re-firmar con el keystore de release
  (`apksigner sign --ks … --out`). `install -r -d` **no** basta.

### Trampas específicas de la app móvil (`:app-mobile`)
- **`JkanimeRepository()` nunca se instancia dentro de una composición.**
  Hacerlo crea un cliente HTTP y una caché por recomposición y, si además se
  hace dentro de `viewModel { ... }`, el ViewModel se recrea: la app móvil se
  veía "trabada". Usar siempre `JkGraph` (objeto único por proceso).
- **KSP/Room no compila en `:app-mobile`** (el procesador falla en ese
  módulo). No intentar migrar la persistencia móvil a Room: se usa
  `SharedPreferences` + JSON con `kotlinx.serialization`.
- **`toggleFavorite` vs `upsertFavorite`:** la `LibraryRepository` de TV
  alterna (sirve para un click), pero la del móvil **no** debe alternar: en el
  merge de sync y en el long-press hay que fijar el estado con
  `upsertFavorite`/`upsertProgress` o el elemento se des-marca solo.
- **`Icons.Filled.Sync` ni `Icons.Filled.Pause` existen** en
  `material-icons-core` (igual que en TV). En móvil el menú lateral usa
  `Icons.Filled.Favorite`/`Refresh`/`Settings`/`Edit` y el icono de pausa se
  dibuja a mano (`PauseGlyph`, dos barras en un `Row`).
- **Tema oscuro móvil:** `themes.xml` necesita `#FF0E0E11` como fondo, si no
  aparece un flash blanco al abrir. La paleta viene de `:core:ui`.
- **`BackHandler` en `MobileApp`:** BACK debe cerrar player → detalle → salir,
  en ese orden. Sin él, BACK desde el player mata la Activity y parece un
  crash.
- **Long-press táctil real por adb:**
  `adb shell input swipe x y x+1 y+1 1500` (un `input tap` no dispara
  `combinedClickable`).
- **`UpdateManager` de la TV no debe usar `/releases/latest`:** ese endpoint
  puede devolver el release de móvil. Lista `/releases?per_page=30` y filtra
  por asset `jkanime-tv-*.apk` con `ReleaseSelector` (7 tests en
  `app/src/test`).
- **Una `key` repetida en `Lazy*` mata el proceso**, no degrada la UI
  (`IllegalArgumentException: Key "..." was already used`). Si el `key` es un
  campo de datos hay que garantizar unicidad **en el origen** (dedupe) y
  cubrirlo con un test. El sitio devuelve varias fichas del mismo anime (un
  card por episodio), así que el fallo aparece y desaparece según el contenido
  del día: el emulador puede estar bien y el teléfono crashear con la misma
  APK.
- **Diagnosticar un crash que no está en `logcat`** (el proceso murió antes de
  leerlo, o se limpió el buffer):
  `adb shell dumpsys activity exit-info com.macastil.mobile` (hora, motivo,
  `reason=4 APP CRASH`) y
  `adb shell dumpsys dropbox --print | grep -A8 data_app_crash` (stack).
  **No** hacer `logcat -c` justo antes de reproducir.
- **La orientación del reproductor se MIDE, no se pregunta.** El manifest móvil
  declara `configChanges="orientation|screenSize|screenLayout|..."`, así que la
  Activity **no se recrea** al girar, y el Context que devuelve
  `AppLocale.wrap` (`createConfigurationContext`) nace con la `Configuration`
  del arranque. `LocalConfiguration.orientation` seguía diciendo `1`
  (portrait) y `LocalWindowInfo.containerSize` daba el alto vertical →
  con la rama equivocada el vídeo medía 1207 px en una pantalla de 1080 y la
  barra de transporte quedaba fuera. Fix:
  `Modifier.onSizeChanged { landscape = it.width > it.height }`.
- **Nunca formatear mensajes de ViewModel con `getString`.** En un
  `AndroidViewModel`, `getString` usa el **Application** (idioma del sistema),
  no el Context de la Activity con `AppLocale`: con la UI en español los
  mensajes de sync salían en inglés ("Space created"). Guardar
  `UiText(@StringRes, args)` en el estado y resolver con `stringResource` en
  la pantalla.
- **`WebPlayer` móvil: UI de escritorio/TV = player roto.** Con el User-Agent
  de la TV los hosts (`Streamwish`/`vibuxer`, `hanerix`, `audinifer`) sirven
  una variante sin zonas táctiles. Usar
  `WebSettings.getDefaultUserAgent(context)` quitando `"; wv"`.
- **El barrido de anuncios puede borrar el `<video>`.** `hitTestSweep`
  elimina el elemento superficial cuando difiere del perforado; si el
  contenedor del anuncio es ancestro del vídeo, se va todo el player. Antes de
  eliminar, comprobar `containsVideo()` (hasta 3 niveles, shadow DOM e iframes
  same-origin).
- **Controles sobre el WebView no reciben toques**: el WebView se queda con el
  gesto. La barra de transporte del móvil va **debajo** del vídeo, en el mismo
  `Column`, no como overlay.
- **`screencap` de un teléfono bloqueado sale negro**: comprobar antes con
  `adb shell dumpsys power | grep mWakefulness` (`Dozing` = pantalla apagada);
  `KEYCODE_WAKEUP` no desbloquea si hay PIN.
- **Para saber si un WebView REPRODUCE no sirven ni `screencap` ni la captura
  por CDP**: ambas son ciegas a la capa de vídeo (`captureScreenshot` pinta el
  DOM pero no los frames). `logcat` con `readyState=4` solo prueba que
  decodifica. La única prueba fiable es fotografiar la **ventana del emulador en
  el host**:
  ```bash
  for W in $(wmctrl -l | grep -i "Android Emulator" | awk '{print $1}'); do
    eval "$(xdotool getwindowgeometry --shell $W)"
    ffmpeg -v error -f x11grab -video_size ${WIDTH}x${HEIGHT} -i :0.0+${X},${Y} \
      -frames:v 1 -y /tmp/opencode/host.png
  done
  ```
  (o instalar en el teléfono real y mirarlo). El contenedor del player fuerza
  `SCREEN_ORIENTATION_SENSOR_LANDSCAPE` en `PlayerScreen`, así que el emulador
  gira solo al entrar al reproductor.
- **`100vh`/`height:100%` pueden dar 0 en el WebView aunque `innerHeight` sea
  correcto**: en el WebView del móvil `html,body{height:100%}` del embed se
  resuelve a 0 → documento de 818x0 con `overflow:hidden` → pantalla negra con
  audio. Se comprueba con CDP (`div` de prueba con `height:100vh`) y se arregla
  poniendo altura en **píxeles** (`fitDocumentHeight()` en el `HOOK_SCRIPT`).
  Los porcentajes del eje X sí funcionan: no confundir con "no decodifica".
- **`adb shell wm size`/`emu rotate` dejan el emulador con giros raros** y
  `input tap`/`uiautomator` empiezan a discrepar; si pasa, reiniciar el
  emulador (`adb emu kill` + relanzar) en vez de pelear con la rotación.
  Ojo con `pkill -f "qemu-system..."`: el patrón coincide con la propia línea de
  comandos de la shell y la mata (usar `adb emu kill`).
- **Iconos:** se generan con `python3 tools/make-icons.py` (fuente:
  `app/src/main/res/drawable/caiman_icon.png`) para las dos apps. No editar a
  mano los `mipmap-*`: se sobreescriben. Un vector en `mipmap-*dpi` sin
  `<adaptive-icon>` se ve como mancha de color en el launcher (el "punto
  verde" que tenía la app móvil).
