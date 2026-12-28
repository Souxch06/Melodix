package com.melodix.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.MyspotiApi
import app.myspoti.api.PlayerState
import app.myspoti.api.Track
import app.myspoti.api.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

// ── Hidden songs ("Pas intéressé"): dimmed in the lists, passed over when they come up ──

internal data class Hidden(val uri: Uri, val name: String, val artist: String)

private var hiddenText by pref("hidden.songs", "")

internal fun hiddenSongs(): List<Hidden> = hiddenText.lineSequence().mapNotNull { line ->
    line.split('\t').takeIf { it.size == 3 }?.let { Hidden(it[0], it[1], it[2]) }
}.toList()

internal fun isHidden(uri: Uri) = hiddenSongs().any { it.uri == uri }

internal fun setHidden(track: Hidden, hidden: Boolean) {
    fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')
    val rest = hiddenSongs().filterNot { it.uri == track.uri }
    val all = if (hidden) listOf(track) + rest else rest
    hiddenText = all.joinToString("\n") { "${it.uri}\t${clean(it.name)}\t${clean(it.artist)}" }
}

internal fun Track.asHidden() = Hidden(uri, name, artists.joinToString(", ") { it.name })

/** The hidden song the user tapped on purpose: it plays. */
internal var playAnyway: Uri? = null

@Composable
internal fun HiddenPage(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackHead("Titres masqués", "Ils sont passés automatiquement", onBack)
        val songs = hiddenSongs()
        if (songs.isEmpty()) MessageBox("Aucun titre masqué.")
        else LazyColumn(contentPadding = PagePadding) {
            items(songs, key = { it.uri }) { s -> MediaRow(null, s.name, s.artist, {}) { TextButton({ setHidden(s, false) }) { Text("Afficher à nouveau", color = Accent) } } }
        }
    }
}

// ── A-B loop ──

internal object AbLoop {
    var track: Uri? by mutableStateOf(null)
    var from by mutableStateOf(0L)
    var to: Long? by mutableStateOf(null)

    fun start(uri: Uri, at: Long) { track = uri; from = at; to = null }
    fun end(at: Long) = if (at > from + 1_000) { to = at; true } else false
    fun stop() { track = null; to = null }

    /** Where to jump back to when [position] has passed B; null to let the song go on. */
    fun jump(uri: Uri, position: Long): Long? = to?.let { b -> from.takeIf { uri == track && position >= b } }
}

// ── What runs beside the player ──

internal var skipSponsors by pref("sponsor.skip", false)

/** Passes over hidden songs, loops A to B, and jumps a podcast's sponsor breaks. */
@Composable
internal fun PlaybackExtras(api: MyspotiApi) {
    val state by api.player.state.collectAsState()
    val uri = state?.item?.uri
    LaunchedEffect(uri) {
        if (uri == null) return@LaunchedEffect
        if (AbLoop.track != null && AbLoop.track != uri) AbLoop.stop()
        if (isHidden(uri) && playAnyway != uri) runCatching { api.player.next() }
        if (playAnyway != uri) playAnyway = null
    }
    LaunchedEffect(uri, AbLoop.to) {
        while (uri != null && AbLoop.to != null) {
            val s = api.player.state.value
            val back = s?.let { AbLoop.jump(uri, it.positionAt(System.currentTimeMillis())) }
            if (back != null) { runCatching { api.player.seek(back) }; delay(700) }
            delay(200)
        }
    }
    LaunchedEffect(uri, skipSponsors) {
        if (!skipSponsors || uri?.startsWith("spotify:episode:") != true) return@LaunchedEffect
        val found = sponsorSegments(uri.substringAfterLast(':')) ?: return@LaunchedEffect
        var tracker: SkipTracker? = null
        while (true) {
            delay(500)
            val s: PlayerState = api.player.state.value ?: continue
            val item = s.item?.takeIf { it.uri == uri } ?: continue
            if (s.isPaused || s.isBuffering) continue
            val t = tracker ?: SkipTracker(SponsorSegments.usable(found, item.durationMs, setOf(SponsorSegments.SPONSOR))).also { tracker = it }
            val position = s.positionAt(System.currentTimeMillis())
            val segment = t.due(position) ?: continue
            val target = minOf(segment.endMs, item.durationMs - 1_000)
            if (target > position) runCatching { api.player.seek(target) }.onSuccess { notice = "Sponsor passé" }
        }
    }
}

private val web by lazy { OkHttpClient.Builder().callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).build() }

private suspend fun fetch(url: String, agent: String = "Melodix"): Pair<Int, String>? = withContext(Dispatchers.IO) {
    runCatching { web.newCall(Request.Builder().url(url).header("User-Agent", agent).build()).execute().use { it.code to it.body.string() } }.getOrNull()
}

/** SponsorBlock is asked by a 4-character hash prefix: it does not learn which episode this is. */
private suspend fun sponsorSegments(episodeId: String): List<SponsorSegments.Segment>? {
    val url = "https://sponsor.ajay.app/api/skipSegments/${SponsorSegments.hashPrefix(episodeId)}?service=Spotify&categories=%5B%22sponsor%22%5D&actionTypes=%5B%22skip%22%5D"
    val (code, body) = fetch(url) ?: return null
    return when (code) { 404 -> emptyList(); 200 -> SponsorSegments.parse(body, episodeId); else -> null }
}

// ── The meaning of a song, from Genius ──

internal data class Meaning(val url: String, val about: String?, val notes: List<Pair<String, String>>)

private fun JsonElement?.at(key: String) = (this as? JsonObject)?.get(key)
private val JsonElement?.text get() = (this as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() && it != "?" && it != "null" }
private val JsonElement?.list get() = (this as? JsonArray).orEmpty()

internal fun plainTitle(s: String) = s.lowercase().replace(Regex("""\s*[(\[].*?[)\]]|\s+-\s+.*$|\s+feat\..*$"""), "").trim()

/** The search hit that is this song: same title and one of its artists, or none. */
internal fun geniusHit(search: JsonElement, title: String, artist: String): String? {
    val wanted = plainTitle(title)
    val artists = artist.lowercase().split(',', '&').map { it.trim() }.filter { it.isNotEmpty() }
    return search.at("response").at("sections").list.firstOrNull().at("hits").list.map { it.at("result") }.firstOrNull { r ->
        val names = r.at("artist_names").text.orEmpty().lowercase()
        val found = plainTitle(r.at("title").text.orEmpty())
        found.isNotEmpty() && artists.any { it in names } && (found.startsWith(wanted) || wanted.startsWith(found))
    }.at("id").text
}

private suspend fun geniusJson(path: String): JsonElement? =
    // Genius turns away clients that do not look like a browser.
    fetch("https://genius.com/api/$path", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36")?.takeIf { it.first == 200 }?.let { runCatching { Json.parseToJsonElement(it.second) }.getOrNull() }

/** Sends Genius the title and artist only. Null: it has nothing on this song. */
internal suspend fun meaningOf(title: String, artist: String): Meaning? {
    val q = java.net.URLEncoder.encode("${plainTitle(title)} ${artist.substringBefore(',')}", "UTF-8")
    val id = geniusHit(geniusJson("search/song?per_page=5&q=$q") ?: error("Genius ne répond pas"), title, artist) ?: return null
    val song = geniusJson("songs/$id?text_format=plain").at("response").at("song")
    val notes = geniusJson("referents?song_id=$id&text_format=plain&per_page=50").at("response").at("referents").list.mapNotNull { r ->
        val fragment = r.at("fragment").text ?: return@mapNotNull null
        val body = r.at("annotations").list.firstNotNullOfOrNull { it.at("body").at("plain").text } ?: return@mapNotNull null
        fragment to body
    }
    val about = song.at("description").at("plain").text
    return if (about == null && notes.isEmpty()) null else Meaning(song.at("url").text.orEmpty(), about, notes)
}

@Composable
internal fun MeaningPage(title: String, artist: String, onBack: () -> Unit) {
    var result by remember { mutableStateOf<Result<Meaning?>?>(null) }
    LaunchedEffect(title, artist) { result = runCatching { meaningOf(title, artist) } }
    val links = LocalUriHandler.current
    Column(Modifier.fillMaxSize()) {
        BackHead(title, "Signification · $artist", onBack)
        val r = result
        val m = r?.getOrNull()
        when {
            r == null -> MessageBox("Recherche sur Genius…")
            r.isFailure -> MessageBox("Genius ne répond pas. Réessayez plus tard.")
            m == null -> MessageBox("Genius n’a pas d’explication pour ce titre.")
            else -> LazyColumn(contentPadding = PagePadding) {
                m.about?.let { item { Text(it, color = TextPrimary, fontSize = 15.sp, lineHeight = 23.sp, modifier = Modifier.padding(Gutter)) } }
                items(m.notes) { (line, note) ->
                    Column(Modifier.padding(horizontal = Gutter, vertical = 10.dp)) {
                        Text(line, color = Accent, fontSize = 15.sp)
                        Text(note, color = TextSecondary, fontSize = 14.sp, lineHeight = 21.sp)
                    }
                }
                if (m.url.startsWith("https://genius.com/")) item { TextButton({ links.openUri(m.url) }, Modifier.padding(horizontal = 12.dp)) { Text("Voir sur Genius", color = TextSecondary) } }
            }
        }
    }
}
