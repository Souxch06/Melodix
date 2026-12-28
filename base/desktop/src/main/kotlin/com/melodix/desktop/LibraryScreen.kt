package com.melodix.desktop

import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import app.myspoti.api.LibrarySort
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import app.myspoti.api.MediaKind
import kotlinx.coroutines.CancellationException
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.LibraryFilter
import app.myspoti.api.LibraryItem
import app.myspoti.api.Track
import app.myspoti.api.best
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.launch


private fun sortLabel(s: LibrarySort) = when (s) {
    LibrarySort.RECENTS -> "Récents"; LibrarySort.RECENTLY_ADDED -> "Ajoutés récemment"; LibrarySort.ALPHABETICAL -> "Ordre alphabétique"
    LibrarySort.CREATOR -> "Créateur"; LibrarySort.CUSTOM -> "Ordre personnalisé"
}

/** The library, or one [folder] of it. */
@Composable
internal fun LibraryScreen(api: SpotifyApi, onOpen: (DesktopRoute) -> Unit, onOpenLiked: () -> Unit, folder: DesktopRoute.Folder? = null, onBack: () -> Unit = {}) {
    var items by remember(folder) { mutableStateOf<List<LibraryItem>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var sort by remember { mutableStateOf(LibrarySort.RECENTS) }
    var sortMenu by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var newPlaylist by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val contextUri = api.player.state.collectAsState().value?.contextUri

    LaunchedEffect(api, folder, filter, sort, reload) {
        items = null
        loadError = null
        try {
            loadPages({ api.library.items(filter = filter, sort = sort, folderUri = folder?.uri, offset = it, limit = 100) }) { items = items.orEmpty() + it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = "Impossible de charger votre bibliothèque."
        }
    }
    val shown = items?.filter { it.name.contains(query.trim(), ignoreCase = true) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            if (folder != null) BackHead(folder.name, "Dossier", onBack)
            else Row(Modifier.padding(end = Gutter), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { PageTitle("Bibliothèque") }
                IconButton(onClick = { creating = !creating }) { Image(Glyphs.add, "Nouvelle playlist", Modifier.size(28.dp), colorFilter = ColorFilter.tint(TextPrimary)) }
            }
        }
        if (creating) item {
            Row(Modifier.padding(horizontal = Gutter, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(newPlaylist, "Nom de la nouvelle playlist", Modifier.weight(1f)) { newPlaylist = it }
                Spacer(Modifier.width(8.dp))
                Button(enabled = newPlaylist.isNotBlank(), onClick = {
                    scope.act("Playlist créée") { api.playlists.create(newPlaylist.trim()); newPlaylist = ""; creating = false; reload++ }
                }) { Text("Créer") }
            }
        }
        if (folder == null) item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibraryFilter.entries.forEach { f -> Chip(frKind(f.name), f == filter) { filter = f } }
            }
        }
        item {
            Row(Modifier.padding(horizontal = Gutter, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(query, "Rechercher dans la bibliothèque", Modifier.weight(1f)) { query = it }
                Box {
                    TextButton(onClick = { sortMenu = true }) { Text(sortLabel(sort) + " ▾", color = TextSecondary, fontSize = 14.sp) }
                    DropdownMenu(sortMenu, { sortMenu = false }, containerColor = Panel2) {
                        LibrarySort.entries.forEach { s -> MenuItem(sortLabel(s)) { sort = s; sortMenu = false } }
                    }
                }
            }
        }
        if (folder == null && query.isBlank() && (filter == LibraryFilter.ALL || filter == LibraryFilter.PLAYLISTS)) item {
            MediaRow(null, "Titres likés", "Playlist", onOpenLiked, cover = { LikedCover(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)), 24.dp) })
        }
        items(shown.orEmpty().filterNot { it.kind == MediaKind.COLLECTION && it.uri.endsWith(":collection") }) { item ->
            LibraryRow(item, playing = item.uri == contextUri) {
                onOpen(if (item.kind == MediaKind.FOLDER) DesktopRoute.Folder(item.uri, item.name) else routeFor(item.uri, item.name))
            }
        }
        val note = loadError ?: if (shown == null) "Chargement de votre bibliothèque…" else if (shown.isEmpty()) "Rien à afficher ici." else null
        if (note != null) item { Text(note, color = TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(Gutter)) }
    }
}


@Composable
internal fun LibraryRow(item: LibraryItem, playing: Boolean = false, onClick: () -> Unit) {
    val subtitle = listOfNotNull(frKind(item.kind.name), item.subtitle?.takeIf { it.isNotBlank() && it != frKind(item.kind.name) }).joinToString(" · ")
    MediaRow(item.images.best(200)?.url, item.name, subtitle, onClick, round = item.kind == MediaKind.ARTIST, playing = playing)
}
