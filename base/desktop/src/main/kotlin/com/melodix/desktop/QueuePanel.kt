package com.melodix.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.MyspotiApi
import app.myspoti.api.NowPlaying
import java.io.File
import kotlinx.coroutines.delay

/** One id per row, stable while the row stays: the same song can wait twice. */
internal fun queueIds(items: List<NowPlaying>, part: String): List<String> {
    val seen = mutableMapOf<String, Int>()
    return items.map { val id = it.uid?.takeIf(String::isNotBlank) ?: it.uri; val n = seen.merge(id, 1, Int::plus); "$part:$id:$n" }
}

/** What the user queued, then what the playlist or album plays next; each part is put in order on its own. */
@Composable
internal fun QueuePanel(api: MyspotiApi) {
    val queue by api.player.queue.collectAsState()
    val state by api.player.state.collectAsState()
    val nav = LocalNav.current
    val listState = rememberLazyListState()
    // Taken away here, the player reports it a moment later.
    var gone by remember(queue) { mutableStateOf(emptySet<String>()) }
    val parts = listOf(
        QueuePart("q", queue?.queued.orEmpty(), rememberRowDrag(listState)),
        QueuePart("n", queue?.nextUp.orEmpty(), rememberRowDrag(listState)),
    )
    LaunchedEffect(queue) { parts.forEach { it.drag.settle() } }
    if (parts.all { it.items.isEmpty() }) { MessageBox("La file d’attente est vide."); return }

    LazyColumn(Modifier.fillMaxSize(), listState) {
        for (part in parts) {
            val rows = part.ids.zip(part.items).toMap()
            val ids = (part.drag.order ?: part.ids).filter { it in rows && it !in gone }
            if (ids.isEmpty()) continue
            fun move(m: RowMove) {
                val item = rows[m.id] ?: return
                // Before the next row; at the end of the part, after its last one.
                val target = rows[m.before ?: part.ids.last { it != m.id }] ?: return
                nav.scope.act {
                    attempt({ part.drag.settle() }) { api.player.moveInQueue(item, target, after = m.before == null) }
                    // The new queue settles it; a player that says nothing must not leave a wrong order on screen.
                    delay(4_000)
                    part.drag.settle()
                }
            }
            part.drag.rows = ids
            part.drag.onDrop = ::move
            item(key = part.name) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val from = state?.contextName?.takeIf { it.isNotBlank() }
                    Text(if (part.name == "q") "Dans la file d’attente" else if (from != null) "À suivre depuis : $from" else "À suivre", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                    if (part.name == "q") TextButton({ gone = ids.toSet(); nav.scope.act("File d’attente vidée") { attempt({ gone = emptySet() }) { api.player.clearQueue() } } }) { Text("Vider", color = TextSecondary) }
                }
            }
            items(ids, key = { it }) { id ->
                val track = rows.getValue(id)
                Row(
                    Modifier.movable(part.drag, id).fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { nav.scope.act { api.player.skipTo(track) } }.padding(start = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CardImage(track.imageUrl, Modifier.padding(vertical = 6.dp).size(44.dp).clip(RoundedCornerShape(6.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(track.name, color = TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artists.joinToString(", ") { it.name }, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    GlyphButton(MoreGlyphs.close, "Retirer ${track.name} de la file", size = 18) {
                        gone = gone + id
                        nav.scope.act { attempt({ gone = gone - id }) { api.player.removeFromQueue(listOf(track)) } }
                    }
                    if (ids.size > 1) DragHandle(part.drag.handle(id))
                }
            }
        }
    }
}

private class QueuePart(val name: String, val items: List<NowPlaying>, val drag: RowDrag) { val ids = queueIds(items, name) }
