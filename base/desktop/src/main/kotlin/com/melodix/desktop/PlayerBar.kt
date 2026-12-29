package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.onClick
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.ItemKind
import app.myspoti.api.MyspotiApi
import app.myspoti.api.NowPlaying
import app.myspoti.api.Player
import app.myspoti.api.Repeat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun PlayerBar(api: MyspotiApi, onExpand: () -> Unit) {
    val state by api.player.state.collectAsState()
    val scope = rememberCoroutineScope()
    val likes = LocalNav.current.likes
    val likedCurrent = state?.item?.uri in likes.uris
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state?.isPaused, state?.item?.uri) {
        while (state != null && !state!!.isPaused && state!!.item != null) { nowMs = System.currentTimeMillis(); delay(500) }
    }
    LaunchedEffect(state?.item?.uri) { state?.item?.let { likes.fetch(listOf(it.asTrack())) } }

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
                PlayerGlyph(if (likedCurrent) Glyphs.liked else Glyphs.like, "J’aime", active = likedCurrent, dot = likedCurrent) {
                    likes.toggle(playing.uri, !likedCurrent)
                }
            }
            if (wide) PlayerGlyph(Glyphs.shuffle, "Aléatoire", active = st?.shuffle == true, dot = st?.shuffle == true) {
                scope.act { api.player.setShuffle(st?.shuffle != true) }
            }
            val spoken = playing?.isSpoken == true
            if (wide && spoken) Skip15(api.player, forward = false, size = 28)
            else if (wide) PlayerGlyph(Glyphs.previous, "Précédent", size = 28) { scope.act { api.player.previous() } }
            PlayerGlyph(if (st?.isPaused != false) Glyphs.play else Glyphs.pause, "Lecture ou pause", size = 32) {
                scope.act { if (st == null || st.isPaused) api.player.resume() else api.player.pause() }
            }
            if (spoken) Skip15(api.player, forward = true, size = 28)
            else PlayerGlyph(Glyphs.next, "Suivant", size = 32) { scope.act { api.player.next() } }
            if (wide) PlayerGlyph(if (repeat == Repeat.TRACK) Glyphs.repeatOne else Glyphs.repeat, "Répétition", active = repeat != Repeat.OFF, dot = repeat != Repeat.OFF) {
                scope.launch {
                    runCatching {
                        api.player.setRepeat(when (repeat) { Repeat.OFF -> Repeat.CONTEXT; Repeat.CONTEXT -> Repeat.TRACK; Repeat.TRACK -> Repeat.OFF })
                    }
                }
            }
            if (wide) PlayerGlyph(Glyphs.mini, "Mini-lecteur", size = 22) { miniOpen = true }
        }
        if (st != null && playing != null) {
            val duration = playing.durationMs.coerceAtLeast(1)
            ThinBar((st.positionAt(nowMs).toFloat() / duration).coerceIn(0f, 1f), Modifier.fillMaxWidth().padding(horizontal = 8.dp), "Position dans le titre", step = 5_000f / duration) { frac ->
                scope.act { api.player.seek((frac * duration).toLong()) }
            }
        }
    }
    }
}


/**
 * A thin bar to seek or set: click, drag, arrow keys, and with [wheel] the mouse wheel. [live] sets while
 * dragging (a volume); otherwise once, on release (a position).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ThinBar(value: Float, modifier: Modifier, label: String = "", live: Boolean = false, wheel: Boolean = false, step: Float = 0.05f, onSet: (Float) -> Unit) {
    val set by rememberUpdatedState(onSet)
    val now by rememberUpdatedState(value)
    var held by remember { mutableStateOf<Float?>(null) }
    var dragging by remember { mutableStateOf(false) }
    val mouse = remember { MutableInteractionSource() }
    val hovered by mouse.collectIsHoveredAsState()
    val focused by mouse.collectIsFocusedAsState()
    // Once released, the bar waits for the player to follow instead of jumping back.
    LaunchedEffect(dragging, held) { if (!dragging && held != null) { delay(900); held = null } }
    fun nudge(by: Float) { held = ((held ?: now) + by).coerceIn(0f, 1f); set(held!!) }
    val shown = held ?: value
    BoxWithConstraints(
        modifier.height(20.dp).hoverable(mouse)
            .onPointerEvent(PointerEventType.Scroll) { e ->
                if (wheel) { nudge(if (e.changes.first().scrollDelta.y < 0) step else -step); e.changes.forEach { it.consume() } }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun at(x: Float) { held = (x / size.width).coerceIn(0f, 1f); if (live) set(held!!) }
                    down.consume()
                    dragging = true
                    try {
                        at(down.position.x)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) { if (!live) held?.let(set); change.consume(); break }
                            if (change.position.x != change.previousPosition.x) at(change.position.x)
                            change.consume()
                        }
                    } finally { dragging = false }
                }
            }
            .onKeyEvent { e ->
                val by = when (e.key) { Key.DirectionRight, Key.DirectionUp -> step; Key.DirectionLeft, Key.DirectionDown -> -step; else -> 0f }
                (by != 0f && !e.isCtrlPressed).also { if (it && e.type == KeyEventType.KeyDown) nudge(by) }
            }
            .focusable(interactionSource = mouse)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                setProgress { set(it.coerceIn(0f, 1f)); true }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)))
        Box(Modifier.fillMaxWidth(shown).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.9f)))
        if (hovered || dragging || focused) Box(Modifier.offset(x = (maxWidth - 14.dp) * shown).size(14.dp).background(Color.White, CircleShape))
    }
}


/** A podcast or a book: it moves by 15 seconds and has a speed, where a song has previous and next. */
internal val NowPlaying.isSpoken get() = kind == ItemKind.EPISODE || uri.startsWith("spotify:episode:") || uri.startsWith("spotify:chapter:")

/** 15 seconds back or forward. */
@Composable
internal fun Skip15(player: Player, forward: Boolean, size: Int) {
    val scope = rememberCoroutineScope()
    Box(contentAlignment = Alignment.Center) {
        PlayerGlyph(if (forward) MoreGlyphs.forward15 else MoreGlyphs.back15, if (forward) "Avancer de 15 secondes" else "Reculer de 15 secondes", size) {
            val st = player.state.value ?: return@PlayerGlyph
            val to = st.positionAt(System.currentTimeMillis()) + if (forward) 15_000 else -15_000
            scope.act { player.seek(to.coerceIn(0, st.item?.durationMs ?: 0)) }
        }
        Text("15", color = Color.White, fontSize = (size * 0.26f).sp, lineHeight = (size * 0.26f).sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = (size * 0.12f).dp))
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
