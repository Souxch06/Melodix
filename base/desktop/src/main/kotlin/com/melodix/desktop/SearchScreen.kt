package com.melodix.desktop

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Album
import app.myspoti.api.Artist
import app.myspoti.api.Episode
import app.myspoti.api.MediaCard
import app.myspoti.api.MediaKind
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Page
import app.myspoti.api.Playlist
import app.myspoti.api.Search
import app.myspoti.api.SearchResults
import app.myspoti.api.Track
import app.myspoti.api.Uri
import app.myspoti.api.best
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class SearchKind(val label: String) {
    ALL("Tout"), TRACKS("Titres"), ARTISTS("Artistes"), ALBUMS("Albums"), PLAYLISTS("Playlists"), SHOWS("Podcasts"),
    EPISODES("Épisodes"), AUDIOBOOKS("Livres audio"), USERS("Profils"), GENRES("Genres"),
}

// Kept outside the screen: coming back from a result finds the search as it was left.
private var lastQuery = ""
private var lastKind = SearchKind.ALL

/** The results opened here, newest first ([packCards]): Spotify's own list only knows its apps' searches. */
private var opened by pref("search.recent", "")

internal fun forgetSearches() { opened = ""; startSearch("") }

/** What the search page shows when it next opens. */
internal fun startSearch(query: String, kind: SearchKind = SearchKind.ALL) { lastQuery = query; lastKind = kind }

internal fun packCards(cards: List<MediaCard>): String = cards.joinToString("\n") { c ->
    listOf(c.uri, c.kind.name, c.title, c.subtitle.orEmpty(), c.images.best(200)?.url.orEmpty()).joinToString("\t") { it.replace(Regex("[\t\n]"), " ") }
}

internal fun unpackCards(text: String): List<MediaCard> = text.lines().mapNotNull { line ->
    val f = line.split('\t').takeIf { it.size == 5 } ?: return@mapNotNull null
    val kind = MediaKind.entries.firstOrNull { it.name == f[1] } ?: return@mapNotNull null
    MediaCard(f[0], kind, f[2], f[3].ifBlank { null }, listOfNotNull(f[4].ifBlank { null }?.let { app.myspoti.api.Image(it) }))
}

private fun noteOpened(card: MediaCard) { opened = packCards((listOf(card) + unpackCards(opened)).distinctBy { it.uri }.take(20)) }

private suspend fun searchPage(search: Search, kind: SearchKind, q: String, offset: Int): Page<out Any> = when (kind) {
    SearchKind.ALL -> error("not a list")
    SearchKind.TRACKS -> search.tracks(q, offset)
    SearchKind.ARTISTS -> search.artists(q, offset)
    SearchKind.ALBUMS -> search.albums(q, offset)
    SearchKind.PLAYLISTS -> search.playlists(q, offset)
    SearchKind.SHOWS -> search.shows(q, offset)
    SearchKind.EPISODES -> search.episodes(q, offset)
    SearchKind.AUDIOBOOKS -> search.audiobooks(q, offset)
    SearchKind.USERS -> search.users(q, offset)
    SearchKind.GENRES -> search.genres(q, offset)
}

@Composable
internal fun SearchScreen(api: MyspotiApi, onOpen: (DesktopRoute) -> Unit) {
    var query by remember { mutableStateOf(lastQuery) }
    var kind by remember { mutableStateOf(lastKind) }
    // As on the phone: it searches as you type, once the typing pauses.
    var asked by remember { mutableStateOf(lastQuery.trim()) }
    LaunchedEffect(query) {
        lastQuery = query
        if (query.isNotBlank()) delay(350)
        asked = query.trim()
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Column(Modifier.fillMaxSize()) {
        PageTitle("Recherche")
        Row(Modifier.padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
            TextInput(query, "Que souhaitez-vous écouter ?", Modifier.weight(1f).focusRequester(focus)) { query = it }
            if (query.isNotEmpty()) IconButton(onClick = { query = ""; focus.requestFocus() }) {
                Image(BrowseGlyphs.close, "Effacer la recherche", Modifier.size(22.dp), colorFilter = ColorFilter.tint(TextSecondary))
            }
        }
        if (asked.isEmpty()) return@Column SearchStart(api, onOpen)
        val link = pastedUri(asked)
        if (link != null) {
            val playable = link.startsWith("spotify:track:") || link.startsWith("spotify:episode:")
            val scope = rememberCoroutineScope()
            return@Column MediaRow(null, if (playable) "Lire ce lien Spotify" else "Ouvrir ce lien Spotify", linkKind(link), {
                if (playable) scope.act { api.player.play(link) } else onOpen(routeFor(link, "Playlist"))
            })
        }
        val suggestions = rememberLoad(asked) { api.search.suggestions(asked, 6) }.value.orEmpty().filter { !it.equals(asked, ignoreCase = true) }
        if (suggestions.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter).padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (term in suggestions) Row(
                Modifier.clip(CircleShape).border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape).clickable(role = Role.Button) { query = term }.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(Glyphs.search, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(TextSecondary))
                Text(term, color = TextPrimary, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (k in SearchKind.entries) Chip(k.label, k == kind) { kind = k; lastKind = k }
        }
        if (kind == SearchKind.ALL) AllResults(api, asked) { kind = it; lastKind = it } else KindResults(api, kind, asked)
    }
}

/** Nothing typed: what was opened from a search lately, then the catalogue's categories. */
@Composable
private fun SearchStart(api: MyspotiApi, onOpen: (DesktopRoute) -> Unit) {
    val nav = LocalNav.current
    val account = rememberLoad(api) { api.search.recent() }
    val recent = (unpackCards(opened) + account.value.orEmpty()).distinctBy { it.uri }
    val categories = rememberLoad(api) { api.home.categories() }
    BoxWithConstraints {
        val cols = (maxWidth / 220.dp).toInt().coerceIn(2, 6)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 20.dp, bottom = BarsRoom)) {
            if (recent.isNotEmpty()) item {
                ShelfRow("Recherches récentes", recent, action = "Effacer", onAll = {
                    nav.scope.act { opened = ""; account.value = emptyList(); api.search.clearRecent() }
                })
            }
            item { SectionTitle("Parcourir tout") }
            val list = categories.value
            if (list == null && categories.failed) item { Failed { categories.attempt++ } }
            val tiles = list?.let { all -> listOf(null) + all } ?: return@LazyColumn
            items(tiles.chunked(cols)) { row ->
                Row(Modifier.padding(horizontal = Gutter).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { c ->
                        if (c == null) CategoryTile("Nouveautés", Color(0xFFE8115B), null, Modifier.weight(1f)) { onOpen(whatsNewPage) }
                        else CategoryTile(c.title, hexColor(c.color) ?: Panel2, c.images.best(300)?.url, Modifier.weight(1f)) { onOpen(categoryPage(c.uri, c.title)) }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** "#RRGGBB", as Spotify gives its colours. */
internal fun hexColor(hex: String?): Color? = hex?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }

/** The category's name on its colour, its picture fading into it. */
@Composable
private fun CategoryTile(title: String, color: Color, image: String?, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(116.dp).clip(RoundedCornerShape(18.dp)).background(color).clickable(role = Role.Button, onClick = onClick)) {
        if (image != null) {
            CardImage(image, Modifier.align(Alignment.CenterEnd).size(116.dp))
            Box(Modifier.align(Alignment.CenterEnd).size(116.dp).background(Brush.horizontalGradient(listOf(color, color.copy(alpha = 0.1f)))))
        }
        // A pale colour would swallow the white title.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.3f), Color.Transparent))))
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
    }
}

internal fun categoryPage(uri: Uri, title: String) = DesktopRoute.Page(uri) { onBack -> CategoryScreen(uri, title, onBack) }

@Composable
private fun CategoryScreen(uri: Uri, title: String, onBack: () -> Unit) {
    val api = LocalNav.current.api
    val load = rememberLoad(uri) { api.home.category(uri) }
    val page = load.value ?: return LoadingPage(load, onBack)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding) {
        item { BackHead(page.title.ifBlank { title }, null, onBack); Spacer(Modifier.height(16.dp)) }
        items(page.shelves) { shelf -> ShelfRow(shelf.title.orEmpty(), shelf.items) }
        if (page.shelves.isEmpty()) item { Note("Rien à afficher dans cette catégorie.") }
    }
}

private class Results(val music: SearchResults, val shows: List<MediaCard>, val episodes: List<Episode>)

/** The best answer: an artist called exactly that, else the first song. */
internal fun topResult(query: String, results: SearchResults): MediaCard? =
    (results.artists.items.firstOrNull()?.takeIf { it.name.equals(query, ignoreCase = true) }?.card()
        ?: results.tracks.items.firstOrNull()?.card() ?: results.artists.items.firstOrNull()?.card())

@Composable
private fun AllResults(api: MyspotiApi, query: String, onKind: (SearchKind) -> Unit) {
    val nav = LocalNav.current
    val load = rememberLoad(query) {
        coroutineScope {
            val shows = async { orNull { api.search.shows(query, 0, 5).items }.orEmpty() }
            val episodes = async { orNull { api.search.episodes(query, 0, 5).items }.orEmpty() }
            val music = api.search.all(query, limit = 10)
            nav.scope.launch { nav.likes.fetch(music.tracks.items) }
            Results(music, shows.await(), episodes.await())
        }
    }
    val r = load.value
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (r == null) {
            if (load.failed) item { Failed("La recherche a échoué. Vérifiez votre connexion.") { load.attempt++ } } else skeletonRows(8)
            return@LazyColumn
        }
        val sections = listOf(
            SearchKind.TRACKS to r.music.tracks.items, SearchKind.ARTISTS to r.music.artists.items, SearchKind.ALBUMS to r.music.albums.items,
            SearchKind.PLAYLISTS to r.music.playlists.items, SearchKind.SHOWS to r.shows, SearchKind.EPISODES to r.episodes,
        ).filter { it.second.isNotEmpty() }
        topResult(query, r.music)?.let { item { TopResult(it) } }
        for ((kind, list) in sections) {
            item {
                Row(Modifier.fillMaxWidth().padding(end = Gutter), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionTitle(kind.label) }
                    TextAction("Tout afficher") { onKind(kind) }
                }
            }
            items(list.take(5)) { ResultRow(api, it) }
        }
        if (sections.isEmpty()) item { Note("Impossible de trouver « $query »") }
    }
}

@Composable
private fun TopResult(card: MediaCard) {
    val nav = LocalNav.current
    Column(Modifier.padding(horizontal = Gutter)) {
        Text("Meilleur résultat", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 12.dp))
        WithCardMenu(card, Modifier.widthIn(max = 620.dp)) { more ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).clickable { noteOpened(card); nav.openCard(card) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CardImage(card.images.best(300)?.url, Modifier.size(96.dp).clip(if (card.kind == MediaKind.ARTIST) CircleShape else RoundedCornerShape(12.dp)))
                Column(Modifier.weight(1f).padding(horizontal = 18.dp)) {
                    Text(card.title, color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(kindLabel(card.kind), card.subtitle).joinToString(" · "), color = TextSecondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                RoundButton(Glyphs.play, "Lire", true) { noteOpened(card); nav.scope.act { nav.api.player.play(card.uri) } }
                more()
            }
        }
    }
}

/** Every result of one kind, page after page. */
@Composable
private fun KindResults(api: MyspotiApi, kind: SearchKind, query: String) {
    val nav = LocalNav.current
    val state = remember(kind, query) { LazyListState() }
    val pages = rememberPages<Any>(state, kind, query) { offset ->
        searchPage(api.search, kind, query, offset).also { page -> nav.scope.launch { page.items.filterIsInstance<Track>().takeIf { it.isNotEmpty() }?.let { nav.likes.fetch(it) } } }
    }
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(pages.items) { ResultRow(api, it) }
        pageEnd(pages, "Impossible de trouver « $query »")
    }
}

@Composable
private fun ResultRow(api: MyspotiApi, result: Any) {
    val nav = LocalNav.current
    val current = currentTrackUri(api)
    when (result) {
        is Track -> TrackRowFull(result, result.uri == current, onPlay = { noteOpened(result.card()); nav.scope.act { api.player.play(result.uri) } })
        is Episode -> EpisodeRow(result, onOpen = { noteOpened(result.card()) })
        else -> {
            val card = when (result) { is Artist -> result.card(); is Album -> result.card(); is Playlist -> result.card(); else -> result as MediaCard }
            CardRow(card, onClick = { noteOpened(card); nav.openCard(card) })
        }
    }
}

private fun linkKind(uri: String): String = when (uri.split(':')[1]) {
    "track" -> "Titre"; "album" -> "Album"; "artist" -> "Artiste"; "show" -> "Podcast"; "episode" -> "Épisode"; "audiobook" -> "Livre audio"; "user" -> "Profil"; else -> "Playlist"
}
