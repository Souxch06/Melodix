package com.melodix.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The page of Melodix's own sound (audio.html), in a hidden tab of the Chrome that plays Spotify:
 * no window shows it, and it goes away with this connection.
 */
internal class AudioPage private constructor(private val onEvent: (JsonObject) -> Unit, private val onGone: () -> Unit) : WebSocketListener() {
    private lateinit var socket: WebSocket
    private var session: String? = null
    private val ids = AtomicInteger()
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()
    private val opened = CompletableDeferred<Unit>()

    @Volatile var alive = true
        private set

    /** Runs [script] in the page and gives its answer as text. */
    suspend fun run(script: String): String? {
        val answer = send("Runtime.evaluate", buildJsonObject {
            put("expression", script); put("returnByValue", true); put("userGesture", true)
        })
        answer["exceptionDetails"]?.let { error("audio page: $it") }
        return answer["result"]?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull
    }

    fun close() { alive = false; socket.close(1000, null) }

    private suspend fun send(method: String, params: JsonObject): JsonObject {
        val id = ids.incrementAndGet()
        val answer = CompletableDeferred<JsonObject>()
        waiting[id] = answer
        try {
            val sent = socket.send(buildJsonObject {
                put("id", id); put("method", method); put("params", params); session?.let { put("sessionId", it) }
            }.toString())
            if (!sent || !alive) throw IOException("Chrome is gone")
            return withTimeoutOrNull(10_000) { answer.await() } ?: throw IOException("Chrome does not answer")
        } finally { waiting.remove(id) }
    }

    override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }

    override fun onMessage(webSocket: WebSocket, text: String) {
        val msg = Json.parseToJsonElement(text).jsonObject
        val params = msg["params"]?.jsonObject
        val id = msg["id"]?.jsonPrimitive?.intOrNull
        when {
            id != null -> waiting.remove(id)?.let { w ->
                msg["error"]?.let { w.completeExceptionally(IOException(it.toString())) } ?: w.complete(msg["result"]?.jsonObject ?: JsonObject(emptyMap()))
            }
            msg["method"]?.jsonPrimitive?.content == "Runtime.bindingCalled" -> onEvent(Json.parseToJsonElement(params!!["payload"]!!.jsonPrimitive.content).jsonObject)
            // The tab crashed: its sound is lost, the next play opens another one.
            msg["method"]?.jsonPrimitive?.content == "Target.detachedFromTarget" -> webSocket.cancel()
        }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); gone(IOException("Chrome closed")) }
    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = gone(t)

    private fun gone(cause: Throwable) {
        val wasAlive = alive
        alive = false
        opened.completeExceptionally(cause)
        waiting.values.forEach { it.completeExceptionally(cause) }
        if (wasAlive) onGone()
    }

    companion object {
        /** Opens the page in the Chrome listening on [cdpUrl]. */
        suspend fun open(cdpUrl: String, onEvent: (JsonObject) -> Unit, onGone: () -> Unit): AudioPage {
            val http = AudioServer.http
            val version = withContext(Dispatchers.IO) { http.newCall(Request.Builder().url("$cdpUrl/json/version").build()).execute().use { it.body.string() } }
            val page = AudioPage(onEvent, onGone)
            page.socket = http.newWebSocket(Request.Builder().url(Json.parseToJsonElement(version).jsonObject["webSocketDebuggerUrl"]!!.jsonPrimitive.content).build(), page)
            try {
                withTimeoutOrNull(10_000) { page.opened.await() } ?: throw IOException("Chrome does not answer")
                val target = page.send("Target.createTarget", buildJsonObject { put("url", AudioServer.root); put("hidden", true); put("background", true) })["targetId"]!!
                page.session = page.send("Target.attachToTarget", buildJsonObject { put("targetId", target); put("flatten", true) })["sessionId"]!!.jsonPrimitive.content
                page.send("Runtime.enable", JsonObject(emptyMap()))
                page.send("Runtime.addBinding", buildJsonObject { put("name", "melodixPost") })
                // Chrome loads no sound in a page never seen: this one is to believe it is in front.
                page.send("Emulation.setFocusEmulationEnabled", buildJsonObject { put("enabled", true) })
                withTimeoutOrNull(10_000) { while (page.run("typeof effects") != "function") delay(50) } ?: throw IOException("the audio page does not load")
                return page
            } catch (e: Throwable) {
                page.close()
                throw e
            }
        }
    }
}

/**
 * What [AudioPage] loads, on this PC only (127.0.0.1): the page, the library's files and covers, the radio streams.
 * Every address starts with a secret of this run and ends with an id this app gave: no path is ever read from a request.
 */
internal object AudioServer {
    val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
    private val radio = http.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()
    private val secret = ByteArray(24).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
        // A radio holds its thread as long as it plays.
        executor = Executors.newCachedThreadPool { Thread(it, "melodix-audio").apply { isDaemon = true } }
        createContext("/") { exchange ->
            try { answer(exchange) } catch (_: Exception) { /* the page stopped reading, or the radio did not answer */ } finally { exchange.close() }
        }
        start()
    }
    val root = "http://127.0.0.1:${server.address.port}/$secret/"

    /** The streams handed out; the addresses of an HLS radio's pieces pass through here, so the oldest go. */
    private val streams = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 1000
    })

    fun file(id: String) = "${root}file/$id"
    fun cover(id: String) = "${root}cover/$id"
    fun stream(url: String): String = "${root}stream/" + idOf(url).also { streams[it] = url }

    fun idOf(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    private fun answer(x: HttpExchange) {
        val parts = x.requestURI.path.removePrefix("/").split('/')
        val id = parts.getOrNull(2).orEmpty()
        if (parts[0] != secret || x.requestMethod != "GET") return x.sendResponseHeaders(404, -1)
        when (parts.getOrNull(1)) {
            "" -> bytes(x, "text/html; charset=utf-8", javaClass.getResourceAsStream("/audio.html")!!.readBytes())
            "file" -> LocalLibrary.byId(id)?.let { file(x, it.file) }
            "cover" -> LocalLibrary.byId(id)?.let { readCover(it.file) }?.let { bytes(x, "image/*", smaller(it)) }
            "stream" -> streams[id]?.let { stream(x, it) }
            else -> null
        } ?: x.sendResponseHeaders(404, -1)
    }

    private fun bytes(x: HttpExchange, type: String, body: ByteArray) {
        x.responseHeaders["Content-Type"] = type
        x.sendResponseHeaders(200, body.size.toLong())
        x.responseBody.write(body)
    }

    private fun file(x: HttpExchange, file: File) {
        if (!file.isFile) return x.sendResponseHeaders(404, -1)
        RandomAccessFile(file, "r").use { f ->
            val size = f.length()
            val asked = x.requestHeaders.getFirst("Range")
            val range = byteRange(asked, size)
            x.responseHeaders["Accept-Ranges"] = "bytes"
            x.responseHeaders["Content-Type"] = AUDIO_TYPES[file.extension.lowercase()] ?: "application/octet-stream"
            if (range == null) {
                x.responseHeaders["Content-Range"] = "bytes */$size"
                return x.sendResponseHeaders(416, -1)
            }
            if (asked != null) x.responseHeaders["Content-Range"] = "bytes ${range.first}-${range.last}/$size"
            var left = range.last - range.first + 1
            x.sendResponseHeaders(if (asked != null) 206 else 200, if (left == 0L) -1 else left)
            f.seek(range.first)
            val buffer = ByteArray(64 * 1024)
            while (left > 0) {
                val n = f.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (n < 0) break
                x.responseBody.write(buffer, 0, n)
                left -= n
            }
        }
    }

    /** Passes a radio on: from this address the page may equalise it, whatever its server allows. */
    private fun stream(x: HttpExchange, url: String) {
        val request = Request.Builder().url(url).header("User-Agent", "Melodix/1.0")
        x.requestHeaders.getFirst("Range")?.let { request.header("Range", it) }
        radio.newCall(request.build()).execute().use { r ->
            val type = r.header("Content-Type").orEmpty()
            if (r.isSuccessful && (type.contains("mpegurl", true) || r.request.url.encodedPath.endsWith(".m3u8", true))) {
                val text = r.body.string()
                // A plain .m3u only names the stream.
                if ("#EXT-X-" !in text) return text.lines().firstOrNull { it.startsWith("http") && it != url }?.let { stream(x, it.trim()) } ?: x.sendResponseHeaders(502, -1)
                return bytes(x, "application/vnd.apple.mpegurl", hlsThrough(text, r.request.url.toString(), ::stream).toByteArray())
            }
            x.responseHeaders["Content-Type"] = type.ifEmpty { "audio/mpeg" }
            r.header("Content-Range")?.let { x.responseHeaders["Content-Range"] = it }
            x.sendResponseHeaders(r.code, r.body.contentLength().coerceAtLeast(0))
            val from = r.body.byteStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                x.responseBody.write(buffer, 0, n)
                x.responseBody.flush()
            }
        }
    }

    /** A cover may be a poster: brought down to what the largest screen shows. */
    private fun smaller(picture: ByteArray): ByteArray = runCatching {
        val image = org.jetbrains.skia.Image.makeFromEncoded(picture)
        val scale = 640f / maxOf(image.width, image.height)
        if (scale >= 1) return picture
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul((image.width * scale).toInt().coerceAtLeast(1), (image.height * scale).toInt().coerceAtLeast(1))
        surface.canvas.drawImageRect(
            image, org.jetbrains.skia.Rect.makeWH(image.width.toFloat(), image.height.toFloat()), org.jetbrains.skia.Rect.makeWH(surface.width.toFloat(), surface.height.toFloat()),
            org.jetbrains.skia.SamplingMode.LINEAR, null, true,
        )
        surface.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG, 90)!!.bytes
    }.getOrDefault(picture)
}

internal val AUDIO_TYPES = mapOf(
    "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "flac" to "audio/flac", "ogg" to "audio/ogg", "opus" to "audio/ogg", "wav" to "audio/wav", "aac" to "audio/aac",
)

/** The bytes a Range header asks for out of [size]; all of them without one, null when they do not exist. */
internal fun byteRange(header: String?, size: Long): LongRange? {
    if (header == null) return 0 until size
    val (from, to) = Regex("""bytes=(\d*)-(\d*)""").matchEntire(header.trim())?.destructured ?: return null
    val range = when {
        from.isEmpty() -> (size - (to.toLongOrNull() ?: return null)).coerceAtLeast(0) until size
        else -> (from.toLongOrNull() ?: return null)..minOf(to.toLongOrNull() ?: Long.MAX_VALUE, size - 1)
    }
    return range.takeIf { it.first < size && it.first <= it.last }
}

/** An HLS playlist read at [base], with every address in it turned by [through]. */
internal fun hlsThrough(playlist: String, base: String, through: (String) -> String): String {
    fun turn(address: String) = through(URI(base).resolve(address.trim()).toString())
    return playlist.lines().joinToString("\n") { line ->
        when {
            line.isBlank() -> line
            line.startsWith("#") -> line.replace(Regex("URI=\"([^\"]+)\"")) { "URI=\"${turn(it.groupValues[1])}\"" }
            else -> turn(line)
        }
    }
}
