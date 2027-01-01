// Melodix desktop entry point (Windows/Linux/macOS). GPL-3.0. Based on Myspoti
// (https://github.com/kota-zo/myspoti); see the repository LICENSE and THIRD_PARTY_NOTICES.md.
// New desktop-only code: it reuses the shared :api / :api-spotify / :host-cdp parts as they
// are and changes nothing in the Android app.
package com.melodix.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import kotlinx.coroutines.launch
import androidx.compose.ui.window.WindowPosition
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropEvent
import kotlinx.coroutines.delay
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.myspoti.api.Track
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.isTraySupported
import app.myspoti.api.MyspotiApi
import app.myspoti.spotify.SpotifyApi


internal enum class Tab { HOME, SEARCH, LIBRARY, EFFECTS, SETTINGS }


/** The signed-in window's shortcuts; null on the other screens. */
internal var appKeys: ((KeyEvent) -> Boolean)? = null
/** Ctrl+L, set by the signed-in screen, which holds the likes. */
private var likedKey: (String) -> Unit = {}

private var windowWidth by pref("window.width", 1280)
private var windowHeight by pref("window.height", 860)
private var windowX by pref("window.x", Int.MIN_VALUE)
private var windowY by pref("window.y", Int.MIN_VALUE)
private var windowMaximized by pref("window.maximized", false)

/** The kept place, only while a screen still shows it: a second screen may have been unplugged. */
internal fun keptPlace(x: Int, y: Int, screens: List<java.awt.Rectangle>): Boolean =
    screens.any { it.contains(x + 100, y + 20) }

private fun startPosition(): WindowPosition {
    val screens = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }
    return if (keptPlace(windowX, windowY, screens)) WindowPosition(windowX.dp, windowY.dp) else WindowPosition.PlatformDefault
}

fun main() {
    var showAsked by mutableStateOf(0)
    val instance = SingleInstance(DesktopPaths.home)
    if (!instance.claim { showAsked++ }) return
    // What no screen showed still reaches the report.
    Thread.setDefaultUncaughtExceptionHandler { thread, e -> appLog("plantage (${thread.name}) : ${e.stackTraceToString()}") }
    application {
        val session = remember { DesktopSession() }
        LaunchedEffect(Unit) {
        Runtime.getRuntime().addShutdownHook(Thread { session.close() })
        session.start()
    }
        val stage by session.stage.collectAsState()
        val error by session.error.collectAsState()
        val api by session.api.collectAsState()
        var shown by remember { mutableStateOf(true) }
        var frame by remember { mutableStateOf<java.awt.Window?>(null) }
        val windowState = rememberWindowState(width = windowWidth.coerceIn(400, 8000).dp, height = windowHeight.coerceIn(400, 8000).dp,
            position = remember { startPosition() }, placement = if (windowMaximized) WindowPlacement.Maximized else WindowPlacement.Floating)
        fun quit() {
            windowMaximized = windowState.placement == WindowPlacement.Maximized
            if (windowState.placement == WindowPlacement.Floating) {
                windowWidth = windowState.size.width.value.toInt(); windowHeight = windowState.size.height.value.toInt()
                (windowState.position as? WindowPosition.Absolute)?.let { windowX = it.x.value.toInt(); windowY = it.y.value.toInt() }
            }
            instance.closing()
            listenCounter.on(null, System.currentTimeMillis())
            currentPlayer?.let { p -> kotlinx.coroutines.runBlocking { saveVolume(p) } }
            session.close()
            exitApplication()
        }
        LaunchedEffect(showAsked) {
            if (showAsked == 0) return@LaunchedEffect
            shown = true
            miniOpen = false
            windowState.isMinimized = false
            delay(100)
            // Windows only lets the program in front give its place: on top for an instant, then back to normal.
            frame?.apply { isAlwaysOnTop = true; toFront(); requestFocus(); isAlwaysOnTop = false }
        }
        Background(onShow = { showAsked++ }, onQuit = ::quit)
        LaunchedEffect(Unit) { while (true) { delay(60_000); appLog(memoryLine()) } }
        // Out of sight (a game in front): what is no longer used goes back to Windows now, not at the next collection.
        LaunchedEffect(shown, miniOpen, windowState.isMinimized) {
            if (!shown || miniOpen || windowState.isMinimized) { delay(3_000); System.gc() }
        }
        if (miniOpen && currentPlayer != null) MiniPlayerWindow()

        MaterialTheme(colorScheme = melodixScheme, typography = melodixType) {
            Window(
                onKeyEvent = { appKeys?.invoke(it) == true },
                onCloseRequest = { if (closeToTray && isTraySupported) shown = false else quit() },
                visible = shown && !(miniOpen && currentPlayer != null),
                title = "Melodix",
                icon = appIcon(),
                state = windowState,
            ) {
                DisposableEffect(window) { frame = window; onDispose { frame = null } }
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * textScale)) {
                    Box(Modifier.fillMaxSize().background(Bg)) {
                        when {
                            stage == SessionStage.FAILED -> ErrorScreen(error ?: "Erreur inconnue") { session.retry() }
                            stage == SessionStage.READY && api != null -> AppRoot(api!!, onSignOut = { session.signOut() }, onLanguage = { session.changeLanguage() }, onQuit = ::quit)
                            else -> SplashScreen(note = when (stage) {
                                SessionStage.STARTING_CHROME -> "Ouverture de Chrome…"
                                SessionStage.WAITING_SIGN_IN -> "En attente du lecteur web…\nConnectez-vous dans la petite fenêtre qui s’est ouverte :\nelle se rangera toute seule."
                                SessionStage.CONNECTING -> "Démarrage du lecteur Spotify…\nLa première fois, cela peut prendre une minute."
                                else -> "Chargement…"
                            })
                        }
                    }
                }
            }
        }
    }
}


@Composable
internal fun SplashScreen(note: String) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Melodix", color = TextPrimary, fontSize = 28.sp)
        Spacer(Modifier.height(12.dp))
        Text(note, color = TextSecondary, fontSize = 14.sp)
    }
}


@Composable
internal fun ErrorScreen(message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Melodix n’a pas pu démarrer", color = TextPrimary, fontSize = 20.sp)
        Spacer(Modifier.height(12.dp))
        Text(message, color = TextSecondary, fontSize = 14.sp)
        Spacer(Modifier.height(20.dp))
        Button(onClick = onRetry) { Text("Réessayer") }
    }
}


@OptIn(ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun AppRoot(account: MyspotiApi, onSignOut: () -> Unit = {}, onLanguage: () -> Unit = {}, onQuit: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val api = remember(account) { DesktopApi(account, scope) }
    var tab by remember { mutableStateOf(Tab.HOME) }
    var route by remember { mutableStateOf<DesktopRoute>(DesktopRoute.Home) }
    var backStack by remember { mutableStateOf<List<DesktopRoute>>(emptyList()) }
    fun open(r: DesktopRoute) {
        if (r == route) return
        backStack = backStack + route
        route = r
        tab = when (r) {
            DesktopRoute.Home -> Tab.HOME
            DesktopRoute.Search -> Tab.SEARCH
            DesktopRoute.Library, DesktopRoute.Liked -> Tab.LIBRARY
            DesktopRoute.Effects -> Tab.EFFECTS
            DesktopRoute.Settings -> Tab.SETTINGS
            else -> tab
        }
    }
    fun back() {
        val prev = backStack.lastOrNull() ?: return
        open(prev)
        backStack = backStack.dropLast(2)
    }
    var fullPlayer by remember { mutableStateOf(false) }
    val playing by api.player.state.collectAsState()
    val cover = playing?.item?.imageUrl
    LaunchedEffect(cover) {
        val picture = cover?.let { loadCover(it) } ?: return@LaunchedEffect
        coverAccent = accentFrom(picture)
    }
    LaunchedEffect(api) { restorePlayback(api, api.player) }
    // The web player's own levels; the setting and a restored backup both act at once.
    LaunchedEffect(account, streamingQuality) { (account as? SpotifyApi)?.player?.setAudioQuality(streamingQuality) }
    LaunchedEffect(Unit) { if (appVersion != null) runCatching { checkUpdate() }.getOrNull()?.let { notice = "Melodix ${it.version} est disponible : Paramètres, Mises à jour" } }
    DisposableEffect(api) {
        currentPlayer = api.player
        appKeys = { e ->
            when {
                e.type != KeyEventType.KeyDown -> false
                e.key == Key.Escape -> { if (fullPlayer) fullPlayer = false else back(); true }
                e.isCtrlPressed && e.key == Key.F -> { fullPlayer = false; open(DesktopRoute.Search); true }
                typing -> false
                e.key == Key.Spacebar -> { scope.act { if (api.player.state.value?.isPaused == false) api.player.pause() else api.player.resume() }; true }
                e.isCtrlPressed && e.key == Key.DirectionRight -> { scope.act { api.player.next() }; true }
                e.isCtrlPressed && e.key == Key.DirectionLeft -> { scope.act { api.player.previous() }; true }
                e.isCtrlPressed && (e.key == Key.DirectionUp || e.key == Key.DirectionDown) -> {
                    val step = if (e.key == Key.DirectionUp) 0.05 else -0.05
                    scope.act { api.player.setVolume((api.player.volume() + step).coerceIn(0.0, 1.0)) }; true
                }
                e.isCtrlPressed && e.key == Key.S -> { scope.act { api.player.setShuffle(api.player.state.value?.shuffle != true) }; true }
                e.isCtrlPressed && e.key == Key.R -> {
                    scope.act {
                        api.player.setRepeat(when (api.player.state.value?.repeat) { app.myspoti.api.Repeat.CONTEXT -> app.myspoti.api.Repeat.TRACK; app.myspoti.api.Repeat.TRACK -> app.myspoti.api.Repeat.OFF; else -> app.myspoti.api.Repeat.CONTEXT })
                    }; true
                }
                e.isCtrlPressed && e.key == Key.L -> { api.player.state.value?.item?.let { likedKey(it.uri) }; true }
                e.isCtrlPressed && e.key == Key.M -> { miniOpen = true; true }
                else -> false
            }
        }
        onDispose { appKeys = null; currentPlayer = null }
    }
    val likes = remember(api) { Likes(api, scope) }
    likedKey = { likes.toggle(it, it !in likes.uris) }
    // Folders and audio files dragged onto the window join the PC's music.
    val drop = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val files = (event.dragData() as? DragData.FilesList)?.let { droppedAudio(it.readFiles()) }.orEmpty()
                if (files.isEmpty()) return false
                LocalLibrary.add(files)
                scope.launch { LocalLibrary.scan() }
                notice = "Ajouté à vos fichiers locaux"
                return true
            }
        }
    }
    CompositionLocalProvider(LocalNav provides Nav(api, likes, scope) { open(it) }) {
    PlaybackExtras(api)
    Box(Modifier.fillMaxSize().dragAndDropTarget(shouldStartDragAndDrop = { true }, target = drop)) {
        WallpaperLayer()
        Box(Modifier.fillMaxSize()) {
                when (val r = route) {
                    DesktopRoute.Home -> HomeScreen(api, onOpen = { open(it) })
                    DesktopRoute.Search -> SearchScreen(api, onOpen = { open(it) })
                    DesktopRoute.Library -> LibraryScreen(api, onOpen = { open(it) }, onOpenLiked = { open(DesktopRoute.Liked) })
                    is DesktopRoute.Folder -> LibraryScreen(api, onOpen = { open(it) }, onOpenLiked = {}, folder = r, onBack = { back() })
                    DesktopRoute.Liked -> LikedScreen(api, back = { back() })
                    DesktopRoute.Recents -> RecentsScreen(api, back = { back() }, onOpen = { open(it) })
                    is DesktopRoute.Page -> androidx.compose.runtime.key(r.key) { r.content { back() } }
                    DesktopRoute.Effects -> EffectsScreen()
                    DesktopRoute.Settings -> SettingsScreen(onSignOut, onLanguage, onQuit)
                    DesktopRoute.Profile -> ProfileScreen(api, back = { back() }, onOpen = { open(it) })
                    is DesktopRoute.AlbumDetail -> AlbumScreen(api, r.uri, onBack = { back() })
                    is DesktopRoute.TrackList -> PlaylistScreen(api, r.uri, r.title, onBack = { back() })
                    is DesktopRoute.ArtistDetail -> ArtistScreen(api, r.uri, onBack = { back() }, onOpen = { open(it) })
                    is DesktopRoute.ShowDetail -> ShowScreen(api, r.uri, onBack = { back() })
                    is DesktopRoute.AudiobookDetail -> AudiobookScreen(api, r.uri, onBack = { back() })
                    is DesktopRoute.UserDetail -> UserScreen(api, r.uri, onBack = { back() }, onOpen = { open(it) })
                    is DesktopRoute.LyricsDetail -> LyricsScreen(api, r.trackUri, r.title, r.artist, onBack = { back() })
                }
        }
        // The bars float over the page, which fades to black under them.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Bg.copy(alpha = 0.9f)))),
        ) {
        PlayerBar(api, onExpand = { fullPlayer = true })
        BottomBar(tab) { picked ->
            tab = picked
            open(when (picked) { Tab.HOME -> DesktopRoute.Home; Tab.SEARCH -> DesktopRoute.Search; Tab.LIBRARY -> DesktopRoute.Library; Tab.EFFECTS -> DesktopRoute.Effects; Tab.SETTINGS -> DesktopRoute.Settings })
        }
        }
    if (fullPlayer) FullPlayer(api, onClose = { fullPlayer = false })
    notice?.let { text ->
        LaunchedEffect(text) { delay(2_500); notice = null }
        Text(
            text, color = Color.Black, fontSize = 14.sp,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = BarsRoom).background(Color.White, CircleShape).padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
    }
    }
}
