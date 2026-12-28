package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/** A row moved by hand, as Spotify takes it: [id] goes just before [before] (null: to the end). */
internal data class RowMove(val id: String, val before: String?)

/** What a drag did to [moved], from the order before it and after it; null when it is back where it was. */
internal fun rowMove(before: List<String>, after: List<String>, moved: String): RowMove? {
    val at = after.indexOf(moved)
    if (at < 0 || moved !in before) return null
    val next = after.getOrNull(at + 1)
    return if (next == before.getOrNull(before.indexOf(moved) + 1)) null else RowMove(moved, next)
}

/** [ids] with [id] one place up ([by] -1) or down (1); null at the end of the list. */
internal fun rowStep(ids: List<String>, id: String, by: Int): RowMove? {
    val at = ids.indexOf(id)
    if (at < 0 || at + by !in ids.indices) return null
    return RowMove(id, ids.getOrNull(if (by < 0) at - 1 else at + 2))
}

/** [ids] once [move] is made; unchanged when a row it names is gone. */
internal fun moved(ids: List<String>, move: RowMove): List<String> {
    val rest = ids - move.id
    val to = if (move.before == null) rest.size else rest.indexOf(move.before)
    return if (to < 0 || rest.size == ids.size) ids else rest.subList(0, to) + move.id + rest.subList(to, rest.size)
}

/**
 * The row being moved in a list, after PlaylistReorder.kt of the Android app: [order] is what the list
 * shows meanwhile, and until [settle] once dropped. The rows' ids are their keys in the lazy list.
 */
internal class RowDrag(private val list: LazyListState) {
    var order by mutableStateOf<List<String>?>(null)
        private set
    var held by mutableStateOf<String?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    private var start = emptyList<String>()
    private var travel = 0f

    /** Set at every composition: the rows shown now, and what a drop does. */
    var rows: List<String> = emptyList()
    var onDrop: (RowMove) -> Unit = {}

    /** The held row takes the place of the one its middle is over. */
    private fun follow() {
        val id = held ?: return
        val current = order ?: return
        val info = list.layoutInfo.visibleItemsInfo
        val item = info.firstOrNull { it.key == id } ?: return
        val middle = item.offset + offset + item.size / 2f
        val target = info.firstOrNull { it.key != id && it.key in current && middle.toInt() in it.offset until it.offset + it.size } ?: return
        // The list keeps its place by its first row: held still when that row changes.
        if (list.firstVisibleItemIndex == item.index || list.firstVisibleItemIndex == target.index)
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        val to = current.indexOf(target.key)
        order = (current - id).let { it.subList(0, to) + id + it.subList(to, it.size) }
        offset += item.offset - target.offset
    }

    private fun drop() {
        val id = held ?: return
        held = null
        offset = 0f
        val move = order?.let { rowMove(start, it, id) }
        if (move == null) order = null else onDrop(move)
    }

    /** The screen has its new rows (or the old ones back): they are shown, unless a row is held. */
    fun settle() { if (held == null) order = null }

    fun handle(id: String): Modifier = Modifier.pointerInput(this, id) {
        try {
            detectDragGestures(
                onDragStart = { start = rows; order = rows; offset = 0f; travel = 0f; held = id },
                onDragEnd = ::drop,
                onDragCancel = { held = null; order = null },
            ) { change, amount -> change.consume(); offset += amount.y; travel += amount.y; follow() }
        } finally {
            if (held == id) { held = null; order = null }
        }
    }

    /** Near an edge the list runs by itself while a row is held. */
    suspend fun autoScroll(edge: Float) {
        while (held != null) {
            val info = list.layoutInfo
            info.visibleItemsInfo.firstOrNull { it.key == held }?.let { item ->
                val top = item.offset + offset
                // Only toward where the mouse went: a row taken near an edge must not run off at once.
                val pace = when {
                    travel > edge / 2 && top + item.size > info.viewportEndOffset - info.afterContentPadding - edge -> 14f
                    travel < -edge / 2 && top < info.viewportStartOffset + edge -> -14f
                    else -> 0f
                }
                if (pace != 0f) { offset += list.scrollBy(pace); follow() }
            }
            withFrameNanos { }
        }
    }
}

@Composable
internal fun rememberRowDrag(list: LazyListState): RowDrag {
    val drag = remember(list) { RowDrag(list) }
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    LaunchedEffect(drag, drag.held) { drag.autoScroll(edge) }
    return drag
}

/** The held row rides over the others. The same modifiers held or not, so the handle's gesture is never rebuilt. */
internal fun Modifier.movable(drag: RowDrag, id: String): Modifier = zIndex(if (drag.held == id) 1f else 0f)
    .graphicsLayer { translationY = if (drag.held == id) drag.offset else 0f }
    .background(if (drag.held == id) Panel2 else Color.Transparent, RoundedCornerShape(12.dp))

@Composable
internal fun DragHandle(modifier: Modifier) {
    Image(MoreGlyphs.handle, "Faites glisser pour déplacer", modifier.padding(8.dp).size(20.dp), colorFilter = ColorFilter.tint(TextSecondary))
}
