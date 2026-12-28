package com.melodix.desktop

import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.CoroutineScope
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Album
import app.myspoti.api.Artist
import app.myspoti.api.ArtistPage
import app.myspoti.api.Audiobook
import app.myspoti.api.Episode
import app.myspoti.api.Lyrics
import app.myspoti.api.Playlist
import app.myspoti.api.Show
import app.myspoti.api.TimeRange
import app.myspoti.api.TopContent
import app.myspoti.api.Track
import app.myspoti.api.TrackExtras
import app.myspoti.api.Uri
import app.myspoti.api.UserProfile
import app.myspoti.api.best
import app.myspoti.api.MyspotiApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

@Composable
internal fun ArtistScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit, onOpen: (DesktopRoute) -> Unit) {
    val scope = rememberCoroutineScope()
    var page by remember(uri) { mutableStateOf<ArtistPage?>(null) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var following by remember(uri) { mutableStateOf(false) }
    val likes = LocalNav.current.likes
    val current = currentTrackUri(api)
    LaunchedEffect(uri) {
        runCatching {
            page = api.catalog.artistPage(uri)
            following = runCatching { api.users.isFollowing(listOf(uri)).firstOrNull() == true }.getOrDefault(false)
            likes.fetch(page!!.topTracks.map { it.track })
        }.onFailure { error = it.message ?: "Impossible de charger cet artiste" }
    }
    val pg = page
    when {
        pg == null -> MessageBox(error ?: "Chargement…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(
                    pg.headerImages.best(800)?.url ?: pg.artist.images.best(600)?.url, pg.artist.name, null, pg.biography, onBack,
                    onPlay = { scope.act { api.player.play(uri) } },
                    onShuffle = { scope.launch { playShuffled(api, uri) } },
                    round = true,
                ) {
                    TextButton(onClick = {
                        scope.launch {
                            following = !following
                            runCatching { if (following) api.users.follow(listOf(uri)) else api.users.unfollow(listOf(uri)) }
                        }
                    }) { Text(if (following) "Abonné ✓" else "Suivre", color = if (following) Accent else TextSecondary) }
                }
                SectionTitle("Populaires")
            }
            items(pg.topTracks) { tt ->
                TrackRowFull(tt.track, tt.track.uri == current,
                    onPlay = { scope.act { api.player.play(tt.track.uri) } },
                )
            }
            if (pg.popularReleases.isNotEmpty()) {
                item { SectionTitle("Sorties") }
                items(pg.popularReleases) { album ->
                    MediaRow(album.images.best(200)?.url, album.name, listOfNotNull(frKind(album.type.uppercase()), album.releaseDate).joinToString(" · "), { onOpen(DesktopRoute.AlbumDetail(album.uri)) })
                }
            }
            if (pg.related.isNotEmpty()) {
                item { SectionTitle("Les fans aiment aussi") }
                items(pg.related) { artist -> ArtistRow(artist) { onOpen(DesktopRoute.ArtistDetail(artist.uri)) } }
            }
        }
    }
}
