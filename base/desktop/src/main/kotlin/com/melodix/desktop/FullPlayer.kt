package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Repeat
import app.myspoti.api.Track
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The phone's full-screen Immersive player: the cover large, the title, the bar, the five buttons. */
@Composable
internal fun FullPlayer(api: SpotifyApi, onClose: () -> Unit, onLyrics: (Track) -> Unit) {
    val state by api.player.state.collectAsState()
    val scope = rememberCoroutineScope()
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state?.isPaused, state?.item?.uri) {
        while (state?.isPaused == false) { nowMs = System.currentTimeMillis(); delay(500) }
    }
    val st = state
    val item = st?.item
    // Clicks must not reach the page underneath.
    Box(
        Modifier.fillMaxSize().clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {}
            .background(Brush.verticalGradient(listOf(Accent.copy(alpha = 0.35f).compositeOn(Bg), Bg))),
    ) {
        TextButton(onClick = onClose, modifier = Modifier.padding(16.dp)) { Text("▾ Fermer", color = TextSecondary) }
        if (item == null) {
            Text("Rien en lecture", color = TextSecondary, modifier = Modifier.align(Alignment.Center))
            return@Box
        }
        val duration = item.durationMs.coerceAtLeast(1)
        val position = st.positionAt(nowMs).coerceIn(0, duration)
        val repeat = st.repeat
        Column(Modifier.align(Alignment.Center).widthIn(max = 460.dp).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CardImage(item.imageUrl, Modifier.weight(1f, fill = false).aspectRatio(1f).clip(RoundedCornerShape(18.dp)))
            Spacer(Modifier.height(20.dp))
            Text(item.name, color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
            Text(item.artists.joinToString(", ") { it.name }, color = TextSecondary, fontSize = 15.sp, maxLines = 1)
            Spacer(Modifier.height(12.dp))
            ThinBar((position.toFloat() / duration).coerceIn(0f, 1f), Modifier.fillMaxWidth()) { f ->
                scope.launch { runCatching { api.player.seek((f * duration).toLong()) } }
            }
            Row(Modifier.fillMaxWidth()) {
                Text(formatMs(position), color = TextSecondary, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                Text(formatMs(duration), color = TextSecondary, fontSize = 11.sp)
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
            TextButton(onClick = { onLyrics(Track(item.uri, item.name, item.durationMs, item.artists, album = item.album)) }) {
                Text("Paroles", color = Accent, fontSize = 15.sp)
            }
        }
    }
}

private fun androidx.compose.ui.graphics.Color.compositeOn(under: androidx.compose.ui.graphics.Color) =
    androidx.compose.ui.graphics.Color(red * alpha + under.red * (1 - alpha), green * alpha + under.green * (1 - alpha), blue * alpha + under.blue * (1 - alpha))
