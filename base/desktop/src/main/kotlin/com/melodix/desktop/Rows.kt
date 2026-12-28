package com.melodix.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Album
import app.myspoti.api.Artist
import app.myspoti.api.Playlist
import app.myspoti.api.Track
import app.myspoti.api.best


@Composable
internal fun SectionTitle(text: String) {
    Text(text, color = TextPrimary, fontSize = 18.sp, modifier = Modifier.padding(vertical = 10.dp))
}


@Composable
internal fun TrackRow(track: Track, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardImage(track.album?.images?.best(200)?.url, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(track.name, color = TextPrimary, fontSize = 15.sp, maxLines = 1)
            Text(track.artists.joinToString(", ") { it.name }, color = TextSecondary, fontSize = 12.sp, maxLines = 1)
        }
        Text(formatMs(track.durationMs), color = TextSecondary, fontSize = 12.sp)
    }
}


@Composable
internal fun AlbumRow(album: Album, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardImage(album.images.best(200)?.url, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(album.name, color = TextPrimary, fontSize = 15.sp, maxLines = 1)
            Text(album.artists.joinToString(", ") { it.name }, color = TextSecondary, fontSize = 12.sp, maxLines = 1)
        }
    }
}


@Composable
internal fun PlaylistRow(playlist: Playlist, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardImage(playlist.images.best(200)?.url, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(playlist.name, color = TextPrimary, fontSize = 15.sp, maxLines = 1)
            Text("Playlist", color = TextSecondary, fontSize = 12.sp)
        }
    }
}


@Composable
internal fun ArtistRow(artist: Artist, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onClick() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardImage(artist.images.best(200)?.url, Modifier.size(48.dp).clip(CircleShape))
        Spacer(Modifier.width(14.dp))
        Text(artist.name, color = TextPrimary, fontSize = 15.sp, maxLines = 1)
    }
}


@Composable
internal fun MessageBox(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = TextSecondary, fontSize = 15.sp)
    }
}


internal fun formatMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0) / 1000).toInt()
    val m = totalSec / 60
    val s = totalSec % 60
    return "%d:%02d".format(m, s)
}
