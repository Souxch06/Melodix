package com.music.spotui.ui.immersive.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.components.ImmersiveCover
import com.music.spotui.ui.immersive.components.immersiveClickable

/** One place of a ranking: its name, a second line, its picture and what a tap does. */
internal data class Placed(val name: String, val detail: String, val image: String?, val onClick: () -> Unit = {})

/** The first three on a podium (second, first, third), then the fourth and fifth as cards. */
@Composable
internal fun StatsPodium(places: List<Placed>, accent: Color = Immersive.Accent) {
    Column(Modifier.padding(horizontal = Immersive.Gutter)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            for (i in listOf(1, 0, 2)) {
                val p = places.getOrNull(i)
                if (p == null) { Spacer(Modifier.weight(1f)); continue }
                val first = i == 0
                Column(Modifier.weight(1f).immersiveClickable(onClick = p.onClick), horizontalAlignment = Alignment.CenterHorizontally) {
                    ImmersiveCover(
                        p.image,
                        Modifier.fillMaxWidth(if (first) 0.92f else 0.74f).aspectRatio(1f)
                            .border(3.dp, if (first) accent else Immersive.Text.copy(alpha = 0.18f), CircleShape),
                        CircleShape,
                    )
                    Text(p.name, style = Immersive.Caption.copy(color = Immersive.Text, fontWeight = FontWeight.Bold),
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))
                    val top = if (first) accent else Immersive.Text.copy(alpha = 0.20f)
                    Box(
                        Modifier.fillMaxWidth().height(listOf(92.dp, 68.dp, 52.dp)[i])
                            .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                            .background(Brush.verticalGradient(listOf(top, top.copy(alpha = 0.06f)))),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Text("${i + 1}", style = Immersive.LargeTitle.copy(color = if (first) Color.Black else Immersive.Text, fontSize = 30.sp),
                            modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
        for (i in 3..4) {
            val p = places.getOrNull(i) ?: break
            Row(
                Modifier.padding(top = 8.dp).fillMaxWidth().clip(Immersive.Card).background(Immersive.Raised)
                    .immersiveClickable(onClick = p.onClick).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${i + 1}", style = Immersive.BodyStrong.copy(color = Immersive.TextSecondary), modifier = Modifier.width(24.dp))
                ImmersiveCover(p.image, Modifier.size(40.dp), CircleShape)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(p.name, style = Immersive.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (p.detail.isNotBlank()) Text(p.detail, style = Immersive.Caption, maxLines = 1)
                }
            }
        }
    }
}

/** The number one title, put forward: large cover and, when it can be played, a play button. */
@Composable
internal fun StatsTopTrack(track: Placed, playable: Boolean, accent: Color = Immersive.Accent) {
    Row(
        Modifier.padding(horizontal = Immersive.Gutter, vertical = 6.dp).fillMaxWidth().clip(Immersive.Card)
            .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.28f), Immersive.Raised)))
            .immersiveClickable(onClick = track.onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ImmersiveCover(track.image, Modifier.size(84.dp), Immersive.CoverMedium)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(track.name, style = Immersive.Headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(track.detail, style = Immersive.Subhead, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (playable) Box(Modifier.size(42.dp).clip(CircleShape).background(accent), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black)
        }
    }
}
