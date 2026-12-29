package com.music.spotui.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.ui.immersive.pages.Placed
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone

private val Card = RoundedCornerShape(8.dp)

/** The number one artist: its picture across the card, then its name and, when there is something to play, a play button. */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun ClassicTopArtist(artist: Placed, onPlay: (() -> Unit)? = null) {
    Text(stringResource(R.string.recap_top_artist), color = AppText, fontSize = 20.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(16.dp, 18.dp, 16.dp, 8.dp))
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(Card).background(tone(0xFF181818)).clickable(onClick = artist.onClick)) {
        GlideImage(model = artist.image, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(170.dp).background(tone(0xFF2A2A2A)))
        Row(Modifier.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(artist.name, color = AppText, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (artist.detail.isNotBlank()) Text(artist.detail, color = AppMuted, fontSize = 13.sp)
            }
            if (onPlay != null) Box(Modifier.padding(start = 12.dp).size(48.dp).clip(CircleShape).background(AppAccent).clickable(onClick = onPlay),
                contentAlignment = Alignment.Center) { Icon(Icons.Rounded.PlayArrow, stringResource(R.string.recap_play), tint = Color.Black) }
        }
    }
}

/** The second to the fifth artist, as rounds. */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun ClassicArtistRounds(artists: List<Placed>) {
    Row(Modifier.padding(16.dp, 16.dp, 16.dp, 0.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (i in 0..3) {
            val a = artists.getOrNull(i)
            if (a == null) { Spacer(Modifier.weight(1f)); continue }
            Column(Modifier.weight(1f).clickable(onClick = a.onClick), horizontalAlignment = Alignment.CenterHorizontally) {
                GlideImage(model = a.image, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape).background(tone(0xFF2A2A2A)))
                Text("${i + 2}. ${a.name}", color = AppText, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                if (a.detail.isNotBlank()) Text(a.detail, color = AppMuted, fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 1)
            }
        }
    }
}

/** A ranked title; [share] (0..1 of the first one's plays) draws the bar, only where plays are counted. */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun ClassicRankedRow(rank: Int, track: Placed, plays: String? = null, share: Float? = null) {
    Row(Modifier.fillMaxWidth().clickable(onClick = track.onClick).padding(16.dp, 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$rank", color = AppMuted, fontSize = 15.sp, modifier = Modifier.width(30.dp))
        GlideImage(model = track.image, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(4.dp)).background(tone(0xFF2A2A2A)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(track.name, color = AppText, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.detail, color = AppMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (share != null) Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).clip(Card).background(AppText.copy(alpha = 0.12f))) {
                Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(3.dp).background(AppAccent))
            }
        }
        if (plays != null) Text(plays, color = AppMuted, fontSize = 12.sp, textAlign = TextAlign.End)
    }
}

@Composable
internal fun RecapShareButton(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(top = 20.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.recap_share), color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(CircleShape).background(AppAccent).clickable(onClick = onClick).padding(horizontal = 36.dp, vertical = 14.dp))
    }
}
