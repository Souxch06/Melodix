// Melodix desktop entry point (Windows/Linux/macOS). GPL-3.0. Based on Myspoti
// (https://github.com/kota-zo/myspoti); see the repository LICENSE and THIRD_PARTY_NOTICES.md.
// New desktop-only code: it reuses the shared :api / :api-spotify / :host-cdp parts as they
// are and changes nothing in the Android app.
package com.melodix.desktop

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
import app.myspoti.spotify.SpotifyApi


internal enum class Tab { HOME, SEARCH, LIBRARY, SETTINGS }


fun main() = application {
    val session = remember { DesktopSession() }
    LaunchedEffect(Unit) { session.start() }
    val stage by session.stage.collectAsState()
    val error by session.error.collectAsState()
    val api by session.api.collectAsState()

    MaterialTheme(colorScheme = melodixScheme, typography = melodixType) {
        Window(
            onCloseRequest = {
                session.close()
                exitApplication()
            },
            title = "Melodix",
            icon = androidx.compose.ui.res.painterResource("icon.png"),
            state = rememberWindowState(width = 1280.dp, height = 860.dp),
        ) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                when {
                    stage == SessionStage.FAILED -> ErrorScreen(error ?: "Erreur inconnue") { session.retry() }
                    stage == SessionStage.READY && api != null -> AppRoot(api!!)
                    else -> SplashScreen(note = when (stage) {
                        SessionStage.STARTING_CHROME -> "Ouverture de Chrome…"
                        SessionStage.WAITING_SIGN_IN -> "En attente du lecteur web…\nConnectez-vous dans la petite fenêtre qui s’est ouverte :\nelle se rangera toute seule."
                        SessionStage.CONNECTING -> "Connexion…"
                        else -> "Chargement…"
                    })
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


@Composable
internal fun AppRoot(api: SpotifyApi) {
    var tab by remember { mutableStateOf(Tab.HOME) }
    var route by remember { mutableStateOf<DesktopRoute>(DesktopRoute.Home) }
    var backStack by remember { mutableStateOf<List<DesktopRoute>>(emptyList()) }
    fun open(r: DesktopRoute) {
        backStack = backStack + route
        route = r
        tab = when (r) {
            DesktopRoute.Home -> Tab.HOME
            DesktopRoute.Search -> Tab.SEARCH
            DesktopRoute.Library, DesktopRoute.Liked -> Tab.LIBRARY
            DesktopRoute.Settings -> Tab.SETTINGS
            else -> tab
        }
    }
    fun back() {
        val prev = backStack.lastOrNull() ?: DesktopRoute.Home
        backStack = backStack.dropLast(1)
        route = prev
    }
    fun openLyricsFor(track: Track) = open(DesktopRoute.LyricsDetail(track.uri, track.name, track.artists.joinToString(", ") { it.name }))
    var fullPlayer by remember { mutableStateOf(false) }
    val playing by api.player.state.collectAsState()
    val cover = playing?.item?.imageUrl
    LaunchedEffect(cover) {
        val picture = cover?.let { loadCover(it) } ?: return@LaunchedEffect
        coverAccent = accentFrom(IntArray(picture.width * picture.height).also { picture.readPixels(it) })
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
                when (val r = route) {
                    DesktopRoute.Home -> HomeScreen(api, onOpen = { open(it) }, onOpenLyrics = { openLyricsFor(it) })
                    DesktopRoute.Search -> SearchScreen(api, onOpen = { open(it) }, onOpenLyrics = { openLyricsFor(it) })
                    DesktopRoute.Library -> LibraryScreen(api, onOpen = { open(it) }, onOpenLyrics = { openLyricsFor(it) }, onOpenLiked = { open(DesktopRoute.Liked) })
                    DesktopRoute.Liked -> LikedScreen(api, back = { back() }, onOpenLyrics = { openLyricsFor(it) })
                    DesktopRoute.Recents -> RecentsScreen(api, back = { back() }, onOpen = { open(it) })
                    DesktopRoute.Settings -> SettingsScreen(onOpen = { open(it) })
                    DesktopRoute.Profile -> ProfileScreen(api, back = { back() }, onOpen = { open(it) })
                    is DesktopRoute.AlbumDetail -> AlbumScreen(api, r.uri, onBack = { back() }, onOpenLyrics = { openLyricsFor(it) })
                    is DesktopRoute.TrackList -> PlaylistScreen(api, r.uri, r.title, onBack = { back() }, onOpenLyrics = { openLyricsFor(it) }, onOpenTrackList = { u, t -> open(routeFor(u, t)) })
                    is DesktopRoute.ArtistDetail -> ArtistScreen(api, r.uri, onBack = { back() }, onOpen = { open(it) }, onOpenLyrics = { openLyricsFor(it) })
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
            open(when (picked) { Tab.HOME -> DesktopRoute.Home; Tab.SEARCH -> DesktopRoute.Search; Tab.LIBRARY -> DesktopRoute.Library; Tab.SETTINGS -> DesktopRoute.Settings })
        }
        }
    if (fullPlayer) FullPlayer(api, onClose = { fullPlayer = false })
    }
}
