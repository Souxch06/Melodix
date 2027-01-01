package com.melodix.desktop

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Player
import app.myspoti.api.Repeat
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class PlayerPanel { LYRICS, DEVICES, QUEUE }

/** The phone's full-screen Immersive player; lyrics, devices and queue open beside the cover. */
@Composable
internal fun FullPlayer(api: MyspotiApi, onClose: () -> Unit) {
    val state by api.player.state.collectAsState()
    var panel by remember { mutableStateOf<PlayerPanel?>(null) }
    fun toggle(p: PlayerPanel) { panel = if (panel == p) null else p }
    val item = state?.item
    val nav = LocalNav.current
    // Clicks must not reach the page underneath.
    BoxWithConstraints(Modifier.fillMaxSize().clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}.background(Bg)) {
        val wide = maxWidth >= 900.dp
        // The cover's colours behind everything.
        if (playerColours) CoverWash(item?.imageUrl, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            RoundIcon(PlayerIcons.down, "Fermer le lecteur", onClick = onClose)
            if (item == null) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text("Rien en lecture", color = TextSecondary) }
                return@Column
            }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally)) {
                if (wide || panel == null) Controls(api, onClose, Modifier.weight(1f, fill = false).widthIn(max = 460.dp).fillMaxHeight())
                panel?.let { p ->
                    Box(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxHeight()) {
                        when (p) {
                            PlayerPanel.LYRICS -> LyricsBody(api, item.uri, Modifier.fillMaxSize())
                            PlayerPanel.DEVICES -> DevicesSheet(api)
                            PlayerPanel.QUEUE -> QueuePanel(api)
                        }
                    }
                }
            }
            Row(Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                RoundIcon(PlayerIcons.lyrics, "Paroles", panel == PlayerPanel.LYRICS) { toggle(PlayerPanel.LYRICS) }
                RoundIcon(PlayerIcons.devices, "Appareils", panel == PlayerPanel.DEVICES) { toggle(PlayerPanel.DEVICES) }
                RoundIcon(PlayerIcons.queue, "File d’attente", panel == PlayerPanel.QUEUE) { toggle(PlayerPanel.QUEUE) }
                SleepButton(api.player) { label, active, open -> RoundIcon(MoreGlyphs.timer, label, active, onClick = open) }
                if (item.isSpoken) SpeedButton(api.player, state?.speed ?: 1.0)
                else RoundIcon(MoreGlyphs.people, "Jam") { onClose(); nav.open(JamPage) }
            }
        }
    }
}

/** Cover, title and like, progress, transport and volume. */
@Composable
private fun Controls(api: MyspotiApi, onClose: () -> Unit, modifier: Modifier) {
    val state by api.player.state.collectAsState()
    val scope = rememberCoroutineScope()
    val st = state ?: return
    val item = st.item ?: return
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    val nav = LocalNav.current
    val liked = item.uri in nav.likes.uris
    var menu by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(st.isPaused, item.uri) {
        nowMs = System.currentTimeMillis()
        while (!st.isPaused) { delay(500); nowMs = System.currentTimeMillis() }
    }
    LaunchedEffect(item.uri) {
        volume = runCatching { api.player.volume() }.getOrNull()
    }
    val duration = item.durationMs.coerceAtLeast(1)
    val position = st.positionAt(nowMs).coerceIn(0, duration)
    val repeat = st.repeat

    Column(modifier, verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        val canvas = canvasFrame(api, item.uri)
        // As on the phone, the cover draws back while the song is paused.
        val scale by animateFloatAsState(if (animateCover && !reduceMotion && st.isPaused) 0.9f else 1f)
        val sleeve = Modifier.weight(1f, fill = false).aspectRatio(if (canvas == null) 1f else 9f / 16f, matchHeightConstraintsFirst = canvas != null)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(24.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
        if (canvas == null) CardImage(item.imageUrl, sleeve) else Image(canvas, null, sleeve, contentScale = ContentScale.Crop)
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.artists.joinToString(", ") { it.name }, color = Color.White.copy(alpha = 0.7f), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(enabled = item.artists.firstOrNull()?.uri?.isNotBlank() == true) { onClose(); nav.open(DesktopRoute.ArtistDetail(item.artists.first().uri)) })
            }
            RoundIcon(if (liked) Glyphs.liked else Glyphs.like, if (liked) "Retirer de vos titres likés" else "J’aime", liked, solid = liked) {
                nav.likes.toggle(item.uri, !liked)
            }
            Spacer(Modifier.width(10.dp))
            Box {
                RoundIcon(Glyphs.more, "Plus d’options") { menu = true }
                TrackMenu(item.asTrack(), menu, { menu = false }, onOpened = onClose)
            }
        }
        Spacer(Modifier.height(8.dp))
        ThinBar((position.toFloat() / duration).coerceIn(0f, 1f), Modifier.fillMaxWidth(), "Position dans le titre", step = 5_000f / duration) { f ->
            scope.act { api.player.seek((f * duration).toLong()) }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(formatMs(position), color = TextSecondary, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text("-" + formatMs(duration - position), color = TextSecondary, fontSize = 11.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            PlayerGlyph(Glyphs.shuffle, "Aléatoire", active = st.shuffle, dot = st.shuffle) { scope.act { api.player.setShuffle(!st.shuffle) } }
            if (item.isSpoken) Skip15(api.player, forward = false, size = 40)
            else PlayerGlyph(Glyphs.previous, "Précédent", size = 40) { scope.act { api.player.previous() } }
            PlayerGlyph(if (st.isPaused) Glyphs.play else Glyphs.pause, "Lecture ou pause", size = 56) {
                scope.act { if (st.isPaused) api.player.resume() else api.player.pause() }
            }
            if (item.isSpoken) Skip15(api.player, forward = true, size = 40)
            else PlayerGlyph(Glyphs.next, "Suivant", size = 40) { scope.act { api.player.next() } }
            PlayerGlyph(if (repeat == Repeat.TRACK) Glyphs.repeatOne else Glyphs.repeat, "Répétition", active = repeat != Repeat.OFF, dot = repeat != Repeat.OFF) {
                scope.launch {
                    runCatching { api.player.setRepeat(when (repeat) { Repeat.OFF -> Repeat.CONTEXT; Repeat.CONTEXT -> Repeat.TRACK; Repeat.TRACK -> Repeat.OFF }) }
                }
            }
        }
        if (playerVolumeBar) volume?.let { v -> VolumeRow(v.toFloat(), Modifier.padding(top = 8.dp)) { api.player.setVolume(it.toDouble()) } }
    }
}

/** The speed of a podcast or a book. */
@Composable
private fun SpeedButton(player: Player, speed: Double) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    fun label(s: Double) = (if (s % 1.0 == 0.0) "${s.toInt()}" else "%.1f".format(java.util.Locale.FRANCE, s)) + "×"
    Box {
        Text(
            label(speed), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = if (speed != 1.0) 0.22f else 0.08f)).clickable { open = true }.padding(horizontal = 14.dp, vertical = 9.dp)
                .semantics { contentDescription = "Vitesse de lecture : ${label(speed)}" },
        )
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
            for (s in listOf(0.5, 0.8, 1.0, 1.2, 1.5, 2.0, 3.0)) MenuItem((if (s == speed) "✓ " else "") + label(s)) { open = false; scope.act { player.setSpeed(s) } }
        }
    }
}

@Composable
private fun RoundIcon(glyph: ImageVector, label: String, active: Boolean = false, solid: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).background(if (solid) Accent else Color.White.copy(alpha = if (active) 0.22f else 0.08f)).clickable { onClick() }.padding(10.dp)
            .semantics { contentDescription = label },
    ) {
        Image(glyph, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(if (solid) Color.Black else Color.White))
    }
}

/** Material Icons paths (Apache-2.0) of the player. */
internal object PlayerIcons {
    private fun icon(path: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.White)).build()

    val down = icon("M7.41,8.59L12,13.17l4.59,-4.58L18,10l-6,6 -6,-6z")
    val lyrics = icon("M20,2L4,2c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2L22,4c0,-1.1 -0.9,-2 -2,-2z")
    val devices = icon("M21,3L3,3c-1.1,0 -2,0.9 -2,2v3h2L3,5h18v14h-7v2h7c1.1,0 2,-0.9 2,-2L23,5c0,-1.1 -0.9,-2 -2,-2zM1,18v3h3c0,-1.66 -1.34,-3 -3,-3zM1,14v2c2.76,0 5,2.24 5,5h2c0,-3.87 -3.13,-7 -7,-7zM1,10v2c4.97,0 9,4.03 9,9h2c0,-6.08 -4.93,-11 -11,-11z")
    val queue = icon("M3,13h2v-2L3,11v2zM3,17h2v-2L3,15v2zM3,9h2L5,7L3,7v2zM7,13h14v-2L7,11v2zM7,17h14v-2L7,15v2zM7,7v2h14L21,7L7,7z")
    val volumeDown = icon("M18.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM5,9v6h4l5,5L14,4L9,9L5,9z")
    val volumeUp = icon("M3,9v6h4l5,5L12,4L7,9L3,9zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z")
}
