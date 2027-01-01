package com.melodix.desktop

import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import app.myspoti.api.MediaKind
import app.myspoti.api.LibraryFilter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Episode
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Page
import app.myspoti.api.Track
import app.myspoti.api.Uri
import app.myspoti.api.best
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

private val dayFormat = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRANCE)

/** "12 mars 2026"; a year alone stays one; nothing for what is not a date. */
internal fun frDate(iso: String?): String = when {
    iso == null -> ""
    iso.length == 4 -> iso
    else -> runCatching { LocalDate.parse(iso.take(10)).format(dayFormat) }.getOrDefault("")
}

internal fun frLength(ms: Long): String {
    val minutes = ((ms + 30_000) / 60_000).coerceAtLeast(1)
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h %02d min".format(minutes % 60)
}

private fun Episode.started() = playedPositionMs > 0 && !played

internal fun episodeMeta(ep: Episode): String = listOf(
    if (ep.played) "Terminé" else "", frDate(ep.releaseDate), frLength(ep.durationMs),
    if (ep.started()) "encore ${frLength(ep.durationMs - ep.playedPositionMs)}" else "",
).filter { it.isNotEmpty() }.joinToString(" · ")

/** A page of a newest-first list read from its end, so the oldest come first without loading everything. */
internal suspend fun <T> oldestFirst(offset: Int, limit: Int, fetch: suspend (offset: Int, limit: Int) -> Page<T>): Page<T> {
    val total = fetch(0, 1).total
    val end = (total - offset).coerceAtLeast(0)
    val start = (end - limit).coerceAtLeast(0)
    if (end == 0) return Page(emptyList(), offset, total, null)
    return Page(fetch(start, end - start).items.asReversed(), offset, total, (total - start).takeIf { start > 0 })
}

/** Plays [ep] from where it was left, inside its show ([context]) when there is one. */
private fun Nav.playEpisode(ep: Episode, context: Uri?) = scope.act {
    api.player.play(context ?: ep.uri, trackUri = ep.uri.takeIf { context != null }, positionMs = ep.playedPositionMs.takeIf { ep.started() })
}

/** An episode (or a chapter): what it is about, where it was left, and its own play and save buttons. */
@Composable
internal fun EpisodeRow(ep: Episode, context: Uri? = null, showName: Boolean = context == null, onOpen: () -> Unit = {}) {
    val nav = LocalNav.current
    val state by nav.api.player.state.collectAsState()
    val current = state?.item?.uri == ep.uri
    WithCardMenu(ep.card()) { more ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(); nav.open(episodePage(ep.uri)) }.padding(horizontal = Gutter, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CardImage(ep.card().images.best(200)?.url, Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(ep.name, color = if (current) Accent else TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val about = if (showName) ep.show?.name else ep.description?.replace(Regex("\\s+"), " ")
                if (!about.isNullOrBlank()) Text(about, color = TextSecondary, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                Text(episodeMeta(ep), color = if (ep.started()) Accent else TextSecondary, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                if (ep.started() && ep.durationMs > 0) Box(Modifier.padding(top = 5.dp).widthIn(max = 320.dp).fillMaxWidth().height(3.dp).background(Panel2, CircleShape)) {
                    Box(Modifier.fillMaxWidth((ep.playedPositionMs.toFloat() / ep.durationMs).coerceIn(0f, 1f)).height(3.dp).background(Accent, CircleShape))
                }
            }
            SaveEpisode(ep.uri)
            val playing = current && state?.isPaused == false
            IconButton(onClick = { if (playing) nav.scope.act { nav.api.player.pause() } else if (current) nav.scope.act { nav.api.player.resume() } else nav.playEpisode(ep, context) }) {
                Image(if (playing) Glyphs.pause else Glyphs.play, if (playing) "Pause" else "Lire", Modifier.size(28.dp), colorFilter = ColorFilter.tint(TextPrimary))
            }
            more()
        }
    }
}

@Composable
private fun SaveEpisode(uri: Uri) {
    val likes = LocalNav.current.likes
    val saved = uri in likes.uris
    if (uri.startsWith("spotify:episode:")) IconButton(onClick = { likes.toggle(uri, !saved) }) {
        Image(if (saved) BrowseGlyphs.added else BrowseGlyphs.add, if (saved) "Retirer de Vos épisodes" else "Ajouter à Vos épisodes", Modifier.size(22.dp), colorFilter = ColorFilter.tint(if (saved) Accent else TextSecondary))
    }
}

/** Which of [episodes] are in Vos épisodes: read once the rows are there, they do not wait for it. */
private fun Nav.readSaved(episodes: List<Episode>) = scope.launch { likes.fetch(episodes.map { it.asTrack() }) }

private fun Episode.asTrack() = Track(uri, name, durationMs, emptyList(), null)

/** [text] with its links: a Spotify one opens here, any other in the browser. */
@Composable
private fun linkedText(text: String): AnnotatedString {
    val nav = LocalNav.current
    val styles = TextLinkStyles(SpanStyle(color = Accent))
    return buildAnnotatedString {
        var last = 0
        for (hit in Regex("https?://\\S+").findAll(text)) {
            val link = hit.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']')
            append(text.substring(last, hit.range.first))
            val uri = spotifyUri(link)
            val target = if (uri == null) LinkAnnotation.Url(link, styles) else LinkAnnotation.Clickable("spotify", styles) { nav.open(routeFor(uri, "")) }
            withLink(target) { append(link) }
            last = hit.range.first + link.length
        }
        append(text.substring(last))
    }
}

/** The uri behind an open.spotify.com link of something Melodix has a page for. */
internal fun spotifyUri(link: String): Uri? =
    Regex("""open\.spotify\.com/(?:intl-[a-z-]+/)?(album|artist|playlist|show|episode|audiobook|user)/([^/?#]+)""").find(link)?.let { "spotify:${it.groupValues[1]}:${it.groupValues[2]}" }

/** A long description, cut to a few lines until asked for. */
@Composable
internal fun LongText(text: String, lines: Int = 4) {
    var open by remember(text) { mutableStateOf(false) }
    var cut by remember(text) { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp).widthIn(max = 900.dp)) {
        Text(linkedText(text), color = TextSecondary, fontSize = 14.sp, lineHeight = 21.sp, maxLines = if (open) Int.MAX_VALUE else lines, overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) cut = true })
        if (cut) Box(Modifier.offset(x = (-10).dp)) { TextAction(if (open) "Afficher moins" else "Afficher plus") { open = !open } }
    }
}

@Composable
internal fun ShowScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit) {
    val nav = LocalNav.current
    val load = rememberLoad(uri) { api.podcasts.show(uri) }
    var oldest by remember(uri) { mutableStateOf(false) }
    var hidePlayed by remember(uri) { mutableStateOf(false) }
    val state = rememberLazyListState()
    val pages = rememberPages<Episode>(state, uri, oldest) { offset ->
        val page = if (oldest) oldestFirst(offset, 50) { o, l -> api.podcasts.episodes(uri, o, l) } else api.podcasts.episodes(uri, offset, 50)
        page.also { nav.readSaved(it.items) }
    }
    val show = load.value ?: return LoadingPage(load, onBack)
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            val rating = show.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(Locale.FRANCE, it) }
            CoverHead(show.images.best(600)?.url, show.name, show.publisher, (listOfNotNull(rating) + show.topics).joinToString(" · "), onBack, onPlay = { nav.scope.act { api.player.play(uri) } }) {
                Box(Modifier.padding(top = 14.dp)) { SavePill(uri, "S’abonner", "Abonné") }
            }
            show.description?.takeIf { it.isNotBlank() }?.let { LongText(it) }
            Row(Modifier.padding(horizontal = Gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Plus récents", !oldest) { oldest = false }
                Chip("Plus anciens", oldest) { oldest = true }
                Chip("Masquer les écoutés", hidePlayed) { hidePlayed = !hidePlayed }
            }
        }
        items(if (hidePlayed) pages.items.filter { !it.played } else pages.items) { EpisodeRow(it, uri) }
        pageEnd(pages, "Rien à écouter pour le moment.")
        if (hidePlayed && pages.done && pages.items.isNotEmpty() && pages.items.all { it.played }) item { Note("Tous les épisodes sont écoutés.") }
    }
}

@Composable
internal fun AudiobookScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit) {
    val nav = LocalNav.current
    val load = rememberLoad(uri) { api.podcasts.audiobook(uri) }
    val state = rememberLazyListState()
    val pages = rememberPages<Episode>(state, uri) { api.podcasts.chapters(uri, it, 50) }
    val current = currentTrackUri(api)
    val book = load.value ?: return LoadingPage(load, onBack)
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            val narrators = book.narrators.takeIf { it.isNotEmpty() }?.let { "Lu par " + it.joinToString(", ") }
            CoverHead(
                book.images.best(600)?.url, book.name, book.authors.takeIf { it.isNotEmpty() }?.let { "De " + it.joinToString(", ") },
                listOfNotNull(narrators, "${book.chapterCount} chapitres".takeIf { book.chapterCount > 0 }).joinToString(" · "), onBack, onPlay = { nav.scope.act { api.player.play(uri) } },
            ) { Box(Modifier.padding(top = 14.dp)) { SavePill(uri, "Ajouter à la bibliothèque", "Dans la bibliothèque") } }
            book.description?.takeIf { it.isNotBlank() }?.let { LongText(it) }
            SectionTitle("Chapitres")
        }
        itemsIndexed(pages.items) { index, chapter ->
            MediaRow(null, chapter.name, episodeMeta(chapter.copy(releaseDate = null)), { nav.playEpisode(chapter, null) }, playing = chapter.uri == current, number = index + 1)
        }
        pageEnd(pages, "Rien à écouter pour le moment.")
    }
}

internal fun episodePage(uri: Uri) = DesktopRoute.Page(uri) { onBack -> EpisodeScreen(uri, onBack) }

@Composable
private fun EpisodeScreen(uri: Uri, onBack: () -> Unit) {
    val nav = LocalNav.current
    val load = rememberLoad(uri) { nav.api.podcasts.episode(uri).also { nav.readSaved(listOf(it)) } }
    val ep = load.value ?: return LoadingPage(load, onBack)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding) {
        item {
            CoverHead(ep.card().images.best(600)?.url, ep.name, ep.show?.name, episodeMeta(ep), onBack, onPlay = { nav.playEpisode(ep, null) }) {
                SaveEpisode(ep.uri)
                ep.show?.takeIf { it.uri.isNotBlank() }?.let { show ->
                    val book = ep.uri.startsWith("spotify:chapter:")
                    TextAction(if (book) "Voir le livre audio" else "Voir le podcast") { nav.open(if (book) DesktopRoute.AudiobookDetail(show.uri) else DesktopRoute.ShowDetail(show.uri)) }
                }
                shareLink(ep.uri)?.let { link -> TextAction("Copier le lien") { nav.scope.act("Lien copié") { copyText(link) } } }
            }
            if (!ep.description.isNullOrBlank()) { SectionTitle("À propos de cet épisode"); LongText(ep.description.orEmpty(), lines = 12) }
        }
    }
}

internal val savedEpisodesPage = DesktopRoute.Page("your-episodes") { onBack -> SavedEpisodesScreen(onBack) }

@Composable
private fun SavedEpisodesScreen(onBack: () -> Unit) {
    val nav = LocalNav.current
    val state = rememberLazyListState()
    val pages = rememberPages<Episode>(state) { offset -> nav.api.podcasts.savedEpisodes(offset, 20).also { page -> nav.likes.assume(page.items.map { it.asTrack() }) } }
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { BackHead("Vos épisodes", null, onBack) }
        items(pages.items) { EpisodeRow(it) }
        pageEnd(pages, "Les épisodes que vous enregistrez apparaissent ici.")
    }
}

/** The phone's "New episodes": the newest of each followed show, newest first. */
internal val newEpisodesPage = DesktopRoute.Page("new-episodes") { onBack -> NewEpisodesScreen(onBack) }

internal fun newest(episodes: List<Episode>): List<Episode> =
    episodes.filter { !it.played && !it.releaseDate.isNullOrBlank() }.sortedByDescending { it.releaseDate }.take(40)

@Composable
private fun NewEpisodesScreen(onBack: () -> Unit) {
    val nav = LocalNav.current
    val load = rememberLoad(nav.api) {
        val shows = nav.api.library.items(filter = LibraryFilter.PODCASTS, limit = 50).items.filter { it.kind == MediaKind.SHOW }
        // A few at a time; a show that fails is left out rather than the page.
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        coroutineScope {
            shows.map { show -> async { gate.withPermit { runCatching { nav.api.podcasts.episodes(show.uri, 0, 3).items }.getOrDefault(emptyList()) } } }.awaitAll()
        }.let { newest(it.flatten()) }
    }
    val episodes = load.value ?: return LoadingPage(load, onBack)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { BackHead("Nouveaux épisodes", null, onBack) }
        items(episodes) { EpisodeRow(it, showName = true) }
        if (episodes.isEmpty()) item { Text("Les nouveaux épisodes des podcasts que vous suivez apparaissent ici.", color = TextSecondary, fontSize = 15.sp, modifier = Modifier.padding(horizontal = Gutter, vertical = 16.dp)) }
    }
}
