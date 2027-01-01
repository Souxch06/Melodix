package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.myspoti.api.PlayerState
import kotlinx.coroutines.launch

/** The small window that stays over the others; while it is open the main one is hidden. */
internal var miniOpen by mutableStateOf(false)

@Composable
internal fun MiniPlayerWindow() {
    Window(
        onCloseRequest = { miniOpen = false },
        title = "Melodix",
        icon = appIcon(),
        alwaysOnTop = true,
        resizable = false,
        state = rememberWindowState(width = 380.dp, height = 188.dp, position = WindowPosition(Alignment.BottomEnd)),
    ) {
        MaterialTheme(colorScheme = melodixScheme, typography = melodixType) { MiniPlayerBody(currentPlayer) }
    }
}

@Composable
internal fun MiniPlayerBody(player: DesktopPlayer?) {
    val scope = rememberCoroutineScope()
    val state by produceState<PlayerState?>(null, player) { player?.state?.collect { value = it } }
    val item = state?.item
    Column(Modifier.fillMaxSize().background(Bg).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardImage(item?.imageUrl, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(item?.name ?: "Rien en lecture", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item?.artists?.joinToString(", ") { it.name }.orEmpty(), color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            PlayerGlyph(Glyphs.previous, "Précédent", size = 26) { player?.let { p -> scope.launch { runCatching { p.previous() } } } }
            PlayerGlyph(if (state?.isPaused != false) Glyphs.play else Glyphs.pause, "Lecture ou pause", size = 30) {
                player?.let { p -> scope.launch { runCatching { if (p.state.value?.isPaused != false) p.resume() else p.pause() } } }
            }
            PlayerGlyph(Glyphs.next, "Suivant", size = 26) { player?.let { p -> scope.launch { runCatching { p.next() } } } }
        }
    }
}
