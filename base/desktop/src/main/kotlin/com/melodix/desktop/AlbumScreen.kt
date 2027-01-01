package com.melodix.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Album
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Track
import app.myspoti.api.Uri
import app.myspoti.api.best
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlbumScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var album by remember(uri) { mutableStateOf<Album?>(null) }
    var tracks by remember(uri) { mutableStateOf<List<Track>?>(null) }
    var others by remember(uri) { mutableStateOf(emptyList<Album>()) }
    var similar by remember(uri) { mutableStateOf(emptyList<Album>()) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var complete by remember(uri) { mutableStateOf(false) }
    var saved by remember(uri) { mutableStateOf(false) }
    val current = currentTrackUri(api)
    LaunchedEffect(uri) {
        try {
            val a = api.catalog.album(uri)
            album = a
            saved = runCatching { api.library.contains(listOf(uri)).firstOrNull() == true }.getOrDefault(false)
            loadPages({ api.catalog.albumTracks(uri, offset = it, limit = 200) }) { tracks = tracks.orEmpty() + it; nav.likes.fetch(it) }
            complete = true
            tracks?.firstOrNull()?.let { first -> similar = runCatching { api.catalog.similarAlbums(first.uri, 12) }.getOrDefault(emptyList()).filter { it.uri != uri } }
            a.artists.firstOrNull()?.uri?.takeIf { it.isNotBlank() }?.let { artist ->
                others = runCatching { api.catalog.discography(artist, limit = 30).items }.getOrDefault(emptyList()).filter { it.uri != uri }.take(12)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "Impossible de charger cet album."
        }
    }
    val a = album
    val list = tracks
    if (a == null || list == null) { LoadingPage("Album", error, onBack); return }
    val artist = a.artists.firstOrNull()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            CoverHead(
                a.images.best(600)?.url, a.name, a.artists.joinToString(", ") { it.name },
                listOfNotNull(kindName(a.type), a.releaseDate?.take(4), songsLength(if (complete) list.size else a.trackCount, if (complete) list.sumOf { it.durationMs } else null)).joinToString(" · "), onBack,
                onPlay = { scope.act { api.player.play(uri) } },
                onShuffle = { scope.launch { playShuffled(api, uri) } },
            ) {
                TextButton(onClick = {
                    val on = !saved
                    saved = on
                    nav.scope.act { attempt({ saved = !on }) { setSaved(api, uri, on) } }
                }) { Text(if (saved) "Enregistré ✓" else "Enregistrer l’album", color = if (saved) Accent else TextSecondary) }
                if (artist != null && artist.uri.isNotBlank()) TextButton({ nav.open(DesktopRoute.ArtistDetail(artist.uri)) }) { Text("Voir l’artiste", color = TextSecondary) }
                AlbumOptions(a, list.takeIf { complete }.orEmpty())
            }
        }
        itemsIndexed(list) { index, track ->
            TrackRowFull(track, track.uri == current, onPlay = { scope.act { api.player.play(uri, index = index) } }, number = index + 1)
        }
        error?.let { item { Text(it, color = TextSecondary, modifier = Modifier.padding(Gutter)) } }
        item {
            Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp)) {
                (listOfNotNull(a.releaseDate?.let(::longDate), a.label) + a.copyrights).forEach { Text(it, color = TextSecondary, fontSize = 12.sp) }
            }
        }
        if (others.isNotEmpty()) item { AlbumTiles("Autres sorties de ${artist?.name}", others) }
        if (similar.isNotEmpty()) item { AlbumTiles("Dans le même esprit", similar) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlbumTiles(title: String, albums: List<Album>) {
    val nav = LocalNav.current
    SectionTitle(title)
    FlowRow(Modifier.padding(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        albums.forEach { o ->
            CoverTile(o.images.best(300)?.url, o.name, listOfNotNull(o.releaseDate?.take(4), kindName(o.type)).joinToString(" · "),
                Modifier.width(150.dp).clip(TileShape).clickable { nav.open(DesktopRoute.AlbumDetail(o.uri)) })
        }
    }
}

/** "2023-05-12…" as "12 mai 2023"; what is not a full date stays as it is. */
internal fun longDate(date: String): String = runCatching {
    java.time.LocalDate.parse(date.take(10)).format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.FRANCE))
}.getOrDefault(date)

@Composable
private fun AlbumOptions(album: Album, songs: List<Track>) {
    val nav = LocalNav.current
    var open by remember { mutableStateOf(false) }
    var picking by remember(open) { mutableStateOf(false) }
    var code by remember { mutableStateOf(false) }
    Box {
        GlyphButton(Glyphs.more, "Plus d’options") { open = true }
        DropdownMenu(open && !picking, { open = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
            ListItems(album.uri, songs, { open = false }, onPick = { picking = true }, onCode = { code = true })
        }
        AddToPlaylistMenu(songs.map { it.uri }, open && picking, { open = false }, onBack = { picking = false })
        if (code) CodePanel(album.uri, album.name) { code = false }
    }
}

/** The menu entries of a whole album or playlist; [songs] is empty until they are all there. */
@Composable
internal fun ListItems(uri: Uri, songs: List<Track>, close: () -> Unit, onPick: () -> Unit, onCode: () -> Unit) {
    val nav = LocalNav.current
    if (songs.isNotEmpty()) {
        MenuItem("Lire ensuite") { close(); nav.scope.act("À lire ensuite") { nav.api.player.playNext(songs.map { it.uri }) } }
        MenuItem("Ajouter à la file d’attente") { close(); nav.scope.act("Ajouté à la file d’attente") { nav.api.player.addToQueue(songs.map { it.uri }) } }
        MenuItem("Ajouter à une playlist ›", onPick)
    }
    MenuItem("Copier le lien") { close(); nav.scope.act("Lien copié") { putOnClipboard(webAddress(uri)) } }
    MenuItem("Afficher le Spotify Code") { close(); onCode() }
}
