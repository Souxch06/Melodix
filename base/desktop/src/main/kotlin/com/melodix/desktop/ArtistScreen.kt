package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Album
import app.myspoti.api.ArtistPage
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Page
import app.myspoti.api.Releases
import app.myspoti.api.TimeRange
import app.myspoti.api.Track
import app.myspoti.api.Uri
import app.myspoti.api.best
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private fun releaseKind(type: String) = when (type.uppercase()) {
    "SINGLE" -> "Single"; "EP" -> "EP"; "COMPILATION" -> "Compilation"; else -> "Album"
}

private fun Album.isShort() = type.uppercase().let { it == "SINGLE" || it == "EP" }

/** A release as the artist's page shows it: "2024 · Single", the artist going without saying. */
private fun Album.release() = card().copy(subtitle = listOfNotNull(releaseDate?.take(4), releaseKind(type)).joinToString(" · "))

private fun grouped(n: Long) = "%,d".format(Locale.FRANCE, n)

private class ArtistData(val page: ArtistPage, val releases: List<Album>)

@Composable
internal fun ArtistScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit, onOpen: (DesktopRoute) -> Unit) {
    val nav = LocalNav.current
    val load = rememberLoad(uri) {
        coroutineScope {
            val all = async { orNull { api.catalog.discography(uri, 0, 50).items }.orEmpty() }
            val page = api.catalog.artistPage(uri)
            nav.scope.launch { nav.likes.fetch(page.topTracks.map { it.track }) }
            ArtistData(page, Releases.newestFirst(page.popularReleases, all.await()))
        }
    }
    val rank = rememberLoad(uri) { topRank(api, uri) }.value
    var allTracks by remember(uri) { mutableStateOf(false) }
    val current = currentTrackUri(api)
    val data = load.value ?: return LoadingPage(load, onBack)
    val page = data.page
    val name = page.artist.name
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { ArtistHeader(page, rank, onBack) }
        item {
            Row(Modifier.padding(horizontal = Gutter, vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(Glyphs.play, "Lecture", true) { nav.scope.act { api.player.play(uri) } }
                RoundButton(Glyphs.shuffle, "Lecture aléatoire", false) { nav.scope.act { api.player.setShuffle(true); api.player.play(uri) } }
                SavePill(uri, "S’abonner", "Abonné")
                Chip("Radio", false) {
                    nav.scope.act {
                        val radio = api.extras.radio(uri)
                        if (radio == null) notice = "Pas de radio pour cet artiste." else onOpen(routeFor(radio, "Radio · $name"))
                    }
                }
                ArtistMore(uri, name)
            }
        }
        data.releases.firstOrNull()?.let { latest ->
            item { SectionTitle("Dernière sortie") }
            item { CardRow(latest.release(), listOf(releaseKind(latest.type), frDate(latest.releaseDate)).filter { it.isNotEmpty() }.joinToString(" · ")) }
        }
        if (page.topTracks.isNotEmpty()) item { SectionTitle("Populaires") }
        items(page.topTracks.take(if (allTracks) 10 else 5)) { top ->
            val track = top.track
            val liked = track.uri in nav.likes.uris
            MediaRow(
                track.album?.images?.best(200)?.url, track.name, top.playcount?.let { "${grouped(it)} écoutes" } ?: track.artists.joinToString(", ") { it.name },
                { nav.scope.act { api.player.play(uri, trackUri = track.uri) } }, playing = track.uri == current, track = track,
            ) {
                IconButton(onClick = { nav.likes.toggle(track.uri, !liked) }) {
                    Image(if (liked) Glyphs.liked else Glyphs.like, if (liked) "Retirer des titres likés" else "Liker", Modifier.size(18.dp), colorFilter = ColorFilter.tint(if (liked) Accent else TextSecondary))
                }
                Text(formatMs(track.durationMs), color = TextSecondary, fontSize = 12.sp)
            }
        }
        if (page.topTracks.size > 5) item { Box(Modifier.padding(horizontal = 10.dp)) { TextAction(if (allTracks) "Afficher moins" else "Afficher plus") { allTracks = !allTracks } } }
        item { Spacer(Modifier.height(20.dp)) }
        val (short, long) = data.releases.partition { it.isShort() }
        for ((title, list) in listOf("Albums" to long, "Singles et EP" to short)) if (list.isNotEmpty()) item {
            ShelfRow(title, list.take(10).map { it.release() }, onAll = { onOpen(discographyPage(uri, name, title)) })
        }
        if (page.appearsOn.isNotEmpty()) item { ShelfRow("Apparaît sur", page.appearsOn.map { it.card() }) }
        if (page.related.isNotEmpty()) item { ShelfRow("Les fans aiment aussi", page.related.map { it.card() }) }
        page.biography?.takeIf { it.isNotBlank() }?.let { item { SectionTitle("À propos"); LongText(it, lines = 6) } }
    }
}

/** Who the account plays most, asked once for every artist's page. */
internal val topArtists = mutableMapOf<TimeRange, List<Uri>>()

/** "Votre artiste n° 3 des 4 dernières semaines", from the shortest window that ranks the artist. */
private suspend fun topRank(api: MyspotiApi, uri: Uri): String? {
    for ((range, window) in listOf(TimeRange.SHORT_TERM to "des 4 dernières semaines", TimeRange.MEDIUM_TERM to "des 6 derniers mois", TimeRange.LONG_TERM to "de la dernière année")) {
        val place = topArtists.getOrPut(range) { api.users.top(range, 50).artists.map { it.uri } }.indexOf(uri)
        if (place >= 0) return "Votre artiste n° ${place + 1} $window"
    }
    return null
}

/** The wide picture fading into the page, the name over it; without one, the portrait on its own colour. */
@Composable
private fun ArtistHeader(page: ArtistPage, rank: String?, onBack: () -> Unit) {
    val wide = page.headerImages.best(1200)?.url
    val portrait = page.artist.images.best(600)?.url
    var wash by remember(portrait) { mutableStateOf(Panel2) }
    LaunchedEffect(portrait) { if (wide == null) wash = portrait?.let { loadCover(it) }?.let { accentFrom(it) }?.copy(alpha = 0.45f) ?: Panel2 }
    Box(Modifier.fillMaxWidth().height(380.dp).background(if (wide == null) wash else Panel2)) {
        if (wide != null) CardImage(wide, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.35f to Color.Transparent, 1f to Bg)))
        TextButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp, top = 12.dp)) { Text("← Retour", color = TextPrimary) }
        Row(Modifier.align(Alignment.BottomStart).padding(horizontal = Gutter), verticalAlignment = Alignment.Bottom) {
            if (wide == null) CardImage(portrait, Modifier.padding(end = 24.dp).size(190.dp).clip(CircleShape))
            Column {
                if (page.artist.verified) Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(BrowseGlyphs.verified, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Accent))
                    Text("Artiste vérifié", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
                }
                Text(page.artist.name, color = TextPrimary, fontSize = 56.sp, lineHeight = 62.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val listeners = page.artist.monthlyListeners?.let { "${grouped(it)} auditeurs par mois" }
                Text(listOfNotNull(listeners, rank).joinToString(" · "), color = TextPrimary, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun ArtistMore(uri: Uri, name: String) {
    val nav = LocalNav.current
    var menu by remember { mutableStateOf(false) }
    // Null until Spotify has said: the entry must not offer the wrong way round.
    var banned by remember(uri) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(uri) { banned = orNull { nav.api.extras.isArtistBanned(listOf(uri)).single() } }
    Box {
        IconButton(onClick = { menu = true }) { Image(Glyphs.more, "Plus d’options", Modifier.size(24.dp), colorFilter = ColorFilter.tint(TextPrimary)) }
        DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
            MenuItem("Vos titres likés de $name") { menu = false; nav.open(DesktopRoute.Page("liked:$uri") { onBack -> LikedByArtistScreen(uri, name, onBack) }) }
            shareLink(uri)?.let { link -> MenuItem("Copier le lien") { menu = false; nav.scope.act("Lien copié") { copyText(link) } } }
            banned?.let { on ->
                MenuItem(if (on) "Rejouer cet artiste" else "Ne plus jouer cet artiste") {
                    menu = false
                    nav.scope.act(if (on) "$name peut de nouveau être joué" else "$name ne passera plus dans vos mix et radios") { nav.api.extras.setArtistBanned(uri, !on); banned = !on }
                }
            }
        }
    }
}

@Composable
private fun LikedByArtistScreen(uri: Uri, name: String, onBack: () -> Unit) {
    val nav = LocalNav.current
    val state = rememberLazyListState()
    val pages = rememberPages<Track>(state, uri) { offset ->
        val page = nav.api.library.likedTracks(offset, 50)
        Page(page.items.map { it.track }.filter { t -> t.artists.any { it.uri == uri } }.also { nav.likes.assume(it) }, offset, page.total, page.nextOffset)
    }
    val current = currentTrackUri(nav.api)
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { BackHead("Titres likés", name, onBack) }
        items(pages.items) { track -> TrackRowFull(track, track.uri == current, onPlay = { nav.scope.act { nav.api.player.play("spotify:collection:tracks", trackUri = track.uri) } }) }
        pageEnd(pages, "Vous n’avez liké aucun titre de $name.")
    }
}

internal fun discographyPage(uri: Uri, name: String, kind: String) = DesktopRoute.Page("releases:$uri:$kind") { onBack -> DiscographyScreen(uri, name, kind, onBack) }

/** Everything the artist released, newest first, all of it or one kind; or where they appear. */
@Composable
private fun DiscographyScreen(uri: Uri, name: String, first: String, onBack: () -> Unit) {
    val api = LocalNav.current.api
    var kind by remember { mutableStateOf(first) }
    val state = rememberLazyListState()
    val pages = rememberPages<Album>(state, uri) { api.catalog.discography(uri, it, 50) }
    val featured = rememberLoad(uri) { api.catalog.appearsOn(uri) }
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            BackHead("Sorties", name, onBack)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in listOf("Tout", "Albums", "Singles et EP", "Compilations", "Apparaît sur")) Chip(k, k == kind) { kind = k }
            }
        }
        if (kind == "Apparaît sur") {
            val list = featured.value
            if (list == null) { if (featured.failed) item { Failed { featured.attempt++ } } else skeletonRows(8) } else items(list) { CardRow(it.card()) }
            if (list?.isEmpty() == true) item { Note("Rien à afficher ici.") }
            return@LazyColumn
        }
        val shown = pages.items.filter {
            when (kind) { "Albums" -> it.type.equals("ALBUM", ignoreCase = true); "Singles et EP" -> it.isShort(); "Compilations" -> it.type.equals("COMPILATION", ignoreCase = true); else -> true }
        }
        items(shown) { CardRow(it.release(), listOf(releaseKind(it.type), frDate(it.releaseDate)).filter { s -> s.isNotEmpty() }.joinToString(" · ")) }
        pageEnd(pages, "Rien à afficher ici.")
        if (pages.done && pages.items.isNotEmpty() && shown.isEmpty()) item { Note("Rien à afficher ici.") }
    }
}
