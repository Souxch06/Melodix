package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.clickable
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
        // The same length of time just before, for the change since then.
        val delta = remember(all, days) {
            if (days == 0) return@remember null
            val since = now - days * DAY
            val before = statsOf(all.filter { it.atMs < since }, since - days * DAY).minutes
            if (before > 0) (stats.minutes - before) * 100 / before else null
        }
        Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${stats.minutes}", color = TextPrimary, fontSize = 60.sp, fontWeight = FontWeight.ExtraBold)
                Text(" minutes", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))
            }
            Text("${stats.count} écoute${if (stats.count > 1) "s" else ""} · $streak jour${if (streak > 1) "s" else ""} de suite", color = TextSecondary, fontSize = 14.sp)
            delta?.let { Text("${if (it > 0) "+" else ""}$it % par rapport à la période précédente", color = Accent, fontSize = 13.sp) }
        }
        Weeks(all)
        stats.artists.firstOrNull()?.let { first ->
            // The play button plays the song of this artist heard the most here.
            val song = remember(all, first.name) {
                all.filter { first.name in it.artists && it.uri.startsWith("spotify:track:") }.groupingBy { it.uri }.eachCount().maxByOrNull { it.value }?.key
            }
            TopArtist(first, first.count * 100 / stats.count, song?.let { uri -> { nav.scope.act { nav.api.player.play(uri) } } }) { openArtist(nav, first) }
            ArtistRounds(stats.artists.drop(1).take(4)) { openArtist(nav, it) }
            Ranking("Et aussi", stats.artists.drop(5), round = true, from = 5) { openArtist(nav, it) }
        }
        Ranking("Titres les plus écoutés", stats.songs) { r -> if (r.uri.startsWith("spotify:track:")) nav.scope.act { nav.api.player.play(r.uri) } }
        Ranking("Albums les plus écoutés", stats.albums) { r -> if (r.uri.startsWith("spotify:album:")) nav.open(DesktopRoute.AlbumDetail(r.uri)) }
        Box(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
            val period = when (days) { 7 -> "7 jours"; 30 -> "30 jours"; else -> "Depuis le début" }
            Chip("Partager mon récap", true) {
                nav.scope.act("Image enregistrée dans Images\\Melodix") {
                    showInExplorer(saveLyricsImage(recapImage(period, stats.artists.take(5).map { it.name }, stats.songs.take(5).map { it.name }), "Récap"))
                }
            }
        }
    }
}

private fun openArtist(nav: Nav, r: Ranked) { if (r.uri.startsWith("spotify:artist:")) nav.open(DesktopRoute.ArtistDetail(r.uri)) }

/** The number one artist across a card, as the phone's recap shows it. */
@Composable
private fun TopArtist(r: Ranked, percent: Int, onPlay: (() -> Unit)?, onClick: () -> Unit) {
    SectionTitle("Ton artiste n°1")
    Column(Modifier.padding(horizontal = Gutter).widthIn(max = 720.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel).clickable(onClick = onClick)) {
        CardImage(r.cover, Modifier.fillMaxWidth().height(220.dp))
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(r.name, color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2)
                Text("${r.count} écoute${if (r.count > 1) "s" else ""} · $percent % de tes écoutes", color = TextSecondary, fontSize = 13.sp)
            }
            if (onPlay != null) RoundButton(Glyphs.play, "Lire", true, onPlay)
        }
    }
}

@Composable
private fun ArtistRounds(list: List<Ranked>, onClick: (Ranked) -> Unit) {
    Row(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp).widthIn(max = 720.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for (i in 0..3) {
            val r = list.getOrNull(i)
            if (r == null) { Spacer(Modifier.weight(1f)); continue }
            Column(Modifier.weight(1f).clickable { onClick(r) }, horizontalAlignment = Alignment.CenterHorizontally) {
                CardImage(r.cover, Modifier.widthIn(max = 120.dp).fillMaxWidth().aspectRatio(1f).clip(CircleShape))
                Text("${i + 2}. ${r.name}", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                Text("${r.count} écoute${if (r.count > 1) "s" else ""}", color = TextSecondary, fontSize = 12.sp)
            }
        }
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

/** Ranked rows with a bar: each one's plays against the first one's. */
@Composable
private fun Ranking(title: String, list: List<Ranked>, round: Boolean = false, from: Int = 0, onClick: (Ranked) -> Unit) {
    if (list.isEmpty()) return
    SectionTitle(title)
    val most = list.maxOf { it.count }.coerceAtLeast(1)
    Column(Modifier.widthIn(max = 720.dp)) {
        list.forEachIndexed { i, r ->
            MediaRow(r.cover, "${from + i + 1}. ${r.name}", r.subtitle, { onClick(r) }, round = round) {
                Column(Modifier.width(150.dp), horizontalAlignment = Alignment.End) {
                    Text("${r.count} écoute${if (r.count > 1) "s" else ""} · ${r.minutes} min", color = TextSecondary, fontSize = 13.sp)
                    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).background(TextSecondary.copy(alpha = 0.2f))) {
                        Box(Modifier.fillMaxWidth(r.count.toFloat() / most).height(3.dp).background(Accent))
                    }
                }
            }
        }
    }
}
