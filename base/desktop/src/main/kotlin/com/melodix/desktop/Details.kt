// Melodix desktop detail screens (Windows/Linux/macOS). GPL-3.0. Based on Myspoti.
// These screens sit over the same shared :api surface the Android app uses: catalog
// (album/artist/track), playlists, podcasts, users and extras (lyrics/canvas/credits/radio).
package com.melodix.desktop

import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.CoroutineScope
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Album
import app.myspoti.api.Artist
import app.myspoti.api.ArtistPage
import app.myspoti.api.Audiobook
import app.myspoti.api.Episode
import app.myspoti.api.Lyrics
import app.myspoti.api.Playlist
import app.myspoti.api.Show
import app.myspoti.api.TimeRange
import app.myspoti.api.TopContent
import app.myspoti.api.Track
import app.myspoti.api.TrackExtras
import app.myspoti.api.Uri
import app.myspoti.api.UserProfile
import app.myspoti.api.best
import app.myspoti.api.MyspotiApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

/** Where the desktop window is: a tab, or a detail page opened on top of it. */
sealed interface DesktopRoute {
    data object Home : DesktopRoute
    data object Search : DesktopRoute
    data object Library : DesktopRoute
    data object Liked : DesktopRoute
    data object Recents : DesktopRoute
    data object Profile : DesktopRoute
    data object Settings : DesktopRoute
    data object Effects : DesktopRoute
    /** Any other page, opened from anywhere with `nav.open(DesktopRoute.Page("key") { onBack -> … })`; the same [key] is the same page. */
    class Page(val key: String, val content: @Composable (onBack: () -> Unit) -> Unit) : DesktopRoute {
        override fun equals(other: Any?) = other is Page && other.key == key
        override fun hashCode() = key.hashCode()
    }
    data class Folder(val uri: Uri, val name: String) : DesktopRoute
    data class TrackList(val uri: Uri, val title: String, val subtitle: String? = null) : DesktopRoute
    data class AlbumDetail(val uri: Uri) : DesktopRoute
    data class ArtistDetail(val uri: Uri) : DesktopRoute
    data class ShowDetail(val uri: Uri) : DesktopRoute
    data class AudiobookDetail(val uri: Uri) : DesktopRoute
    data class UserDetail(val uri: Uri) : DesktopRoute
    data class LyricsDetail(val trackUri: Uri, val title: String, val artist: String) : DesktopRoute
}

/** A playable context opened from a card/row: the right detail screen for its kind. */
fun routeFor(uri: Uri, title: String): DesktopRoute = when {
    uri.startsWith("spotify:album:") -> DesktopRoute.AlbumDetail(uri)
    uri.startsWith("spotify:artist:") -> DesktopRoute.ArtistDetail(uri)
    uri.startsWith("spotify:show:") -> DesktopRoute.ShowDetail(uri)
    uri.startsWith("spotify:audiobook:") -> DesktopRoute.AudiobookDetail(uri)
    uri.startsWith("spotify:user:") -> DesktopRoute.UserDetail(uri)
    else -> DesktopRoute.TrackList(uri, title)
}

@Composable
internal fun BackHead(title: String, subtitle: String?, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp)) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Retour", color = TextSecondary) }
            Spacer(Modifier.weight(1f))
            actions()
        }
        PageTitle(title)
        if (!subtitle.isNullOrBlank()) Text(subtitle, color = TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(horizontal = Gutter))
    }
}

/** The phone's album/playlist header: large centred cover, title, then round Play and Shuffle. */
@Composable
internal fun CoverHead(
    imageUrl: String?,
    title: String,
    subtitle: String?,
    meta: String?,
    onBack: () -> Unit,
    onPlay: (() -> Unit)? = null,
    onShuffle: (() -> Unit)? = null,
    round: Boolean = false,
    cover: (@Composable (Modifier) -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    var wash by remember(imageUrl) { mutableStateOf(Color.Transparent) }
    LaunchedEffect(imageUrl) { wash = imageUrl?.let { loadCover(it) }?.let { accentFrom(it) }?.copy(alpha = 0.40f) ?: Color.Transparent }
    Column(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(wash, Color.Transparent))).padding(top = 12.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            TextButton(onClick = onBack) { Text("← Retour", color = TextSecondary) }
        }
        val sleeve = Modifier.size(240.dp).clip(if (round) CircleShape else RoundedCornerShape(14.dp))
        if (cover != null) cover(sleeve) else CardImage(imageUrl, sleeve)
        Spacer(Modifier.height(20.dp))
        Text(title, color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.padding(horizontal = Gutter))
        if (!subtitle.isNullOrBlank()) Text(subtitle, color = Accent, fontSize = 17.sp, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.padding(horizontal = Gutter, vertical = 4.dp))
        if (!meta.isNullOrBlank()) Text(meta, color = TextSecondary, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 4, modifier = Modifier.padding(horizontal = 48.dp))
        if (onPlay != null || onShuffle != null) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                onPlay?.let { RoundButton(Glyphs.play, "Lecture", true, it) }
                onShuffle?.let { RoundButton(Glyphs.shuffle, "Lecture aléatoire", false, it) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

internal suspend fun playShuffled(api: MyspotiApi, uri: Uri) {
    runCatching { api.player.setShuffle(true); api.player.play(uri) }
}

/** Which of the rows shown are liked, and the heart's toggle. */
internal class Likes(private val api: MyspotiApi, private val scope: CoroutineScope) {
    var uris by mutableStateOf<Set<Uri>>(emptySet())
        private set

    suspend fun fetch(tracks: List<Track>) {
        val got = runCatching { if (tracks.all { it.uri.isYtm() }) ytm.liked(tracks) else api.library.contains(tracks.map { it.uri }) }.getOrNull() ?: return
        uris = uris + tracks.filterIndexed { i, _ -> got.getOrNull(i) == true }.map { it.uri }
    }

    fun assume(tracks: List<Track>) { uris = uris + tracks.map { it.uri } }

    fun toggle(uri: Uri, on: Boolean) {
        uris = if (on) uris + uri else uris - uri
        scope.launch {
            runCatching { if (uri.isYtm()) ytm.like(uri, on) else if (on) api.library.add(listOf(uri)) else api.library.remove(listOf(uri)) }.onFailure {
                uris = if (on) uris - uri else uris + uri
                notice = "Impossible de modifier vos titres likés."
            }
        }
    }
}

@Composable
internal fun DesktopImage(url: String?, modifier: Modifier = Modifier) = CardImage(url, modifier)

/** A song's row: the heart and its length; the rest is in its menu. */
@Composable
internal fun TrackRowFull(track: Track, playing: Boolean, onPlay: () -> Unit, number: Int? = null, onRemove: (() -> Unit)? = null) {
    val likes = LocalNav.current.likes
    val liked = track.uri in likes.uris
    MediaRow(track.album?.images?.best(200)?.url, track.name, track.artists.joinToString(", ") { it.name }, onPlay, playing = playing, number = number, track = track, onRemove = onRemove) {
        IconButton(onClick = { likes.toggle(track.uri, !liked) }) {
            Image(if (liked) Glyphs.liked else Glyphs.like, if (liked) "Retirer des titres likés" else "Liker", Modifier.size(18.dp), colorFilter = ColorFilter.tint(if (liked) Accent else TextSecondary))
        }
        Text(formatMs(track.durationMs), color = TextSecondary, fontSize = 12.sp)
    }
}

@Composable
internal fun AlbumScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var album by remember(uri) { mutableStateOf<Album?>(null) }
    var tracks by remember(uri) { mutableStateOf<List<Track>?>(null) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    val likes = LocalNav.current.likes
    var saved by remember(uri) { mutableStateOf(false) }
    val current = currentTrackUri(api)
    LaunchedEffect(uri) {
        runCatching {
            album = api.catalog.album(uri)
            saved = runCatching { api.library.contains(listOf(uri)).firstOrNull() == true }.getOrDefault(false)
            loadPages({ api.catalog.albumTracks(uri, offset = it, limit = 200) }) { tracks = tracks.orEmpty() + it; likes.fetch(it) }
        }.onFailure { error = it.message ?: "Impossible de charger cet album" }
    }
    val a = album
    val list = tracks
    when {
        a == null || list == null -> MessageBox(error ?: "Chargement…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(
                    a.images.best(600)?.url, a.name, a.artists.joinToString(", ") { it.name },
                    listOfNotNull(frKind(a.type.uppercase()), a.releaseDate, a.label).joinToString(" · "), onBack,
                    onPlay = { scope.act { api.player.play(uri) } },
                    onShuffle = { scope.launch { playShuffled(api, uri) } },
                ) {
                    TextButton(onClick = {
                        scope.launch {
                            saved = !saved
                            runCatching { if (saved) api.library.add(listOf(uri)) else api.library.remove(listOf(uri)) }
                        }
                    }) { Text(if (saved) "Enregistré ✓" else "Enregistrer l’album", color = if (saved) Accent else TextSecondary) }
                }
            }
            itemsIndexed(list) { index, track ->
                TrackRowFull(track, track.uri == current,
                    onPlay = { scope.act { api.player.play(uri, index = index) } },
                    number = index + 1,
                )
            }
            error?.let { item { Text("Impossible de charger la suite : $it", color = TextSecondary, modifier = Modifier.padding(Gutter)) } }
        }
    }
}

@Composable
internal fun PlaylistScreen(
    api: MyspotiApi, uri: Uri, title: String, onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var playlist by remember(uri) { mutableStateOf<Playlist?>(null) }
    var tracks by remember(uri) { mutableStateOf<List<Track>?>(null) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var complete by remember(uri) { mutableStateOf(false) }
    val likes = LocalNav.current.likes
    var saved by remember(uri) { mutableStateOf(false) }
    var newName by remember(uri) { mutableStateOf("") }
    var showRename by remember(uri) { mutableStateOf(false) }
    val current = currentTrackUri(api)

    LaunchedEffect(uri) {
        runCatching {
            playlist = api.playlists.playlist(uri)
            saved = runCatching { api.library.contains(listOf(uri)).firstOrNull() == true }.getOrDefault(false)
            loadPages({ api.playlists.tracks(uri, offset = it, limit = 200) }) { tracks = tracks.orEmpty() + it; likes.fetch(it) }
            complete = true
        }.onFailure { error = it.message ?: "Impossible de charger cette playlist" }
    }

    val p = playlist
    val list = tracks
    when {
        p == null || list == null -> MessageBox(error ?: "Chargement…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(
                    p.images.best(600)?.url, p.name.ifBlank { title }, p.owner,
                    listOfNotNull("${p.trackCount} titres", p.description?.takeIf { it.isNotBlank() }).joinToString("\n"), onBack,
                    onPlay = { scope.act { api.player.play(uri) } },
                    onShuffle = { scope.launch { playShuffled(api, uri) } },
                ) {
                    TextButton(onClick = {
                        scope.launch {
                            saved = !saved
                            runCatching { if (saved) api.library.add(listOf(uri)) else api.library.remove(listOf(uri)) }
                        }
                    }) { Text(if (saved) "Dans la bibliothèque ✓" else "Ajouter à la bibliothèque", color = if (saved) Accent else TextSecondary) }
                    if (p.editable) TextButton(onClick = { showRename = !showRename }) { Text("Renommer", color = TextSecondary) }
                }
                if (showRename) {
                    Row(Modifier.padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
                        TextInput(newName, "Nouveau nom", Modifier.weight(1f)) { newName = it }
                        TextButton(onClick = {
                            scope.launch {
                                if (newName.isNotBlank()) runCatching { api.playlists.rename(uri, newName.trim()); playlist = api.playlists.playlist(uri) }.onFailure { notice = "Impossible de renommer la playlist." }
                                showRename = false
                            }
                        }) { Text("Enregistrer", color = Accent) }
                    }
                }
            }
            itemsIndexed(list) { index, track ->
                TrackRowFull(track, track.uri == current,
                    onPlay = { scope.act { api.player.play(uri, index = index) } },
                    // Only once everything is in: removing shifts the offsets still to be paged.
                    onRemove = track.uid?.takeIf { p.editable && complete }?.let { uid ->
                        {
                            scope.launch {
                                runCatching { api.playlists.removeTracks(uri, listOf(uid)); tracks = tracks.orEmpty().filter { it.uid != uid } }
                            }
                        }
                    },
                )
            }
            error?.let { item { Text("Impossible de charger la suite : $it", color = TextSecondary, modifier = Modifier.padding(Gutter)) } }
        }
    }
}

@Composable
internal fun ArtistScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit, onOpen: (DesktopRoute) -> Unit) {
    val scope = rememberCoroutineScope()
    var page by remember(uri) { mutableStateOf<ArtistPage?>(null) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var following by remember(uri) { mutableStateOf(false) }
    val likes = LocalNav.current.likes
    val current = currentTrackUri(api)
    LaunchedEffect(uri) {
        runCatching {
            page = api.catalog.artistPage(uri)
            following = runCatching { api.users.isFollowing(listOf(uri)).firstOrNull() == true }.getOrDefault(false)
            likes.fetch(page!!.topTracks.map { it.track })
        }.onFailure { error = it.message ?: "Impossible de charger cet artiste" }
    }
    val pg = page
    when {
        pg == null -> MessageBox(error ?: "Chargement…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(
                    pg.headerImages.best(800)?.url ?: pg.artist.images.best(600)?.url, pg.artist.name, null, pg.biography, onBack,
                    onPlay = { scope.act { api.player.play(uri) } },
                    onShuffle = { scope.launch { playShuffled(api, uri) } },
                    round = true,
                ) {
                    TextButton(onClick = {
                        scope.launch {
                            following = !following
                            runCatching { if (following) api.users.follow(listOf(uri)) else api.users.unfollow(listOf(uri)) }
                        }
                    }) { Text(if (following) "Abonné ✓" else "Suivre", color = if (following) Accent else TextSecondary) }
                }
                SectionTitle("Populaires")
            }
            items(pg.topTracks) { tt ->
                TrackRowFull(tt.track, tt.track.uri == current,
                    onPlay = { scope.act { api.player.play(tt.track.uri) } },
                )
            }
            if (pg.popularReleases.isNotEmpty()) {
                item { SectionTitle("Sorties") }
                items(pg.popularReleases) { album ->
                    MediaRow(album.images.best(200)?.url, album.name, listOfNotNull(frKind(album.type.uppercase()), album.releaseDate).joinToString(" · "), { onOpen(DesktopRoute.AlbumDetail(album.uri)) })
                }
            }
            if (pg.related.isNotEmpty()) {
                item { SectionTitle("Les fans aiment aussi") }
                items(pg.related) { artist -> ArtistRow(artist) { onOpen(DesktopRoute.ArtistDetail(artist.uri)) } }
            }
        }
    }
}

@Composable
internal fun ShowScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var show by remember(uri) { mutableStateOf<Show?>(null) }
    var episodes by remember(uri) { mutableStateOf<List<Episode>?>(null) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var saved by remember(uri) { mutableStateOf(false) }
    val current = currentTrackUri(api)
    LaunchedEffect(uri) {
        runCatching {
            show = api.podcasts.show(uri)
            saved = runCatching { api.library.contains(listOf(uri)).firstOrNull() == true }.getOrDefault(false)
            loadPages({ api.podcasts.episodes(uri, offset = it, limit = 100) }) { episodes = episodes.orEmpty() + it }
        }.onFailure { error = it.message ?: "Impossible de charger ce podcast" }
    }
    val s = show
    val list = episodes
    when {
        s == null || list == null -> MessageBox(error ?: "Chargement…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(s.images.best(600)?.url, s.name, s.publisher, s.description, onBack, onPlay = { scope.act { api.player.play(uri) } }) {
                    TextButton(onClick = {
                        scope.launch {
                            saved = !saved
                            runCatching { if (saved) api.library.add(listOf(uri)) else api.library.remove(listOf(uri)) }
                        }
                    }) { Text(if (saved) "Enregistré ✓" else "Suivre le podcast", color = if (saved) Accent else TextSecondary) }
                }
            }
            items(list) { ep ->
                val info = "${ep.releaseDate ?: ""} · ${formatMs(ep.durationMs)}${if (ep.played) " · Écouté" else ""}"
                MediaRow(ep.images.best(200)?.url, ep.name, info, { scope.act { api.player.play(ep.uri) } }, playing = ep.uri == current) {
                    TextButton(onClick = { scope.act { api.podcasts.setEpisodeSaved(ep.uri, true) } }) { Text("Enregistrer", color = TextSecondary, fontSize = 12.sp) }
                }
            }
            error?.let { item { Text("Impossible de charger la suite : $it", color = TextSecondary, modifier = Modifier.padding(Gutter)) } }
        }
    }
}

@Composable
internal fun AudiobookScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var book by remember(uri) { mutableStateOf<Audiobook?>(null) }
    var chapters by remember(uri) { mutableStateOf<List<Episode>?>(null) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    val current = currentTrackUri(api)
    LaunchedEffect(uri) {
        runCatching {
            book = api.podcasts.audiobook(uri)
            loadPages({ api.podcasts.chapters(uri, offset = it, limit = 200) }) { chapters = chapters.orEmpty() + it }
        }.onFailure { error = it.message ?: "Impossible de charger ce livre audio" }
    }
    val b = book
    val list = chapters
    when {
        b == null || list == null -> MessageBox(error ?: "Chargement…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(b.images.best(600)?.url, b.name, b.narrators.joinToString(", "), "${b.chapterCount} chapitres", onBack, onPlay = { scope.act { api.player.play(uri) } })
            }
            itemsIndexed(list) { index, ch ->
                MediaRow(null, ch.name, formatMs(ch.durationMs), { scope.act { api.player.play(ch.uri) } }, playing = ch.uri == current, number = index + 1)
            }
            error?.let { item { Text("Impossible de charger la suite : $it", color = TextSecondary, modifier = Modifier.padding(Gutter)) } }
        }
    }
}

@Composable
internal fun UserScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit, onOpen: (DesktopRoute) -> Unit) {
    var profile by remember(uri) { mutableStateOf<UserProfile?>(null) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    LaunchedEffect(uri) {
        runCatching { profile = api.users.profile(uri) }.onFailure { error = it.message ?: "Impossible de charger ce profil" }
    }
    val p = profile
    when {
        p == null -> MessageBox(error ?: "Chargement…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(p.images.best(300)?.url, p.name, null, "${p.followers ?: 0} abonnés", onBack, round = true)
                if (p.publicPlaylists.isNotEmpty()) SectionTitle("Playlists publiques")
            }
            items(p.publicPlaylists) { pl -> PlaylistRow(pl) { onOpen(routeFor(pl.uri, pl.name)) } }
        }
    }
}


@Suppress("unused")
private val extrasTypeHint: TrackExtras? = null
