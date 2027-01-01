package com.melodix.desktop

import androidx.compose.ui.draw.blur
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Lyrics
import app.myspoti.api.Uri
import app.myspoti.api.MyspotiApi
import kotlinx.coroutines.delay

@Composable
internal fun LyricsScreen(api: MyspotiApi, trackUri: Uri, title: String, artist: String, onBack: () -> Unit) {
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

internal var lyricsSize by pref("lyrics.size", 26)
internal var lyricsCentered by pref("lyrics.centered", false)

/** The lines of a song; when it is the one playing, the current line is lit, followed, and a click seeks. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LyricsBody(api: MyspotiApi, trackUri: Uri, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var lyrics by remember(trackUri) { mutableStateOf<Lyrics?>(null) }
    var about by remember(trackUri) { mutableStateOf<Pair<String, String>?>(null) }
    var status by remember(trackUri) { mutableStateOf("Chargement des paroles…") }
    var translated by remember(trackUri) { mutableStateOf<List<String>?>(null) }
    var showTranslation by remember(trackUri) { mutableStateOf(false) }
    // This song's own shift, in ms: its words come that much later.
    val offset = remember(trackUri) { object { var ms by pref("lyrics.offset.$trackUri", 0) } }
    val state by api.player.state.collectAsState()
    LaunchedEffect(trackUri, lrclibOn, lrclibFirst) {
        lyrics = null; translated = null; showTranslation = false
        status = "Chargement des paroles…"
        try {
            val track = state?.item?.takeIf { it.uri == trackUri }?.asTrack() ?: api.catalog.track(trackUri)
            about = track.name to track.artists.joinToString(", ") { it.name }
            lyrics = findLyrics(api, track)
            status = "Pas de paroles pour ce titre."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Impossible de charger les paroles."
        }
    }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state?.isPaused, state?.item?.uri) {
        nowMs = System.currentTimeMillis()
        while (state?.isPaused == false) { delay(100); nowMs = System.currentTimeMillis() }
    }
    val l = lyrics
    if (l == null) { Box(modifier) { MessageBox(status) }; return }
    val follow = l.synced && state?.item?.uri == trackUri
    val clipboard = LocalClipboardManager.current
    Column(modifier) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButtonSmall("Copier") { clipboard.setText(AnnotatedString(l.lines.joinToString("\n") { it.text })); notice = "Paroles copiées" }
            about?.let { (title, artist) ->
                TextButtonSmall("Image") {
                    val at = if (l.synced) l.lines.indexOfLast { it.startMs <= (state?.positionAt(System.currentTimeMillis()) ?: 0L) - offset.ms } else 0
                    scope.act("Image enregistrée dans Images\\Melodix") { showInExplorer(saveLyricsImage(lyricsImage(quoted(l.lines.map { it.text }, at), title, artist), title)) }
                }
            }
            TextButtonSmall(if (showTranslation) "Masquer la traduction" else "Traduire (Google)") {
                if (showTranslation || translated != null) showTranslation = !showTranslation
                else scope.act {
                    val target = java.util.Locale.getDefault().language
                    translated = translate(l.lines.map { it.text }, target)
                    if (translated == null) notice = "Impossible de traduire ces paroles." else showTranslation = true
                }
            }
            if (follow) {
                fun shift(by: Int) { offset.ms = (offset.ms + by).coerceIn(-5_000, 5_000) }
                Spacer(Modifier.width(12.dp))
                TextButtonSmall("−") { shift(-250) }
                Text("Décalage ${"%+.2f".format(offset.ms / 1000f)} s", color = TextSecondary, fontSize = 12.sp, maxLines = 1,
                    modifier = Modifier.clickable { offset.ms = 0 }.semantics { contentDescription = "Remettre le décalage à zéro" })
                TextButtonSmall("+") { shift(250) }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val pos = (state?.positionAt(nowMs) ?: 0L) - offset.ms
            val current = if (follow) l.lines.indexOfLast { it.startMs <= pos } else -1
            val list = rememberLazyListState()
            var scrolledAt by remember(trackUri) { mutableStateOf(0L) }
            // Scrolled by hand, the list is left alone for four seconds.
            LaunchedEffect(trackUri, current, scrolledAt) {
                delay((scrolledAt + 4_000 - System.currentTimeMillis()).coerceAtLeast(0))
                if (followLyrics && current >= 0) { if (reduceMotion) list.scrollToItem(current) else list.animateScrollToItem(current) }
            }
            // The padding is where the followed line comes to rest: a third of the way down.
            LazyColumn(
                Modifier.fillMaxSize().onPointerEvent(PointerEventType.Scroll, PointerEventPass.Initial) { scrolledAt = System.currentTimeMillis() }, state = list,
                contentPadding = if (follow) PaddingValues(top = maxHeight * 0.3f, bottom = maxHeight * 0.6f) else PaddingValues(),
            ) {
                itemsIndexed(l.lines) { i, line ->
                    val words = line.words
                    val align = if (lyricsCentered) TextAlign.Center else TextAlign.Start
                    val color = if (!follow || i == current) Color.White else Color.White.copy(alpha = 0.4f)
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = follow && tapLineToPlay) { scrolledAt = 0; scope.act { api.player.seek((line.startMs + offset.ms).coerceAtLeast(0)) } }
                            .padding(horizontal = 8.dp, vertical = lyricsSpacing.dp)
                            .then(if (blurOtherLines && follow && i != current) Modifier.blur(2.dp) else Modifier),
                    ) {
                        Text(
                            if (i != current || words.isNullOrEmpty()) AnnotatedString(line.text.ifBlank { "♪" })
                            else buildAnnotatedString {
                                words.forEach { w -> withStyle(SpanStyle(Color.White.copy(alpha = if (w.startMs <= pos) 1f else 0.4f))) { append(w.text) } }
                            },
                            color = color, fontSize = lyricsSize.sp, lineHeight = (lyricsSize * 1.27f).sp, fontWeight = FontWeight.Bold, textAlign = align, modifier = Modifier.fillMaxWidth(),
                        )
                        translated?.getOrNull(i)?.takeIf { showTranslation && it.isNotBlank() && !it.equals(line.text, true) }?.let {
                            Text(it, color = color, fontSize = (lyricsSize * 0.62f).sp, lineHeight = (lyricsSize * 0.85f).sp, textAlign = align, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                item { Text("Paroles : ${l.provider ?: "Spotify"}", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(8.dp)) }
            }
        }
    }
}
