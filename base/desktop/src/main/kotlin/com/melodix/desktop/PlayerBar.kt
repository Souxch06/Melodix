package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Repeat
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


@Composable
internal fun PlayerBar(api: SpotifyApi, onExpand: () -> Unit) {
    val state by api.player.state.collectAsState()
    val scope = rememberCoroutineScope()
    var likedCurrent by remember { mutableStateOf(false) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state?.isPaused, state?.item?.uri) {
        while (state != null && !state!!.isPaused && state!!.item != null) { nowMs = System.currentTimeMillis(); delay(500) }
    }
    LaunchedEffect(state?.item?.uri) {
        val uri = state?.item?.uri
        likedCurrent = if (uri.isNullOrBlank()) false else runCatching { api.library.contains(listOf(uri)).firstOrNull() == true }.getOrDefault(false)
    }

    val shape = RoundedCornerShape(28.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
    val wide = maxWidth >= 600.dp
    Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().barGlass(shape).padding(horizontal = 12.dp, vertical = 6.dp)) {
        val st = state
        val playing = st?.item
        val repeat = st?.repeat ?: Repeat.OFF
        // The phone's capsule (cover, title, play, next), with the controls a wide window has room for.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onExpand() }.semantics { contentDescription = "Ouvrir le lecteur" }, verticalAlignment = Alignment.CenterVertically) {
                CardImage(playing?.imageUrl, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(playing?.name ?: "Rien en lecture", color = TextPrimary, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(playing?.artists?.joinToString(", ") { it.name } ?: "Choisissez un titre", color = TextSecondary, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (playing != null) {
                PlayerGlyph(if (likedCurrent) Glyphs.liked else Glyphs.like, "J’aime", active = likedCurrent) {
                    val uri = playing.uri
                    likedCurrent = !likedCurrent
                    scope.launch { runCatching { if (likedCurrent) api.library.add(listOf(uri)) else api.library.remove(listOf(uri)) } }
                }
            }
            if (wide) PlayerGlyph(Glyphs.shuffle, "Aléatoire", active = st?.shuffle == true, dot = st?.shuffle == true) {
                scope.launch { runCatching { api.player.setShuffle(st?.shuffle != true) } }
            }
            if (wide) PlayerGlyph(Glyphs.previous, "Précédent", size = 28) { scope.launch { runCatching { api.player.previous() } } }
            PlayerGlyph(if (st?.isPaused != false) Glyphs.play else Glyphs.pause, "Lecture ou pause", size = 32) {
                scope.launch { runCatching { if (st == null || st.isPaused) api.player.resume() else api.player.pause() } }
            }
            PlayerGlyph(Glyphs.next, "Suivant", size = 32) { scope.launch { runCatching { api.player.next() } } }
            if (wide) PlayerGlyph(if (repeat == Repeat.TRACK) Glyphs.repeatOne else Glyphs.repeat, "Répétition", active = repeat != Repeat.OFF, dot = repeat != Repeat.OFF) {
                scope.launch {
                    runCatching {
                        api.player.setRepeat(when (repeat) { Repeat.OFF -> Repeat.CONTEXT; Repeat.CONTEXT -> Repeat.TRACK; Repeat.TRACK -> Repeat.OFF })
                    }
                }
            }
        }
        if (st != null && playing != null) {
            val duration = playing.durationMs.coerceAtLeast(1)
            ThinBar((st.positionAt(nowMs).toFloat() / duration).coerceIn(0f, 1f), Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { frac ->
                scope.launch { runCatching { api.player.seek((frac * duration).toLong()) } }
            }
        }
    }
    }
}


/** A thin bar, clicked to seek or set. */
@Composable
internal fun ThinBar(value: Float, modifier: Modifier, onSet: (Float) -> Unit) {
    val set by rememberUpdatedState(onSet)
    Box(
        modifier.height(20.dp).pointerInput(Unit) { detectTapGestures { set((it.x / size.width).coerceIn(0f, 1f)) } },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)))
        Box(Modifier.fillMaxWidth(value).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.9f)))
    }
}


@Composable
internal fun PlayerGlyph(glyph: ImageVector, label: String, size: Int = 24, active: Boolean = true, dot: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier.padding(horizontal = 6.dp).clip(CircleShape).clickable { onClick() }.padding(8.dp)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(glyph, null, Modifier.size(size.dp), colorFilter = ColorFilter.tint(if (dot) Accent else Color.White), alpha = if (active || size > 24) 1f else 0.55f)
        if (size == 24) Box(Modifier.padding(top = 2.dp).size(4.dp).background(if (dot) Accent else Color.Transparent, CircleShape))
    }
}


@Composable
internal fun TextButtonSmall(label: String, onClick: () -> Unit) {
    Box(Modifier.padding(horizontal = 6.dp).clip(RoundedCornerShape(6.dp)).clickable { onClick() }.padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(label, color = TextSecondary, fontSize = 12.sp)
    }
}
