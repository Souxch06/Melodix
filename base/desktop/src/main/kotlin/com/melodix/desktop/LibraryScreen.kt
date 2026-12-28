package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.PaddingValues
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


@Composable
internal fun LibraryScreen(api: SpotifyApi, onOpen: (DesktopRoute) -> Unit, onOpenLyrics: (Track) -> Unit, onOpenLiked: () -> Unit) {
    var items by remember { mutableStateOf<List<LibraryItem>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf<LibraryFilter>(LibraryFilter.ALL) }
    var newPlaylist by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val contextUri = api.player.state.collectAsState().value?.contextUri

    LaunchedEffect(api, filter, reload) {
        items = null
        loadError = null
        try {
            loadPages({ api.library.items(filter = filter, offset = it, limit = 100) }) { items = items.orEmpty() + it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e.message ?: "Impossible de charger votre bibliothèque"
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { PageTitle("Bibliothèque") }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibraryFilter.entries.forEach { f -> Chip(frKind(f.name), f == filter) { filter = f } }
            }
        }
        item {
            Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).clip(CircleShape).background(Panel2).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    if (newPlaylist.isEmpty()) Text("Nom de la nouvelle playlist", color = TextSecondary, fontSize = 14.sp)
                    BasicTextField(newPlaylist, { newPlaylist = it }, textStyle = androidx.compose.ui.text.TextStyle(color = TextPrimary, fontSize = 14.sp), cursorBrush = SolidColor(Accent), singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    val name = newPlaylist.trim()
                    if (name.isNotEmpty()) scope.launch {
                        runCatching { api.playlists.create(name); newPlaylist = ""; reload++ }
                    }
                }) { Text("Créer") }
            }
        }
        item {
            MediaRow(null, "Titres likés", "Playlist", onOpenLiked, cover = {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Accent), contentAlignment = Alignment.Center) {
                    Image(Glyphs.liked, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(Color.Black))
                }
            })
        }
        items(items.orEmpty()) { item ->
            LibraryRow(item, playing = item.uri == contextUri) { onOpen(routeFor(item.uri, item.name)) }
        }
        val note = loadError ?: if (items == null) "Chargement de votre bibliothèque…" else null
        if (note != null) item { Text(note, color = TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(Gutter)) }
    }
}


@Composable
internal fun LibraryRow(item: LibraryItem, playing: Boolean = false, onClick: () -> Unit) {
    val subtitle = listOfNotNull(frKind(item.kind.name), item.subtitle?.takeIf { it.isNotBlank() && it != frKind(item.kind.name) }).joinToString(" · ")
    MediaRow(item.images.best(200)?.url, item.name, subtitle, onClick, round = item.kind == MediaKind.ARTIST, playing = playing)
}
