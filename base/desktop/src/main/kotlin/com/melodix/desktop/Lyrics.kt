package com.melodix.desktop

import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Lyrics
import app.myspoti.api.Uri
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun LyricsScreen(api: SpotifyApi, trackUri: Uri, title: String, artist: String, onBack: () -> Unit) {
    var credits by remember(trackUri) { mutableStateOf<String?>(null) }
    var showCredits by remember(trackUri) { mutableStateOf(false) }
    LaunchedEffect(trackUri) {
        runCatching {
            val c = api.extras.credits(trackUri)
            credits = c.roles.joinToString("\n") { r -> "${r.role}: ${r.artists.joinToString(", ") { it.name }}" }
        }
    }
    Column(Modifier.fillMaxSize().padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = BarsRoom)) {
        BackHead(title, artist, onBack) {
            TextButton(onClick = { showCredits = !showCredits }) { Text("Crédits", color = TextSecondary) }
        }
        if (showCredits) credits?.let {
            Text(it, color = TextSecondary, fontSize = 12.sp, modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()))
        }
        LyricsBody(api, trackUri, Modifier.weight(1f).fillMaxWidth())
    }
}

/** The lines of a song; when it is the one playing, the current line is lit, followed, and a click seeks. */
@Composable
internal fun LyricsBody(api: SpotifyApi, trackUri: Uri, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var lyrics by remember(trackUri) { mutableStateOf<Lyrics?>(null) }
    var error by remember(trackUri) { mutableStateOf<String?>(null) }
    val state by api.player.state.collectAsState()
    LaunchedEffect(trackUri) {
        runCatching { lyrics = api.extras.lyrics(trackUri) }.onFailure { error = it.message }
    }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state?.isPaused, state?.item?.uri) {
        nowMs = System.currentTimeMillis()
        while (state?.isPaused == false) { delay(250); nowMs = System.currentTimeMillis() }
    }
    val l = lyrics
    Box(modifier) {
        when {
            error != null && l == null -> MessageBox("Impossible de charger les paroles : $error")
            l == null -> MessageBox("Chargement des paroles…")
            l.lines.isEmpty() -> MessageBox("Pas de paroles pour ce titre.")
            else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val follow = l.synced && state?.item?.uri == trackUri
                val pos = state?.positionAt(nowMs) ?: 0L
                val current = if (follow) l.lines.indexOfLast { it.startMs <= pos } else -1
                val list = rememberLazyListState()
                // shortcut: a manual scroll is taken back at the next line; pause the follow if that annoys.
                LaunchedEffect(trackUri, current) { if (current >= 0) list.animateScrollToItem(current) }
                // The padding is where the followed line comes to rest: a third of the way down.
                LazyColumn(
                    Modifier.fillMaxSize(), state = list,
                    contentPadding = if (follow) PaddingValues(top = maxHeight * 0.3f, bottom = maxHeight * 0.6f) else PaddingValues(),
                ) {
                    itemsIndexed(l.lines) { i, line ->
                        val words = line.words
                        Text(
                            if (i != current || words.isNullOrEmpty()) AnnotatedString(line.text.ifBlank { "♪" })
                            else buildAnnotatedString {
                                words.forEach { w -> withStyle(SpanStyle(Color.White.copy(alpha = if (w.startMs <= pos) 1f else 0.4f))) { append(w.text) } }
                            },
                            color = if (!follow || i == current) Color.White else Color.White.copy(alpha = 0.4f),
                            fontSize = 26.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = follow) { scope.act { api.player.seek(line.startMs) } }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                        )
                    }
                    l.provider?.let { item { Text(it, color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(8.dp)) } }
                }
            }
        }
    }
}
