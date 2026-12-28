// Melodix desktop entry point (Windows/Linux/macOS). GPL-3.0. Based on Myspoti
// (https://github.com/kota-zo/myspoti); see the repository LICENSE and THIRD_PARTY_NOTICES.md.
// New desktop-only code: it reuses the shared :api / :api-spotify / :host-cdp parts as they
// are and changes nothing in the Android app.
package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.myspoti.api.Album
import app.myspoti.api.Artist
import app.myspoti.api.HomeFeed
import app.myspoti.api.MediaCard
import app.myspoti.api.NowPlaying
import app.myspoti.api.Playlist
import app.myspoti.api.LibraryFilter
import app.myspoti.api.LibraryItem
import app.myspoti.api.LibrarySort
import app.myspoti.api.Repeat
import app.myspoti.api.SearchResults
import app.myspoti.api.TimeRange
import app.myspoti.api.Track
import app.myspoti.api.best
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

internal val Bg = Color(0xFF000000)
internal val Panel = Color(0xFF121214)
internal val Panel2 = Color(0xFF1C1C1E)
/** The same five colours as the phone's icons; the choice is kept in Melodix's folder. */
internal val Accents = listOf(0xFF1ED760, 0xFF509BF5, 0xFFAF7AF6, 0xFFF573A0, 0xFFFF9E3D).map { Color(it) }
private val accentFile = java.io.File(DesktopPaths.home, "accent.txt")
internal var Accent by mutableStateOf(Accents.getOrElse(runCatching { accentFile.readText().trim().toInt() }.getOrDefault(0)) { Accents[0] })
    private set

internal fun chooseAccent(color: Color) {
    Accent = color
    runCatching { accentFile.writeText(Accents.indexOf(color).toString()) }
}

internal fun frKind(name: String): String = when (name) {
    "ALL" -> "Tout"; "PLAYLIST", "PLAYLISTS" -> "Playlists"; "ALBUM", "ALBUMS" -> "Albums"; "ARTIST", "ARTISTS" -> "Artistes"
    "SHOW", "SHOWS", "PODCASTS" -> "Podcasts"; "AUDIOBOOK", "AUDIOBOOKS" -> "Livres audio"; "TRACK" -> "Titre"; "FOLDER" -> "Dossier"; "COLLECTION" -> "Collection"
    else -> name.lowercase().replaceFirstChar { it.titlecase() }
}
internal val TextPrimary = Color(0xFFFFFFFF)
internal val TextSecondary = Color(0xFFB3B3B3)
internal val melodixScheme get() = darkColorScheme(primary = Accent, background = Bg, surface = Panel)

internal enum class Tab { HOME, SEARCH, LIBRARY, SETTINGS }

fun main() = application {
    val session = remember { DesktopSession() }
    LaunchedEffect(Unit) { session.start() }
    val stage by session.stage.collectAsState()
    val error by session.error.collectAsState()
    val api by session.api.collectAsState()

    MaterialTheme(colorScheme = melodixScheme) {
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
private fun SplashScreen(note: String) {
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
private fun ErrorScreen(message: String, onRetry: () -> Unit) {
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
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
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
        PlayerBar(api, onExpand = { fullPlayer = true }, onOpenLyrics = { t ->
            open(DesktopRoute.LyricsDetail(t.uri, t.name, t.artists.joinToString(", ") { it.name }))
        })
        BottomBar(tab) { picked ->
            tab = picked
            open(when (picked) { Tab.HOME -> DesktopRoute.Home; Tab.SEARCH -> DesktopRoute.Search; Tab.LIBRARY -> DesktopRoute.Library; Tab.SETTINGS -> DesktopRoute.Settings })
        }
    }
    if (fullPlayer) FullPlayer(api, onClose = { fullPlayer = false }, onLyrics = { t -> fullPlayer = false; openLyricsFor(t) })
    }
}

/** The phone's floating tab bar: a pill, and the search circle beside it. */
@Composable
private fun BottomBar(tab: Tab, onPick: (Tab) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(CircleShape).background(Panel2).padding(6.dp)) {
            for ((t, label, glyph) in listOf(Triple(Tab.HOME, "Accueil", Glyphs.home), Triple(Tab.LIBRARY, "Bibliothèque", Glyphs.library), Triple(Tab.SETTINGS, "Paramètres", Glyphs.settings))) {
                TabItem(label, glyph, tab == t) { onPick(t) }
            }
        }
        Spacer(Modifier.width(10.dp))
        Box(Modifier.clip(CircleShape).background(Panel2).padding(6.dp)) { TabItem("Recherche", Glyphs.search, tab == Tab.SEARCH) { onPick(Tab.SEARCH) } }
    }
}

@Composable
private fun TabItem(label: String, glyph: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) Accent else TextSecondary
    Column(
        Modifier.clip(CircleShape).background(if (selected) Color.White.copy(alpha = 0.12f) else Color.Transparent)
            .clickable { onClick() }.padding(horizontal = 22.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(glyph, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(color))
        Text(label, color = color, fontSize = 11.sp)
    }
}

@Composable
private fun SettingsScreen(onOpen: (DesktopRoute) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Paramètres", color = TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        SectionTitle("Couleur d’accentuation")
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Accents.forEachIndexed { i, c ->
                Box(Modifier.size(40.dp).clip(CircleShape).background(c)
                    .border(3.dp, if (c == Accent) TextPrimary else Color.Transparent, CircleShape)
                    .semantics { contentDescription = listOf("Vert", "Bleu", "Violet", "Rose", "Orange")[i] }
                    .clickable { chooseAccent(c) })
            }
        }
        SectionTitle("Mon compte")
        TextButton(onClick = { onOpen(DesktopRoute.Profile) }) { Text("Mon profil", color = Accent, fontSize = 15.sp) }
        TextButton(onClick = { onOpen(DesktopRoute.Recents) }) { Text("Écoutés récemment", color = Accent, fontSize = 15.sp) }
    }
}

private var homeFeed: HomeFeed? = null

@Composable
private fun HomeScreen(api: SpotifyApi, onOpen: (DesktopRoute) -> Unit, onOpenLyrics: (Track) -> Unit) {
    var feed by remember { mutableStateOf(homeFeed) }
    var loadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(api) {
        try {
            feed = api.home.feed().also { homeFeed = it }
        } catch (e: Exception) {
            loadError = e.message ?: "Impossible de charger l’accueil"
        }
    }
    val scope = rememberCoroutineScope()

    fun playCard(card: MediaCard) {
        scope.launch {
            runCatching {
                when (card.kind.name) {
                    "TRACK" -> api.player.play(card.uri)
                    else -> api.player.play(card.uri)
                }
            }
        }
    }

    fun openCard(card: MediaCard) {
        onOpen(routeFor(card.uri, card.title))
    }

    when {
        feed == null && loadError != null -> MessageBox(loadError!!)
        feed == null -> MessageBox("Chargement de l’accueil…")
        else -> {
            val f = feed!!
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
                Text(f.greeting, color = TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                f.shelves.forEach { shelf ->
                    if (shelf.title != null) {
                        Spacer(Modifier.height(24.dp))
                        Text(shelf.title!!, color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        shelf.items.forEach { card -> MediaCardTile(card) { openCard(card) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaCardTile(card: MediaCard, onClick: () -> Unit) {
    Column(
        Modifier.width(150.dp).clip(RoundedCornerShape(10.dp)).background(Panel)
            .clickable { onClick() }.padding(12.dp),
    ) {
        CardImage(card.images.best(300)?.url, Modifier.fillMaxWidth().height(126.dp).clip(RoundedCornerShape(8.dp)))
        Spacer(Modifier.height(8.dp))
        Text(card.title, color = TextPrimary, fontSize = 14.sp, maxLines = 2)
        card.subtitle?.let {
            Spacer(Modifier.height(2.dp))
            Text(it, color = TextSecondary, fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun SearchScreen(api: SpotifyApi, onOpen: (DesktopRoute) -> Unit, onOpenLyrics: (Track) -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty()) { results = null; return }
        loading = true
        scope.launch {
            results = runCatching { api.search.all(q, limit = 20) }.getOrNull()
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // A text field whose placeholder shows until the user types. Enter runs the search too.
            var text by remember { mutableStateOf(query) }
            androidx.compose.foundation.layout.Box(
                Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(Panel2)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                if (text.isEmpty()) Text("Que souhaitez-vous écouter ?", color = TextSecondary, fontSize = 15.sp)
                BasicTextField(
                    value = text,
                    onValueChange = { text = it; query = it; if (it.isBlank()) results = null },
                    textStyle = androidx.compose.ui.text.TextStyle(color = TextPrimary, fontSize = 15.sp),
                    cursorBrush = SolidColor(Accent),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { runSearch() }),
                )
            }
            Spacer(Modifier.width(12.dp))
            Button(onClick = { runSearch() }) { Text("Rechercher") }
        }
        Spacer(Modifier.height(16.dp))
        when {
            loading -> MessageBox("Recherche…")
            query.isNotBlank() && results == null -> MessageBox("Aucun résultat, ou la recherche a échoué.")
            results != null -> {
                val r = results!!
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (r.tracks.items.isNotEmpty()) {
                        item { SectionTitle("Titres") }
                        items(r.tracks.items) { track ->
                            TrackRow(track) { scope.launch { runCatching { api.player.play(track.uri) } } }
                        }
                    }
                    if (r.albums.items.isNotEmpty()) {
                        item { SectionTitle("Albums") }
                        items(r.albums.items) { album ->
                            AlbumRow(album) { onOpen(DesktopRoute.AlbumDetail(album.uri)) }
                        }
                    }
                    if (r.playlists.items.isNotEmpty()) {
                        item { SectionTitle("Playlists") }
                        items(r.playlists.items) { playlist ->
                            PlaylistRow(playlist) { onOpen(routeFor(playlist.uri, playlist.name)) }
                        }
                    }
                    if (r.artists.items.isNotEmpty()) {
                        item { SectionTitle("Artistes") }
                        items(r.artists.items) { artist ->
                            ArtistRow(artist) { onOpen(DesktopRoute.ArtistDetail(artist.uri)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, color = TextPrimary, fontSize = 18.sp, modifier = Modifier.padding(vertical = 10.dp))
}

@Composable
private fun LibraryScreen(api: SpotifyApi, onOpen: (DesktopRoute) -> Unit, onOpenLyrics: (Track) -> Unit, onOpenLiked: () -> Unit) {
    var items by remember { mutableStateOf<List<LibraryItem>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf<LibraryFilter>(LibraryFilter.ALL) }
    var newPlaylist by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        try {
            items = api.library.items(filter = filter, limit = 100).items
            loadError = null
        } catch (e: Exception) {
            loadError = e.message ?: "Impossible de charger votre bibliothèque"
        }
    }
    LaunchedEffect(api, filter) { load() }

    val list = items
    when {
        loadError != null -> MessageBox(loadError!!)
        list == null -> MessageBox("Chargement de votre bibliothèque…")
        else -> LazyColumn(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { Text("Bibliothèque", color = TextPrimary, fontSize = 24.sp); Spacer(Modifier.height(12.dp)) }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LibraryFilter.entries.forEach { f ->
                        val selected = f == filter
                        Box(Modifier.clip(RoundedCornerShape(16.dp)).background(if (selected) Accent else Panel2).clickable {
                            filter = f
                        }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Text(frKind(f.name), color = if (selected) Color.Black else TextPrimary, fontSize = 13.sp)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onOpenLiked) { Text("Titres likés", color = Accent, fontSize = 15.sp) }
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(Panel2).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        if (newPlaylist.isEmpty()) Text("Nom de la nouvelle playlist", color = TextSecondary, fontSize = 13.sp)
                        BasicTextField(newPlaylist, { newPlaylist = it }, textStyle = androidx.compose.ui.text.TextStyle(color = TextPrimary, fontSize = 13.sp), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        val name = newPlaylist.trim()
                        if (name.isNotEmpty()) scope.launch {
                            runCatching { api.playlists.create(name); newPlaylist = ""; load() }
                        }
                    }) { Text("Créer") }
                }
                Spacer(Modifier.height(12.dp))
            }
            items(list) { item ->
                LibraryRow(item) { onOpen(routeFor(item.uri, item.name)) }
            }
        }
    }
}

@Composable
private fun LibraryRow(item: LibraryItem, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardImage(item.images.best(200)?.url, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(item.name, color = TextPrimary, fontSize = 15.sp, maxLines = 1)
            Text(frKind(item.kind.name), color = TextSecondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun TrackRow(track: Track, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardImage(track.album?.images?.best(200)?.url, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(track.name, color = TextPrimary, fontSize = 15.sp, maxLines = 1)
            Text(track.artists.joinToString(", ") { it.name }, color = TextSecondary, fontSize = 12.sp, maxLines = 1)
        }
        Text(formatMs(track.durationMs), color = TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun AlbumRow(album: Album, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardImage(album.images.best(200)?.url, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(album.name, color = TextPrimary, fontSize = 15.sp, maxLines = 1)
            Text(album.artists.joinToString(", ") { it.name }, color = TextSecondary, fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun PlaylistRow(playlist: Playlist, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardImage(playlist.images.best(200)?.url, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(playlist.name, color = TextPrimary, fontSize = 15.sp, maxLines = 1)
            Text("Playlist", color = TextSecondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ArtistRow(artist: Artist, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardImage(artist.images.best(200)?.url, Modifier.size(48.dp).clip(CircleShape))
        Spacer(Modifier.width(14.dp))
        Text(artist.name, color = TextPrimary, fontSize = 15.sp, maxLines = 1)
    }
}

@Composable
private fun PlayerBar(api: SpotifyApi, onExpand: () -> Unit, onOpenLyrics: (Track) -> Unit) {
    val state by api.player.state.collectAsState()
    val queue by api.player.queue.collectAsState()
    val scope = rememberCoroutineScope()
    var showQueue by remember { mutableStateOf(false) }
    var showDevices by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf<Double?>(null) }
    var likedCurrent by remember { mutableStateOf(false) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state?.isPaused, state?.item?.uri) {
        while (state != null && !state!!.isPaused && state!!.item != null) { nowMs = System.currentTimeMillis(); delay(500) }
    }
    LaunchedEffect(state?.item?.uri) {
        val uri = state?.item?.uri
        likedCurrent = if (uri.isNullOrBlank()) false else runCatching { api.library.contains(listOf(uri)).firstOrNull() == true }.getOrDefault(false)
        volume = runCatching { api.player.volume() }.getOrNull()
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(RoundedCornerShape(24.dp))
            .background(Panel2).padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        val st = state
        val playing = st?.item
        val repeat = st?.repeat ?: Repeat.OFF
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                CardImage(playing?.imageUrl, Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).clickable { onExpand() }.semantics { contentDescription = "Ouvrir le lecteur" })
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(playing?.name ?: "Rien en lecture", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(playing?.artists?.joinToString(", ") { it.name } ?: "Choisissez un titre", color = TextSecondary, fontSize = 13.sp, maxLines = 1)
                }
                if (playing != null) {
                    Spacer(Modifier.width(10.dp))
                    PlayerGlyph(if (likedCurrent) Glyphs.liked else Glyphs.like, "J’aime", active = likedCurrent) {
                        val uri = playing.uri
                        likedCurrent = !likedCurrent
                        scope.launch { runCatching { if (likedCurrent) api.library.add(listOf(uri)) else api.library.remove(listOf(uri)) } }
                    }
                }
            }
            // Shuffle, previous, play, next, repeat: the phone's row.
            PlayerGlyph(Glyphs.shuffle, "Aléatoire", active = st?.shuffle == true, dot = st?.shuffle == true) {
                scope.launch { runCatching { api.player.setShuffle(st?.shuffle != true) } }
            }
            PlayerGlyph(Glyphs.previous, "Précédent", size = 30) { scope.launch { runCatching { api.player.previous() } } }
            PlayerGlyph(if (st?.isPaused != false) Glyphs.play else Glyphs.pause, "Lecture ou pause", size = 40) {
                scope.launch { runCatching { if (st == null || st.isPaused) api.player.resume() else api.player.pause() } }
            }
            PlayerGlyph(Glyphs.next, "Suivant", size = 30) { scope.launch { runCatching { api.player.next() } } }
            PlayerGlyph(if (repeat == Repeat.TRACK) Glyphs.repeatOne else Glyphs.repeat, "Répétition", active = repeat != Repeat.OFF, dot = repeat != Repeat.OFF) {
                scope.launch {
                    runCatching {
                        api.player.setRepeat(when (repeat) { Repeat.OFF -> Repeat.CONTEXT; Repeat.CONTEXT -> Repeat.TRACK; Repeat.TRACK -> Repeat.OFF })
                    }
                }
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (playing != null) TextButtonSmall("Paroles") {
                    onOpenLyrics(Track(playing.uri, playing.name, playing.durationMs, playing.artists, album = playing.album))
                }
                TextButtonSmall("File") { showQueue = !showQueue }
                TextButtonSmall("Appareils") { showDevices = !showDevices }
                volume?.let { v ->
                    ThinBar(v.toFloat().coerceIn(0f, 1f), Modifier.width(110.dp)) { nv ->
                        volume = nv.toDouble()
                        scope.launch { runCatching { api.player.setVolume(nv.toDouble()) } }
                    }
                }
            }
        }
        if (showQueue) {
            val q = queue
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                Text("File d’attente", color = TextPrimary, fontSize = 14.sp)
                q?.queued.orEmpty().forEach { np ->
                    Row(Modifier.fillMaxWidth().clickable { scope.launch { runCatching { api.player.skipTo(np) } } }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(np.name, color = TextPrimary, fontSize = 13.sp, maxLines = 1)
                            Text(np.artists.joinToString(", ") { it.name }, color = TextSecondary, fontSize = 11.sp, maxLines = 1)
                        }
                        TextButton(onClick = { scope.launch { runCatching { api.player.skipTo(np) } } }) { Text("Lire", color = Accent, fontSize = 12.sp) }
                    }
                }
                q?.nextUp.orEmpty().forEach { np ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(np.name, color = TextSecondary, fontSize = 13.sp, maxLines = 1)
                            Text("À suivre · ${np.artists.joinToString(", ") { it.name }}", color = TextSecondary, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (showDevices) {
            DevicesPanel(api) { showDevices = false }
        }
        val current = st?.takeIf { it.item != null }
        if (current != null) {
            val item = current.item!!
            val duration = item.durationMs.coerceAtLeast(1)
            val pos = current.positionAt(nowMs).coerceIn(0, duration)
            val shown = (pos.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatMs(pos), color = TextSecondary, fontSize = 11.sp)
                ThinBar(shown, Modifier.weight(1f).padding(horizontal = 10.dp)) { frac ->
                    scope.launch { runCatching { api.player.seek((frac * duration).toLong()) } }
                }
                Text(formatMs(duration), color = TextSecondary, fontSize = 11.sp)
            }
        }
    }
}

/** A thin bar, clicked to seek or set. */
@Composable
internal fun ThinBar(value: Float, modifier: Modifier, onSet: (Float) -> Unit) {
    val set by rememberUpdatedState(onSet)
    Box(
        modifier.height(20.dp).pointerInput(Unit) { detectTapGestures { set((it.x / size.width).coerceIn(0f, 1f)) } },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)))
        Box(Modifier.fillMaxWidth(value).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.9f)))
    }
}

@Composable
internal fun PlayerGlyph(glyph: ImageVector, label: String, size: Int = 24, active: Boolean = true, dot: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier.padding(horizontal = 6.dp).clip(CircleShape).clickable { onClick() }.padding(8.dp)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(glyph, null, Modifier.size(size.dp), colorFilter = ColorFilter.tint(if (dot) Accent else Color.White), alpha = if (active || size > 24) 1f else 0.55f)
        if (size == 24) Box(Modifier.padding(top = 2.dp).size(4.dp).background(if (dot) Accent else Color.Transparent, CircleShape))
    }
}

@Composable
private fun TextButtonSmall(label: String, onClick: () -> Unit) {
    Box(Modifier.padding(horizontal = 6.dp).clip(RoundedCornerShape(6.dp)).clickable { onClick() }.padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(label, color = TextSecondary, fontSize = 12.sp)
    }
}

@Composable
internal fun MessageBox(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = TextSecondary, fontSize = 15.sp)
    }
}

/** Covers already decoded: scrolling and going back show them at once. */
private val covers = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > 200
})

/** As the Android app does: Spotify also names covers by id, which no web request understands. */
private fun coverUrl(url: String): String = when {
    url.startsWith("spotify:image:") -> "https://i.scdn.co/image/" + url.removePrefix("spotify:image:")
    url.startsWith("spotify:mosaic:") -> "https://mosaic.scdn.co/300/" + url.removePrefix("spotify:mosaic:").split(':').joinToString("")
    else -> url
}

@Composable
internal fun CardImage(url: String?, modifier: Modifier = Modifier) {
    var bitmap by remember(url) { mutableStateOf(url?.let { covers[it] }) }
    LaunchedEffect(url) {
        if (url.isNullOrBlank() || bitmap != null) return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = URL(coverUrl(url)).openStream().use { it.readBytes() }
                org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
            }.getOrNull()?.also { covers[url] = it }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(bmp, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(Panel2))
    }
}

internal fun formatMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0) / 1000).toInt()
    val m = totalSec / 60
    val s = totalSec % 60
    return "%d:%02d".format(m, s)
}
