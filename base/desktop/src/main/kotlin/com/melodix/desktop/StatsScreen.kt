package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.format.DateTimeFormatter

private const val DAY = 86_400_000L

/** What was heard on this PC. [all] is read again by the caller when the history changes. */
@Composable
internal fun StatsBody(all: List<Listen>) {
    val nav = LocalNav.current
    var days by remember { mutableStateOf(30) }
    val now = remember(all) { System.currentTimeMillis() }
    val stats = remember(all, days) { statsOf(all, if (days == 0) 0 else now - days * DAY) }
    Column {
        Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((d, label) in listOf(7 to "7 jours", 30 to "30 jours", 0 to "Depuis le début")) Chip(label, days == d) { days = d }
        }
        if (stats.count == 0) {
            Text("Écoutez un peu : vos titres et artistes préférés apparaîtront ici.", color = TextSecondary, fontSize = 15.sp, modifier = Modifier.padding(horizontal = Gutter, vertical = 16.dp))
            return@Column
        }
        val streak = remember(all) { streakDays(all) }
        Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp).widthIn(max = 720.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(if (stats.minutes < 60) "${stats.minutes} min" else "${stats.minutes / 60} h ${"%02d".format(stats.minutes % 60)}", "d’écoute", Modifier.weight(1f))
            Tile("${stats.count}", if (stats.count > 1) "écoutes" else "écoute", Modifier.weight(1f))
            Tile("$streak", if (streak > 1) "jours de suite" else "jour de suite", Modifier.weight(1f))
        }
        Weeks(all)
        Ranking("Titres les plus écoutés", stats.songs) { r -> if (r.uri.startsWith("spotify:track:")) nav.scope.act { nav.api.player.play(r.uri) } }
        Ranking("Artistes les plus écoutés", stats.artists, round = true) { r -> if (r.uri.startsWith("spotify:artist:")) nav.open(DesktopRoute.ArtistDetail(r.uri)) }
        Ranking("Albums les plus écoutés", stats.albums) { r -> if (r.uri.startsWith("spotify:album:")) nav.open(DesktopRoute.AlbumDetail(r.uri)) }
    }
}

@Composable
private fun Tile(value: String, label: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(Panel).padding(16.dp)) {
        Text(value, color = Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, color = TextSecondary, fontSize = 13.sp, maxLines = 1)
    }
}

/** The phone's "Minutes par semaine", the current week last and lit. */
@Composable
private fun Weeks(all: List<Listen>) {
    val weeks = remember(all) { weeklyMinutes(all) }
    val max = weeks.maxOf { it.second }.coerceAtLeast(1)
    val day = remember { DateTimeFormatter.ofPattern("d MMM", java.util.Locale.FRENCH) }
    SectionTitle("Minutes par semaine")
    Row(Modifier.padding(horizontal = Gutter).widthIn(max = 720.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        weeks.forEachIndexed { i, (start, minutes) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (minutes > 0) "$minutes" else "", color = TextSecondary, fontSize = 11.sp)
                Box(Modifier.fillMaxWidth().height((96f * minutes / max).coerceAtLeast(3f).dp).clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp)).background(if (i == weeks.lastIndex) Accent else TextSecondary.copy(alpha = 0.35f)))
                Text(day.format(start), color = TextSecondary, fontSize = 11.sp, maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun Ranking(title: String, list: List<Ranked>, round: Boolean = false, onClick: (Ranked) -> Unit) {
    if (list.isEmpty()) return
    SectionTitle(title)
    list.forEachIndexed { i, r ->
        MediaRow(r.cover, "${i + 1}. ${r.name}", r.subtitle, { onClick(r) }, round = round) {
            Text("${r.count} écoute${if (r.count > 1) "s" else ""} · ${r.minutes} min", color = TextSecondary, fontSize = 13.sp)
        }
    }
}
