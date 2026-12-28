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
