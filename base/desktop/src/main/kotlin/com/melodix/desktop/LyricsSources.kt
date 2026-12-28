package com.melodix.desktop

import app.myspoti.api.Lyrics
import app.myspoti.api.LyricsLine
import app.myspoti.api.LyricsWord
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.abs

internal var lrclibOn by pref("lyrics.lrclib", true)
internal var lrclibFirst by pref("lyrics.lrclib.first", false)

/** What was found, by song and by the sources asked. */
internal val found = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Lyrics>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lyrics>) = size > 60
})

internal fun foundKey(uri: String) = "$uri $lrclibOn $lrclibFirst"

/** The chosen source first; the other one when it has none, or only lines without times. */
internal suspend fun findLyrics(api: MyspotiApi, track: Track): Lyrics? {
    val key = foundKey(track.uri)
    found[key]?.let { return it }
    var failure: Exception? = null
    suspend fun ask(source: suspend () -> Lyrics?): Lyrics? = try {
        source()?.takeIf { it.lines.isNotEmpty() }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e; null }
    val spotify: suspend () -> Lyrics? = { if (track.uri.startsWith("spotify:track:")) api.extras.lyrics(track.uri) else null }
    val lrclib: suspend () -> Lyrics? = { if (lrclibOn) fromLrclib(track) else null }
    val best = firstSynced(if (lrclibFirst) listOf(lrclib, spotify) else listOf(spotify, lrclib), ::ask)
    // "None" is only said when every source answered.
    if (best == null) failure?.let { throw it }
    return best?.also { found[key] = it }
}

internal suspend fun firstSynced(sources: List<suspend () -> Lyrics?>, ask: suspend (suspend () -> Lyrics?) -> Lyrics?): Lyrics? {
    var plain: Lyrics? = null
    for (source in sources) {
        val l = ask(source) ?: continue
        if (l.synced) return l
        if (plain == null) plain = l
    }
    return plain
}

// ── LRCLIB, as the phone's LyricsApi asks it: title, artist, album and length, nothing else ──

private const val LRCLIB = "https://lrclib.net/api"

private suspend fun fromLrclib(track: Track): Lyrics? = withContext(Dispatchers.IO) {
    val title = cleanTitle(track.name)
    val artist = track.artists.firstOrNull()?.name?.trim().orEmpty()
    if (title.isEmpty() || artist.isEmpty()) return@withContext null
    val seconds = (track.durationMs / 1000).toInt()
    val album = track.album?.name.orEmpty()
    val exact = get("$LRCLIB/get?track_name=${enc(title)}&artist_name=${enc(artist)}" +
        (if (album.isNotBlank()) "&album_name=${enc(album)}" else "") + (if (seconds > 0) "&duration=$seconds" else ""))
        ?.let { Json.parseToJsonElement(it).jsonObject }?.let { lrclibBest(listOf(it), title, artist, seconds) }
    if (exact?.synced == true) return@withContext exact
    val search = get("$LRCLIB/search?track_name=${enc(title)}&artist_name=${enc(artist)}")
        ?.let { Json.parseToJsonElement(it).jsonArray.map { o -> o.jsonObject } }?.let { lrclibBest(it, title, artist, seconds) }
    search?.takeIf { it.synced } ?: exact ?: search
}

/** The body of a 200, null for a 404 (no such song); anything else is a failure. */
private fun get(url: String): String? {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 6_000
    c.readTimeout = 8_000
    // LRCLIB asks applications to say their name.
    c.setRequestProperty("User-Agent", "Melodix ($PROJECT_URL)")
    return when (c.responseCode) {
        200 -> c.inputStream.use { it.readBytes().decodeToString() }
        404 -> null
        else -> error("HTTP ${c.responseCode}")
    }
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

private val aside = Regex("""\s*[(\[][^)\]]*(feat\.?|ft\.?|with |remaster|live|version|edit|mono|stereo|deluxe|bonus)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)

/** Without what Spotify adds that other catalogues do not have: "Song - 2011 Remaster", "Song (feat. X)". */
internal fun cleanTitle(title: String) = title.substringBefore(" - ").replace(aside, "").trim()

private val accents = Regex("[\u0300-\u036f]")
internal fun fold(s: String) = Normalizer.normalize(Normalizer.normalize(s, Normalizer.Form.NFD).replace(accents, ""), Normalizer.Form.NFC).lowercase()
private fun key(s: String) = fold(s).filter { it.isLetterOrDigit() }
private fun words(s: String) = fold(s).split(Regex("[^\\p{L}\\p{N}\\p{M}]+")).filter { it.isNotEmpty() }.toSet()

private fun JsonObject.text(k: String) = this[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content.orEmpty()

/** Of the answers that are the same song (title, artist, length within 3 s), one with times first, then the closest length. */
internal fun lrclibBest(answers: List<JsonObject>, title: String, artist: String, seconds: Int): Lyrics? = answers
    .map { it to (it.text("duration").toDoubleOrNull()?.toInt() ?: 0) }
    .filter { (o, d) ->
        val a = o.text("artistName")
        key(cleanTitle(o.text("trackName"))) == key(title) && (key(a) == key(artist) || words(a) == words(artist)) &&
            (seconds <= 0 || d <= 0 || abs(d - seconds) <= 3)
    }
    .sortedWith(compareBy({ (o, _) -> o.text("syncedLyrics").isBlank() }, { (_, d) -> abs(d - seconds) }))
    .firstNotNullOfOrNull { (o, _) ->
        val timed = parseLrc(o.text("syncedLyrics"))
        val lines = timed.ifEmpty { o.text("plainLyrics").takeIf { it.isNotBlank() }?.lines()?.map { LyricsLine(0, null, it) }.orEmpty() }
        if (lines.isEmpty()) null else Lyrics(lines, timed.isNotEmpty(), null, "LRCLIB", null, null, null)
    }

private const val CLOCK = """(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?"""
private val lineTag = Regex("""\[$CLOCK]""")
private val wordTag = Regex("""<$CLOCK>""")
private fun MatchResult.ms(): Long = groupValues[1].toLong() * 60_000 + groupValues[2].toLong() * 1_000 + groupValues[3].padEnd(3, '0').toLong()

/** LRC: "[mm:ss.xx] text", several times on a line for a chorus; the enhanced kind also times each word ("<mm:ss.xx> word"). */
internal fun parseLrc(lrc: String): List<LyricsLine> {
    val lines = lrc.lines().flatMap { raw ->
        val tags = lineTag.findAll(raw).toList()
        if (tags.isEmpty()) return@flatMap emptyList()
        val body = raw.substring(tags.last().range.last + 1)
        val marks = wordTag.findAll(body).toList()
        val pieces = marks.mapIndexed { i, m -> body.substring(m.range.last + 1, marks.getOrNull(i + 1)?.range?.first ?: body.length) }
        val words = marks.mapIndexedNotNull { i, m ->
            val space = pieces[i].endsWith(' ') || pieces.getOrNull(i + 1)?.startsWith(' ') == true
            pieces[i].trim().takeIf { it.isNotEmpty() }?.let { LyricsWord(m.ms(), if (space) "$it " else it) }
        }
        val text = body.replace(wordTag, "").replace(Regex("\\s+"), " ").trim()
        // A chorus written once for several times: its words are only timed for the first.
        tags.mapIndexed { i, t -> LyricsLine(t.ms(), null, text, words.takeIf { i == 0 && it.isNotEmpty() }) }
    }.sortedBy { it.startMs }
    return lines.filterIndexed { i, l -> l.text.isNotEmpty() || i == 0 || lines[i - 1].text.isNotEmpty() }
}

// ── Translation ──

/** Google's public translator, as the phone uses it: only when the user asks, and only the words of the song. Null: no usable answer. */
internal suspend fun translate(lines: List<String>, target: String): List<String>? = withContext(Dispatchers.IO) {
    val sung = lines.indices.filter { i -> lines[i].any { it.isLetter() } }
    if (sung.isEmpty()) return@withContext null
    val c = URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=${enc(target)}&dt=t").openConnection() as HttpURLConnection
    c.connectTimeout = 12_000
    c.readTimeout = 12_000
    c.doOutput = true
    // In the body: a whole song does not fit in every address.
    c.outputStream.use { it.write("q=${enc(sung.joinToString("\n") { i -> lines[i].trim() })}".toByteArray()) }
    if (c.responseCode != 200) error("HTTP ${c.responseCode}")
    val answer = parseTranslation(c.inputStream.use { it.readBytes().decodeToString() })
    // One line lost and every following one would sit under the wrong words.
    if (answer.size != sung.size) return@withContext null
    val byLine = sung.zip(answer).toMap()
    lines.indices.map { byLine[it].orEmpty() }
}

internal fun parseTranslation(json: String): List<String> = Json.parseToJsonElement(json).jsonArray[0].jsonArray
    .joinToString("") { it.jsonArray[0].takeIf { t -> t !is JsonNull }?.jsonPrimitive?.content.orEmpty() }.trimEnd().lines().map { it.trim() }
