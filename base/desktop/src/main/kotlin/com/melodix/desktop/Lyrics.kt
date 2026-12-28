package com.melodix.desktop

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
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

@Composable
internal fun LyricsScreen(api: SpotifyApi, trackUri: Uri, title: String, artist: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var lyrics by remember(trackUri) { mutableStateOf<Lyrics?>(null) }
    var error by remember(trackUri) { mutableStateOf<String?>(null) }
    var credits by remember(trackUri) { mutableStateOf<String?>(null) }
    var showCredits by remember(trackUri) { mutableStateOf(false) }
    val state by api.player.state.collectAsState()
    LaunchedEffect(trackUri) {
        runCatching { lyrics = api.extras.lyrics(trackUri) }.onFailure { error = it.message }
        runCatching {
            val c = api.extras.credits(trackUri)
            credits = c.roles.joinToString("\n") { r -> "${r.role}: ${r.artists.joinToString(", ") { it.name }}" }
        }
    }
    // Auto-scroll-ish highlight: current line from the player position.
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state?.isPaused, state?.item?.uri) {
        while (state != null && !state!!.isPaused && state!!.item != null) { nowMs = System.currentTimeMillis(); delay(400) }
    }
    val l = lyrics
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        BackHead(title, artist, onBack) {
            TextButton(onClick = { showCredits = !showCredits }) { Text("Crédits", color = TextSecondary) }
        }
        when {
            error != null && l == null -> MessageBox("Impossible de charger les paroles : $error")
            l == null -> MessageBox("Chargement des paroles…")
            l.lines.isEmpty() -> MessageBox("Pas de paroles pour ce titre.")
            else -> {
                val pos = state?.positionAt(nowMs) ?: 0L
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        Text(if (l.synced) "Paroles synchronisées" else "Paroles", color = TextSecondary, fontSize = 12.sp)
                        l.provider?.let { Text(it, color = TextSecondary, fontSize = 12.sp) }
                        if (showCredits && credits != null) Text(credits!!, color = TextSecondary, fontSize = 12.sp)
                    }
                    items(l.lines) { line ->
                        val active = l.synced && pos >= line.startMs && (line.endMs?.let { pos < it } ?: true)
                        Text(
                            line.text.ifBlank { "♪" },
                            color = if (active) Accent else TextPrimary,
                            fontSize = if (active) 20.sp else 16.sp,
                            modifier = Modifier.fillMaxWidth().clickable {
                                scope.launch { runCatching { api.player.seek(line.startMs) } }
                            }.padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

// Referenced so the compiler keeps TrackExtras visible to the details above.
