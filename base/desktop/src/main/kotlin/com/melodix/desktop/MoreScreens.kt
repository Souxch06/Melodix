// Melodix desktop: Liked Songs, Recently played, My profile and Spotify Connect devices.
// GPL-3.0. Based on Myspoti. Same shared :api surface as Android, desktop-only UI.
package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import kotlinx.coroutines.CoroutineScope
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Device
import app.myspoti.api.HistoryEntry
import app.myspoti.api.MediaKind
import app.myspoti.api.SavedTrack
import app.myspoti.api.TimeRange
import app.myspoti.api.TopContent
import app.myspoti.api.Track
import app.myspoti.api.best
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.launch

@Composable
internal fun LikedScreen(api: SpotifyApi, back: () -> Unit, onOpenLyrics: (Track) -> Unit) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<SavedTrack>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val likes = remember { Likes(api, scope) }
    val current = currentTrackUri(api)
    LaunchedEffect(Unit) {
        runCatching {
            loadPages({ api.library.likedTracks(offset = it, limit = 50) }) { page ->
                likes.assume(page.map { it.track })
                items = items.orEmpty() + page
            }
        }.onFailure { error = it.message ?: "Impossible de charger les titres likés" }
    }
    val list = items
    when {
        list == null -> MessageBox(error ?: "Chargement des titres likés…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(
                    null, "Titres likés", null, "${list.size} titres", back,
                    onPlay = { scope.launch { runCatching { api.player.play(LIKED_URI) } } },
                    onShuffle = { scope.launch { playShuffled(api, LIKED_URI) } },
                    cover = { m ->
                        Box(m.background(Accent), contentAlignment = Alignment.Center) {
                            Image(Glyphs.liked, null, Modifier.size(96.dp), colorFilter = ColorFilter.tint(Color.Black))
                        }
                    },
                )
            }
            items(list) { saved ->
                val track = saved.track
                TrackRowFull(track, track.uri in likes.uris, track.uri == current,
                    onToggleLike = { likes.toggle(track.uri, it) },
                    onPlay = { scope.launch { runCatching { api.player.play(LIKED_URI, trackUri = track.uri) } } },
                    onQueue = { scope.launch { runCatching { api.player.addToQueue(listOf(track.uri)) } } },
                    onOpenLyrics = { onOpenLyrics(track) },
                )
            }
            error?.let { item { Text("Impossible de charger la suite : $it", color = TextSecondary, modifier = Modifier.padding(Gutter)) } }
        }
    }
}

@Composable
internal fun RecentsScreen(api: SpotifyApi, back: () -> Unit, onOpen: (DesktopRoute) -> Unit) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<HistoryEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val current = currentTrackUri(api)
    LaunchedEffect(Unit) {
        runCatching { items = api.users.history() }.onFailure { error = it.message ?: "Impossible de charger les écoutes récentes" }
    }
    val list = items
    when {
        error != null -> MessageBox(error!!)
        list == null -> MessageBox("Chargement des écoutes récentes…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item { BackHead("Écoutés récemment", null, back) }
            items(list) { entry -> HistoryRow(api, scope, entry, entry.uri == current, onOpen) }
        }
    }
}

@Composable
private fun HistoryRow(api: SpotifyApi, scope: CoroutineScope, entry: HistoryEntry, playing: Boolean, onOpen: (DesktopRoute) -> Unit) {
    MediaRow(entry.images.best(200)?.url, entry.name, frKind(entry.kind.name), {
        if (entry.kind == MediaKind.TRACK) scope.launch { runCatching { api.player.play(entry.uri) } }
        else onOpen(routeFor(entry.uri, entry.name))
    }, round = entry.kind == MediaKind.ARTIST, playing = playing) {
        entry.playedAtMs?.let { Text(remember(it) { java.text.SimpleDateFormat("d MMM", java.util.Locale.FRANCE).format(java.util.Date(it)) }, color = TextSecondary, fontSize = 12.sp) }
    }
}

@Composable
internal fun ProfileScreen(api: SpotifyApi, back: () -> Unit, onOpen: (DesktopRoute) -> Unit) {
    val scope = rememberCoroutineScope()
    var me by remember { mutableStateOf<app.myspoti.api.Account?>(null) }
    var top by remember { mutableStateOf<TopContent?>(null) }
    var range by remember { mutableStateOf(TimeRange.SHORT_TERM) }
    var history by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    val likes = remember { Likes(api, scope) }
    val current = currentTrackUri(api)
    LaunchedEffect(Unit) {
        runCatching {
            me = api.users.me()
            top = api.users.top(range, limit = 20)
            history = runCatching { api.users.history() }.getOrDefault(emptyList())
        }.onFailure { error = it.message ?: "Impossible de charger votre profil" }
    }
    LaunchedEffect(range) {
        if (me != null) runCatching { top = api.users.top(range, limit = 20) }
    }
    LaunchedEffect(top) { top?.let { likes.fetch(it.tracks) } }
    val account = me
    when {
        error != null -> MessageBox(error!!)
        account == null -> MessageBox("Chargement de votre profil…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(account.images.best(600)?.url, account.name, null, if (account.premium) "Premium" else "Compte gratuit", back, round = true)
                Row(Modifier.padding(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeRange.entries.forEach { r ->
                        Chip(when (r) { TimeRange.SHORT_TERM -> "4 semaines"; TimeRange.MEDIUM_TERM -> "6 mois"; TimeRange.LONG_TERM -> "Depuis le début" }, r == range) { range = r }
                    }
                }
                SectionTitle("Vos titres préférés")
            }
            items(top?.tracks.orEmpty()) { track ->
                TrackRowFull(track, track.uri in likes.uris, track.uri == current,
                    onToggleLike = { likes.toggle(track.uri, it) },
                    onPlay = { scope.launch { runCatching { api.player.play(track.uri) } } },
                    onQueue = { scope.launch { runCatching { api.player.addToQueue(listOf(track.uri)) } } },
                )
            }
            top?.artists?.takeIf { it.isNotEmpty() }?.let { artists ->
                item { SectionTitle("Vos artistes préférés") }
                items(artists) { artist -> ArtistRow(artist) { onOpen(DesktopRoute.ArtistDetail(artist.uri)) } }
            }
            if (history.isNotEmpty()) {
                item { SectionTitle("Écoutés récemment") }
                items(history) { entry -> HistoryRow(api, scope, entry, entry.uri == current, onOpen) }
            }
        }
    }
}

private const val LIKED_URI = "spotify:collection:tracks"

@Composable
internal fun DevicesPanel(api: SpotifyApi, onClose: () -> Unit) {
    val devices by api.devices.devices.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var volumes by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    LaunchedEffect(Unit) {
        runCatching { api.devices.refresh() }.onFailure { error = it.message }
        volumes = devices.mapNotNull { d -> d.volume?.let { d.id to it.toFloat() } }.toMap()
    }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Appareils (Spotify Connect)", color = TextPrimary, fontSize = 14.sp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { scope.launch { runCatching { api.devices.refresh() } } }) { Text("Actualiser", color = Accent) }
            TextButton(onClick = onClose) { Text("Fermer", color = TextSecondary) }
        }
        error?.let { Text(it, color = TextSecondary, fontSize = 12.sp) }
        if (devices.isEmpty()) Text("Aucun appareil. Lancez un titre ici, puis actualisez.", color = TextSecondary, fontSize = 12.sp)
        devices.forEach { device: Device ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${device.name} · ${device.type}${if (device.active) " · lecture ici" else ""}", color = if (device.active) Accent else TextPrimary, fontSize = 13.sp, maxLines = 1)
                    if (device.local) Text("Cette application", color = TextSecondary, fontSize = 11.sp)
                }
                if (!device.active) {
                    TextButton(onClick = {
                        scope.launch {
                            runCatching { if (device.local) api.devices.pullHere() else api.devices.transfer(device.id, play = true) }
                                .onFailure { error = it.message }
                        }
                    }) { Text("Lire ici", color = Accent, fontSize = 12.sp) }
                }
                val vol = volumes[device.id]
                if (vol != null) {
                    Slider(value = vol.coerceIn(0f, 1f), onValueChange = { nv ->
                        volumes = volumes + (device.id to nv)
                        scope.launch { runCatching { api.devices.setVolume(device.id, nv.toDouble()) } }
                    }, modifier = Modifier.width(110.dp))
                }
            }
        }
    }
}
