package com.melodix.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.myspoti.api.AlbumRef
import app.myspoti.api.ArtistRef
import app.myspoti.api.ItemKind
import app.myspoti.api.NowPlaying
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.TimeUnit

/** A station of the public radio-browser.info directory. */
internal data class RadioStation(val id: String, val name: String, val stream: String, val logo: String, val tags: String, val country: String, val codec: String, val bitrate: Int) {
    val uri get() = "melodix:radio:$id"
    /** "France · pop, rock · AAC 128 kb/s", without what the directory does not know. */
    val detail get() = listOf(countryName(country), tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3).joinToString(", "),
        codec.takeUnless { it.isEmpty() || it == "UNKNOWN" }?.let { if (bitrate > 0) "$it $bitrate kb/s" else it }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")

    fun entry() = Entry(
        NowPlaying(ItemKind.TRACK, uri, java.util.UUID.randomUUID().toString(), name, listOf(ArtistRef("", countryName(country).ifEmpty { "Radio en direct" })),
            AlbumRef("", "Radio en direct"), logo.ifEmpty { null }, 0, provider = "context"),
        stream = stream,
    )
}

internal fun countryName(code: String): String = if (code.isEmpty()) "" else Locale("", code).getDisplayCountry(Locale.FRENCH)

/** The phone's client of radio-browser.info (free, no account): community servers, any of which answers. */
internal object RadioBrowser {
    private const val DISCOVERY = "all.api.radio-browser.info"
    private const val SUFFIX = ".api.radio-browser.info"
    private val http by lazy { AudioServer.http.newBuilder().callTimeout(12, TimeUnit.SECONDS).build() }
    @Volatile private var host: String? = null

    /** The most voted stations with [query] in their name, in [country] (its code) and of the genre [tag]; each may be empty. */
    suspend fun search(query: String = "", country: String = "", tag: String = "", limit: Int = 80): List<RadioStation> =
        stations(get("/json/stations/search?hidebroken=true&order=votes&reverse=true&limit=$limit&name=${enc(query)}&countrycode=${enc(country)}&tag=${enc(tag)}")).distinctBy { it.stream }

    /** Stations drawn at random; the servers keep an answer a while, so each draw asks from another place. */
    suspend fun random(): List<RadioStation> =
        stations(get("/json/stations/search?hidebroken=true&order=random&limit=20&offset=${(0..3000).random()}"))

    /** The codes of the countries with a station, by their French name. */
    suspend fun countries(): List<String> =
        get("/json/countrycodes").mapNotNull { (it as? JsonObject)?.str("name")?.uppercase() }.filter { it.length == 2 && countryName(it) != it }.distinct()
            .sortedBy { plain(countryName(it)) }

    suspend fun genres(): List<String> =
        get("/json/tags?order=stationcount&reverse=true&limit=24&hidebroken=true").mapNotNull { (it as? JsonObject)?.str("name") }.filter { it.isNotBlank() }

    /** Tells the directory the station is listened to: that is how it ranks them. Nothing waits on it. */
    suspend fun click(station: RadioStation) { runCatching { get("/json/url/${enc(station.id)}") } }

    fun stations(array: JsonArray): List<RadioStation> = array.mapNotNull(::station)

    private fun station(e: JsonElement): RadioStation? {
        val o = e as? JsonObject ?: return null
        val stream = o.str("url_resolved").ifBlank { o.str("url") }.trim()
        if (!stream.startsWith("http://", true) && !stream.startsWith("https://", true)) return null
        return RadioStation(o.str("stationuuid"), o.str("name").trim().ifEmpty { "?" }, stream, o.str("favicon"), o.str("tags"), o.str("countrycode"), o.str("codec"), (o["bitrate"] as? JsonPrimitive)?.intOrNull ?: 0)
    }

    /** As [station] reads it: the favourites are kept in the directory's own words. */
    fun json(stations: List<RadioStation>): String = buildJsonArray {
        stations.forEach { s ->
            add(buildJsonObject {
                put("stationuuid", s.id); put("name", s.name); put("url", s.stream); put("favicon", s.logo)
                put("tags", s.tags); put("countrycode", s.country); put("codec", s.codec); put("bitrate", s.bitrate)
            })
        }
    }.toString()

    private suspend fun get(path: String): JsonArray = withContext(Dispatchers.IO) {
        var failure: Exception? = null
        for (base in (listOfNotNull(host) + servers).distinct().take(3)) {
            try {
                http.newCall(Request.Builder().url("https://$base$path").header("User-Agent", "Melodix/1.0").build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    return@withContext (Json.parseToJsonElement(r.body.string()) as JsonArray).also { host = base }
                }
            } catch (e: Exception) { failure = e }
        }
        throw IOException("radio-browser.info did not answer", failure)
    }

    /** The directory's servers now, then those known in December 2026. A server's certificate is for its name: the shared name gives addresses, whose own names are asked for. */
    private val servers: List<String> by lazy {
        val now = runCatching { InetAddress.getAllByName(DISCOVERY).map { it.canonicalHostName.trimEnd('.') }.filter { it.endsWith(SUFFIX) } }.getOrDefault(emptyList())
        now.shuffled() + listOf("de1", "de2", "fi1", "at1").shuffled().map { it + SUFFIX }
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s.trim(), "UTF-8")
    private fun JsonObject.str(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
}

/** The stations kept on this PC, the last added first. */
internal object RadioFavorites {
    private var saved by pref("radio.favorites", "[]")
    val list: List<RadioStation> get() = runCatching { RadioBrowser.stations(Json.parseToJsonElement(saved) as JsonArray) }.getOrDefault(emptyList())
    fun toggle(station: RadioStation) {
        val now = list
        saved = RadioBrowser.json(if (now.any { it.id == station.id }) now.filter { it.id != station.id } else listOf(station) + now)
    }
}
