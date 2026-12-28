package com.melodix.desktop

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
internal fun LibraryRow(item: LibraryItem, onClick: () -> Unit) {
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
