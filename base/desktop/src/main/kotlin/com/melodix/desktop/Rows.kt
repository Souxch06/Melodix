package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.myspoti.api.Page
import app.myspoti.api.Uri
import app.myspoti.spotify.SpotifyApi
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


internal val Gutter = 20.dp


@Composable
internal fun PageTitle(text: String) {
    Text(text, color = TextPrimary, fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 2, modifier = Modifier.padding(horizontal = Gutter, vertical = 8.dp))
}


@Composable
internal fun SectionTitle(text: String) {
    Text(text, color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = Gutter, vertical = 12.dp))
}


@Composable
internal fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label, color = if (selected) Color.Black else TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(CircleShape).background(if (selected) Accent else Panel2)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}


@Composable
internal fun RoundButton(glyph: ImageVector, label: String, filled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(56.dp).clip(CircleShape).background(if (filled) Accent else Panel2).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Image(glyph, label, Modifier.size(28.dp), colorFilter = ColorFilter.tint(if (filled) Color.Black else TextPrimary)) }
}


/** Hands every page of a long list to [onPage] as soon as it arrives. */
internal suspend fun <T> loadPages(fetch: suspend (offset: Int) -> Page<T>, onPage: suspend (List<T>) -> Unit) {
    var offset = 0
    while (true) {
        val page = fetch(offset)
        onPage(page.items)
        val next = page.nextOffset ?: return
        if (next <= offset) return
        offset = next
    }
}


/** The uri of the loaded track, so its row can be highlighted. */
@Composable
internal fun currentTrackUri(api: SpotifyApi): Uri? {
    val state by api.player.state.collectAsState()
    return state?.item?.uri
}


/** The airy row every list shares; [playing] lights it in the accent colour. */
@Composable
internal fun MediaRow(
    imageUrl: String?,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    round: Boolean = false,
    playing: Boolean = false,
    number: Int? = null,
    cover: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (playing) Accent.copy(alpha = 0.12f) else Color.Transparent)
            .clickable { onClick() }.padding(horizontal = Gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            cover != null -> cover()
            number != null -> Box(Modifier.width(32.dp).height(52.dp), contentAlignment = Alignment.Center) {
                Text("$number", color = if (playing) Accent else TextSecondary, fontSize = 15.sp)
            }
            else -> CardImage(imageUrl, Modifier.size(52.dp).clip(if (round) CircleShape else RoundedCornerShape(8.dp)))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (playing) Accent else TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
    }
}


@Composable
internal fun TrackRow(track: Track, playing: Boolean = false, onClick: () -> Unit) {
    MediaRow(track.album?.images?.best(200)?.url, track.name, track.artists.joinToString(", ") { it.name }, onClick, playing = playing) {
        Text(formatMs(track.durationMs), color = TextSecondary, fontSize = 12.sp)
    }
}


@Composable
internal fun AlbumRow(album: Album, onClick: () -> Unit) =
    MediaRow(album.images.best(200)?.url, album.name, album.artists.joinToString(", ") { it.name }, onClick)


@Composable
internal fun PlaylistRow(playlist: Playlist, onClick: () -> Unit) =
    MediaRow(playlist.images.best(200)?.url, playlist.name, "Playlist", onClick)


@Composable
internal fun ArtistRow(artist: Artist, onClick: () -> Unit) =
    MediaRow(artist.images.best(200)?.url, artist.name, null, onClick, round = true)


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
