package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.NowPlaying
import app.myspoti.api.Repeat
import app.myspoti.api.Track
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class PlayerPanel { LYRICS, DEVICES, QUEUE }

/** The phone's full-screen Immersive player; lyrics, devices and queue open beside the cover. */
@Composable
internal fun FullPlayer(api: SpotifyApi, onClose: () -> Unit, @Suppress("UNUSED_PARAMETER") onLyrics: (Track) -> Unit) {
    val state by api.player.state.collectAsState()
    var panel by remember { mutableStateOf<PlayerPanel?>(null) }
    fun toggle(p: PlayerPanel) { panel = if (panel == p) null else p }
    val item = state?.item
    // Clicks must not reach the page underneath.
    BoxWithConstraints(Modifier.fillMaxSize().clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}.background(Bg)) {
        val wide = maxWidth >= 900.dp
        // The cover, blurred across the window, gives the background its colours.
        CardImage(item?.imageUrl, Modifier.fillMaxSize().blur(90.dp))
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            RoundIcon(Icons.down, "Fermer le lecteur", onClick = onClose)
            if (item == null) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text("Rien en lecture", color = TextSecondary) }
                return@Column
            }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally)) {
                if (wide || panel == null) Controls(api, Modifier.weight(1f, fill = false).widthIn(max = 460.dp).fillMaxHeight())
                panel?.let { p ->
                    Box(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxHeight()) {
                        when (p) {
                            PlayerPanel.LYRICS -> LyricsBody(api, item.uri, Modifier.fillMaxSize())
                            PlayerPanel.DEVICES -> Column(Modifier.verticalScroll(rememberScrollState())) { DevicesPanel(api) { panel = null } }
                            PlayerPanel.QUEUE -> QueueList(api)
                        }
                    }
                }
            }
            Row(Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                RoundIcon(Icons.lyrics, "Paroles", panel == PlayerPanel.LYRICS) { toggle(PlayerPanel.LYRICS) }
                RoundIcon(Icons.devices, "Appareils", panel == PlayerPanel.DEVICES) { toggle(PlayerPanel.DEVICES) }
                RoundIcon(Icons.queue, "File d’attente", panel == PlayerPanel.QUEUE) { toggle(PlayerPanel.QUEUE) }
            }
        }
    }
}

/** Cover, title and like, progress, transport and volume. */
@Composable
private fun Controls(api: SpotifyApi, modifier: Modifier) {
    val state by api.player.state.collectAsState()
    val scope = rememberCoroutineScope()
    val st = state ?: return
    val item = st.item ?: return
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var liked by remember(item.uri) { mutableStateOf(false) }
    var volume by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(st.isPaused, item.uri) {
        nowMs = System.currentTimeMillis()
        while (!st.isPaused) { delay(500); nowMs = System.currentTimeMillis() }
    }
    LaunchedEffect(item.uri) {
        liked = runCatching { api.library.contains(listOf(item.uri)).firstOrNull() == true }.getOrDefault(false)
        volume = runCatching { api.player.volume() }.getOrNull()
    }
    val duration = item.durationMs.coerceAtLeast(1)
    val position = st.positionAt(nowMs).coerceIn(0, duration)
    val repeat = st.repeat

    Column(modifier, verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CardImage(item.imageUrl, Modifier.weight(1f, fill = false).aspectRatio(1f).shadow(24.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)))
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.artists.joinToString(", ") { it.name }, color = Color.White.copy(alpha = 0.7f), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            RoundIcon(if (liked) Glyphs.liked else Glyphs.like, if (liked) "Retirer de vos titres likés" else "J’aime", liked) {
                val was = liked
                liked = !was
                scope.launch {
                    runCatching { if (was) api.library.remove(listOf(item.uri)) else api.library.add(listOf(item.uri)) }.onFailure { liked = was }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        ThinBar((position.toFloat() / duration).coerceIn(0f, 1f), Modifier.fillMaxWidth()) { f ->
            scope.launch { runCatching { api.player.seek((f * duration).toLong()) } }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(formatMs(position), color = TextSecondary, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text("-" + formatMs(duration - position), color = TextSecondary, fontSize = 11.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            PlayerGlyph(Glyphs.shuffle, "Aléatoire", active = st.shuffle, dot = st.shuffle) { scope.launch { runCatching { api.player.setShuffle(!st.shuffle) } } }
            PlayerGlyph(Glyphs.previous, "Précédent", size = 40) { scope.launch { runCatching { api.player.previous() } } }
            PlayerGlyph(if (st.isPaused) Glyphs.play else Glyphs.pause, "Lecture ou pause", size = 56) {
                scope.launch { runCatching { if (st.isPaused) api.player.resume() else api.player.pause() } }
            }
            PlayerGlyph(Glyphs.next, "Suivant", size = 40) { scope.launch { runCatching { api.player.next() } } }
            PlayerGlyph(if (repeat == Repeat.TRACK) Glyphs.repeatOne else Glyphs.repeat, "Répétition", active = repeat != Repeat.OFF, dot = repeat != Repeat.OFF) {
                scope.launch {
                    runCatching { api.player.setRepeat(when (repeat) { Repeat.OFF -> Repeat.CONTEXT; Repeat.CONTEXT -> Repeat.TRACK; Repeat.TRACK -> Repeat.OFF }) }
                }
            }
        }
        volume?.let { v ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(Icons.volumeDown, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(TextSecondary))
                ThinBar(v.toFloat().coerceIn(0f, 1f), Modifier.weight(1f).padding(horizontal = 10.dp).semantics { contentDescription = "Volume" }) { nv ->
                    volume = nv.toDouble()
                    scope.launch { runCatching { api.player.setVolume(nv.toDouble()) } }
                }
                Image(Icons.volumeUp, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(TextSecondary))
            }
        }
    }
}

@Composable
private fun QueueList(api: SpotifyApi) {
    val queue by api.player.queue.collectAsState()
    val queued = queue?.queued.orEmpty()
    val nextUp = queue?.nextUp.orEmpty()
    if (queued.isEmpty() && nextUp.isEmpty()) {
        MessageBox("La file d’attente est vide.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        for ((title, list) in listOf("File d’attente" to queued, "À suivre" to nextUp)) {
            if (list.isEmpty()) continue
            item { Text(title, color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp)) }
            items(list) { QueueRow(api, it) }
        }
    }
}

@Composable
private fun QueueRow(api: SpotifyApi, track: NowPlaying) {
    val scope = rememberCoroutineScope()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { scope.launch { runCatching { api.player.skipTo(track) } } }.padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardImage(track.imageUrl, Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.name, color = TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artists.joinToString(", ") { it.name }, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RoundIcon(glyph: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).background(Color.White.copy(alpha = if (active) 0.22f else 0.08f)).clickable { onClick() }.padding(10.dp)
            .semantics { contentDescription = label },
    ) {
        Image(glyph, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Color.White))
    }
}

/** Material Icons paths (Apache-2.0) that only this screen draws. */
private object Icons {
    private fun icon(path: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.White)).build()

    val down = icon("M7.41,8.59L12,13.17l4.59,-4.58L18,10l-6,6 -6,-6z")
    val lyrics = icon("M20,2L4,2c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2L22,4c0,-1.1 -0.9,-2 -2,-2z")
    val devices = icon("M21,3L3,3c-1.1,0 -2,0.9 -2,2v3h2L3,5h18v14h-7v2h7c1.1,0 2,-0.9 2,-2L23,5c0,-1.1 -0.9,-2 -2,-2zM1,18v3h3c0,-1.66 -1.34,-3 -3,-3zM1,14v2c2.76,0 5,2.24 5,5h2c0,-3.87 -3.13,-7 -7,-7zM1,10v2c4.97,0 9,4.03 9,9h2c0,-6.08 -4.93,-11 -11,-11z")
    val queue = icon("M3,13h2v-2L3,11v2zM3,17h2v-2L3,15v2zM3,9h2L5,7L3,7v2zM7,13h14v-2L7,11v2zM7,17h14v-2L7,15v2zM7,7v2h14L21,7L7,7z")
    val volumeDown = icon("M18.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM5,9v6h4l5,5L14,4L9,9L5,9z")
    val volumeUp = icon("M3,9v6h4l5,5L12,4L7,9L3,9zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z")
}
