package com.melodix.desktop

import app.myspoti.api.ItemKind
import app.myspoti.api.NowPlaying
import app.myspoti.api.PlayerState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** One song heard on this PC, as the phone's ListenHistory keeps it. */
internal data class Listen(
    val atMs: Long, val uri: String, val title: String, val artists: List<String>, val artistUri: String,
    val album: String, val albumUri: String, val cover: String, val playedMs: Long,
)

/** Settings > Statistiques: nothing new is written while it is on. */
internal var pauseHistory by pref("history.paused", false)

/** Every listen, one JSON line each, in Melodix's folder. It never leaves the PC. */
internal class ListenHistory(private val file: File) {
    private var loaded: List<Listen>? = null

    @Synchronized fun add(l: Listen) {
        val before = all()
        runCatching { file.appendText(encode(l) + "\n") }
        loaded = before + l
    }

    @Synchronized fun all(): List<Listen> = loaded ?: runCatching { file.readLines().mapNotNull(::decode) }.getOrDefault(emptyList()).also { loaded = it }

    fun size(): Long = file.length()

    /** False when Windows keeps the file. */
    @Synchronized fun clear(): Boolean { loaded = null; return !file.exists() || file.delete() }

    private fun encode(l: Listen): String = buildJsonObject {
        put("at", l.atMs); put("uri", l.uri); put("title", l.title); put("artists", JsonArray(l.artists.map(::JsonPrimitive))); put("artistUri", l.artistUri)
        put("album", l.album); put("albumUri", l.albumUri); put("cover", l.cover); put("ms", l.playedMs)
    }.toString()

    /** Null for a line cut short by a PC switched off. */
    private fun decode(line: String): Listen? = runCatching {
        val o: JsonObject = Json.parseToJsonElement(line).jsonObject
        fun s(k: String) = o[k]?.jsonPrimitive?.content.orEmpty()
        Listen(o.getValue("at").jsonPrimitive.long, s("uri"), s("title"), o.getValue("artists").jsonArray.map { it.jsonPrimitive.content }, s("artistUri"),
            s("album"), s("albumUri"), s("cover"), o.getValue("ms").jsonPrimitive.long)
    }.getOrNull()
}

internal val listenHistory = ListenHistory(File(DesktopPaths.home, "listens.jsonl"))

/** Adds up what is really played, from the player's states; a song counts after 30 s, or half of it when it is shorter than a minute. */
internal class ListenCounter(private val record: (Listen) -> Unit) {
    private var item: NowPlaying? = null
    private var last: PlayerState? = null
    private var lastAt = 0L
    private var startedAt = 0L
    private var playedMs = 0L

    @Synchronized fun on(state: PlayerState?, nowMs: Long) {
        val before = last
        val end = before?.item?.durationMs ?: 0L
        val reached = before?.positionAt(nowMs) ?: 0L
        // Never more than was left of the song: a PC asleep does not listen.
        if (before != null && !before.isPaused && !before.isBuffering) {
            val left = if (end > 0) (end - before.positionAt(lastAt)).coerceAtLeast(0) else Long.MAX_VALUE
            playedMs += (nowMs - lastAt).coerceIn(0, left)
        }
        val next = state?.item
        // On repeat the same song starts over: another listen.
        val again = next != null && end > 0 && reached >= end - 5_000 && state.positionAt(nowMs) < 5_000
        if (next?.uri != item?.uri || again) {
            finish()
            item = next
            startedAt = nowMs
        }
        last = state
        lastAt = nowMs
    }

    /** The song so far is written: another one starts, or Melodix closes. */
    private fun finish() {
        val i = item
        if (i != null && counts(playedMs, i.durationMs) && i.kind == ItemKind.TRACK && i.name.isNotBlank()) {
            record(Listen(startedAt, i.uri, i.name, i.artists.map { it.name }, i.artists.firstOrNull()?.uri.orEmpty(), i.album?.name.orEmpty(), i.album?.uri.orEmpty(), i.imageUrl.orEmpty(), playedMs))
        }
        playedMs = 0
    }

    companion object {
        fun counts(playedMs: Long, durationMs: Long): Boolean = playedMs >= if (durationMs > 0) minOf(30_000L, durationMs / 2) else 30_000L
    }
}

internal data class Ranked(val name: String, val subtitle: String, val cover: String, val uri: String, val count: Int, val minutes: Long)

internal class ListenStats(val count: Int, val minutes: Long, val songs: List<Ranked>, val artists: List<Ranked>, val albums: List<Ranked>)

internal fun statsOf(all: List<Listen>, sinceMs: Long): ListenStats {
    val list = all.filter { it.atMs >= sinceMs }
    fun rank(pairs: List<Pair<String, Listen>>, name: (String, Listen) -> String, subtitle: (Listen) -> String, uri: (String, Listen) -> String) =
        pairs.filter { it.first.isNotBlank() }.groupBy({ it.first }, { it.second })
            .map { (k, l) -> l.last().let { Ranked(name(k, it), subtitle(it), it.cover, uri(k, it), l.size, l.sumOf { p -> p.playedMs } / 60_000) } }
            .sortedWith(compareByDescending<Ranked> { it.count }.thenByDescending { it.minutes }).take(10)
    return ListenStats(
        list.size, list.sumOf { it.playedMs } / 60_000,
        // By name, not by address: the same song also comes from the PC's files or another release.
        songs = rank(list.map { it.title + "\u0000" + it.artists.joinToString() to it }, { _, l -> l.title }, { it.artists.joinToString(", ") }, { _, l -> l.uri }),
        artists = rank(list.flatMap { l -> l.artists.map { it to l } }, { k, _ -> k }, { "" }, { k, l -> if (k == l.artists.first()) l.artistUri else "" }),
        albums = rank(list.map { l -> (if (l.album.isBlank()) "" else l.album + "\u0000" + l.albumUri) to l }, { _, l -> l.album }, { it.artists.firstOrNull().orEmpty() }, { _, l -> l.albumUri }),
    )
}

/** Days in a row with a listen, up to today (or yesterday: today is not over). */
internal fun streakDays(all: List<Listen>, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): Int {
    val days = all.mapTo(HashSet()) { Instant.ofEpochMilli(it.atMs).atZone(zone).toLocalDate() }
    val from = if (today in days) today else today.minusDays(1)
    return generateSequence(from) { it.minusDays(1) }.takeWhile { it in days }.count()
}

/** Minutes for each of the last eight weeks (from Monday), the current one last. */
internal fun weeklyMinutes(all: List<Listen>, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): List<Pair<LocalDate, Long>> {
    fun monday(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val byWeek = all.groupBy { monday(Instant.ofEpochMilli(it.atMs).atZone(zone).toLocalDate()) }
    return List(8) { monday(today).minusWeeks(7L - it) }.map { it to byWeek[it].orEmpty().sumOf { l -> l.playedMs } / 60_000 }
}
