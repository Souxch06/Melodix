package app.myspoti.host.cdp

import app.myspoti.spotify.bridge.AdBlock
import app.myspoti.spotify.bridge.BridgeHost
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * [BridgeHost] on a desktop Chrome started with `--remote-debugging-port`.
 *
 * Attaches to the open.spotify.com tab (or opens one), relays bridge messages through a CDP
 * binding, and fails the requests [AdBlock] refuses with `BlockedByClient`, like the
 * Android host does in `shouldInterceptRequest`.
 */
class CdpHost private constructor(private val socket: WebSocket, private val listener: Listener) : BridgeHost {

    override val messages: SharedFlow<String> = listener.messages

    /** Suspends until the next page load; the API re-injects the bridge then. */
    suspend fun awaitLoad() { listener.pageLoads.first() }

    override suspend fun evaluate(script: String) {
        send("Runtime.evaluate", buildJsonObject { put("expression", script); put("awaitPromise", false) })
    }

    /** Sets each cookie ([name] to [value]) on [domain] for a year, secure, on the whole site. */
    suspend fun setCookies(cookies: List<Pair<String, String>>, domain: String) {
        val expires = System.currentTimeMillis() / 1000.0 + 365 * 24 * 3600
        for ((name, value) in cookies) send("Network.setCookie", buildJsonObject {
            put("name", name); put("value", value); put("domain", domain); put("path", "/")
            put("secure", true); put("expires", expires)
        })
    }

    suspend fun reload() {
        send("Page.reload", buildJsonObject {})
    }

    /** Puts the tab's window out of the way; it keeps playing. */
    suspend fun minimizeWindow() {
        val window = send("Browser.getWindowForTarget", buildJsonObject {})["windowId"] ?: return
        send("Browser.setWindowBounds", buildJsonObject {
            put("windowId", window)
            put("bounds", buildJsonObject { put("windowState", "minimized") })
        })
    }

    /** The address the tab is on now; null when it cannot tell. */
    suspend fun url(): String? = runCatching {
        send("Runtime.evaluate", buildJsonObject { put("expression", "location.href"); put("returnByValue", true) })["result"]
            ?.jsonObject?.get("value")?.jsonPrimitive?.content
    }.getOrNull()

    /** "normal", "minimized"...; null when the tab cannot tell. */
    suspend fun windowState(): String? = runCatching {
        send("Browser.getWindowForTarget", buildJsonObject {})["bounds"]?.jsonObject?.get("windowState")?.jsonPrimitive?.content
    }.getOrNull()

    suspend fun navigate(url: String) { send("Page.navigate", buildJsonObject { put("url", url) }) }

    /** Signs the browser out of every site. */
    suspend fun clearCookies() { send("Network.clearBrowserCookies", buildJsonObject {}) }

    /** Closes the whole browser, which saves its session first. */
    suspend fun closeBrowser() { send("Browser.close", buildJsonObject {}) }

    /** Done when the tab is gone: its window closed by the user, or the browser ended. */
    val gone: kotlinx.coroutines.Deferred<Unit> = listener.gone

    /** The page's own errors and warnings (a refused licence, a blocked play): for the log. */
    val console: SharedFlow<String> = listener.console

    fun close() = socket.close(1000, null)

    private suspend fun send(method: String, params: JsonObject): JsonObject = listener.send(socket, method, params)

    internal class Listener : WebSocketListener() {
        val messages = MutableSharedFlow<String>(extraBufferCapacity = 256)
        private val ids = AtomicInteger(0)
        private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()
        val opened = CompletableDeferred<Unit>()
        val gone = CompletableDeferred<Unit>()
        val console = MutableSharedFlow<String>(extraBufferCapacity = 64)
        private val loads = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        val pageLoads: SharedFlow<Unit> = loads

        suspend fun send(ws: WebSocket, method: String, params: JsonObject): JsonObject {
            val id = ids.incrementAndGet()
            val waiter = CompletableDeferred<JsonObject>()
            pending[id] = waiter
            ws.send(buildJsonObject { put("id", id); put("method", method); put("params", params) }.toString())
            return try { withTimeout(30_000) { waiter.await() } } finally { pending.remove(id) }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val msg = json.parseToJsonElement(text).jsonObject
            msg["id"]?.let { id ->
                val waiter = pending.remove(id.jsonPrimitive.int) ?: return
                msg["error"]?.let { waiter.completeExceptionally(IllegalStateException(it.toString())) }
                    ?: waiter.complete(msg["result"]?.jsonObject ?: JsonObject(emptyMap()))
                return
            }
            val params = msg["params"]?.jsonObject ?: return
            when (msg["method"]?.jsonPrimitive?.content) {
                "Runtime.bindingCalled" ->
                    if (params["name"]?.jsonPrimitive?.content == BINDING) messages.tryEmit(params["payload"]!!.jsonPrimitive.content)
                "Fetch.requestPaused" -> {
                    val requestId = params["requestId"]!!.jsonPrimitive.content
                    val request = params["request"]!!.jsonObject
                    val url = request["url"]!!.jsonPrimitive.content
                    // The device registration goes through as the Web Player sends it (see
                    // DeviceRegistration.withDeviceName): the desktop host keeps the browser's own name.
                    val reply = if (AdBlock.isBlocked(url)) {
                        buildJsonObject { put("id", ids.incrementAndGet()); put("method", "Fetch.failRequest"); putJsonObject("params") { put("requestId", requestId); put("errorReason", "BlockedByClient") } }
                    } else {
                        buildJsonObject { put("id", ids.incrementAndGet()); put("method", "Fetch.continueRequest"); putJsonObject("params") { put("requestId", requestId) } }
                    }
                    webSocket.send(reply.toString())
                }
                "Page.loadEventFired" -> loads.tryEmit(Unit)
                "Runtime.consoleAPICalled", "Runtime.exceptionThrown" -> consoleLine(params)?.let { console.tryEmit(it) }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            opened.completeExceptionally(t)
            pending.values.forEach { it.completeExceptionally(t) }
            gone.complete(Unit)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            pending.values.forEach { it.completeExceptionally(IllegalStateException("the tab is closed")) }
            gone.complete(Unit)
        }
    }

    companion object {
        const val BINDING = "__mspHostPost"

        /** A console error or warning, or an uncaught exception, as one line; null for the rest. */
        fun consoleLine(params: JsonObject): String? {
            fun JsonObject.text(key: String) = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
            (params["exceptionDetails"] as? JsonObject)?.let { d ->
                val thrown = (d["exception"] as? JsonObject)?.text("description") ?: d.text("text") ?: return null
                return "uncaught ${thrown.take(300)}"
            }
            val type = params.text("type")?.takeIf { it == "error" || it == "warning" } ?: return null
            val words = (params["args"] as? kotlinx.serialization.json.JsonArray).orEmpty()
                .mapNotNull { a -> (a as? JsonObject)?.let { it.text("value") ?: it.text("description") } }
            return words.joinToString(" ").takeIf { it.isNotBlank() }?.let { "$type ${it.take(300)}" }
        }
        private val json = Json { ignoreUnknownKeys = true }

        /** Attaches to the Web Player tab of the Chrome listening on [cdpUrl]. */
        suspend fun connect(cdpUrl: String = "http://localhost:9222", http: OkHttpClient = defaultHttp): CdpHost {
            val targets = withContext(Dispatchers.IO) {
                http.newCall(Request.Builder().url("$cdpUrl/json/list").build()).execute().use { it.body.string() }
            }
            val page = json.parseToJsonElement(targets).jsonArray.map { it.jsonObject }.firstOrNull {
                it["type"]?.jsonPrimitive?.content == "page" && it["url"]!!.jsonPrimitive.content.startsWith("https://open.spotify.com")
            } ?: withContext(Dispatchers.IO) {
                val created = http.newCall(Request.Builder().url("$cdpUrl/json/new?https://open.spotify.com/").put(okhttp3.RequestBody.EMPTY).build())
                    .execute().use { it.body.string() }
                json.parseToJsonElement(created).jsonObject
            }
            val wsUrl = page["webSocketDebuggerUrl"]!!.jsonPrimitive.content
            val listener = Listener()
            val socket = http.newWebSocket(Request.Builder().url(wsUrl).build(), listener)
            listener.opened.await()
            val host = CdpHost(socket, listener)
            host.send("Runtime.enable", buildJsonObject {})
            host.send("Page.enable", buildJsonObject {})
            // The window stays out of sight, and Chrome loads no sound in a page nobody sees: the page is
            // told it is in front (measured on Windows: without this, a minimised window stays silent).
            host.send("Emulation.setFocusEmulationEnabled", buildJsonObject { put("enabled", true) })
            host.send("Runtime.addBinding", buildJsonObject { put("name", BINDING) })
            host.send("Fetch.enable", buildJsonObject {
                put("patterns", buildJsonArray {
                    AdBlock.hosts.forEach { h -> add(buildJsonObject { put("urlPattern", "*://$h/*") }) }
                    add(buildJsonObject { put("urlPattern", "*/track-playback/v1/devices") })
                })
            })
            return host
        }

        private val defaultHttp = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    }
}

/**
 * The browser as a whole (not one tab): what is asked of it whichever tab or window the user is in,
 * as a sign-in that went through another page or a popup.
 */
object CdpBrowser {
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()

    /** One command to the browser itself (no tab); its result. */
    suspend fun call(cdpUrl: String, method: String, params: JsonObject = buildJsonObject {}): JsonObject {
        val version = withContext(Dispatchers.IO) {
            http.newCall(Request.Builder().url("$cdpUrl/json/version").build()).execute().use { it.body.string() }
        }
        val ws = json.parseToJsonElement(version).jsonObject["webSocketDebuggerUrl"]!!.jsonPrimitive.content
        val answer = kotlinx.coroutines.CompletableDeferred<String>()
        val socket = http.newWebSocket(Request.Builder().url(ws).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) { if (text.startsWith("{\"id\":1")) answer.complete(text) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { answer.completeExceptionally(t) }
        })
        try {
            val reply = json.parseToJsonElement(kotlinx.coroutines.withTimeout(10_000) { answer.await() }).jsonObject
            return reply["result"]?.jsonObject ?: error("$method: ${reply["error"]}")
        } finally { socket.close(1000, null) }
    }

    /** A new window on [url] that is minimised from the start, in a browser that shows none. Its tab's id. */
    suspend fun openMinimized(cdpUrl: String, url: String): String {
        val tab = call(cdpUrl, "Target.createTarget", buildJsonObject { put("url", url); put("newWindow", true); put("windowState", "minimized"); put("left", -32000); put("top", -32000) })["targetId"]!!.jsonPrimitive.content
        // Asked again: not every Chrome obeys at creation.
        val window = call(cdpUrl, "Browser.getWindowForTarget", buildJsonObject { put("targetId", tab) })["windowId"]!!
        call(cdpUrl, "Browser.setWindowBounds", buildJsonObject { put("windowId", window); put("bounds", buildJsonObject { put("windowState", "minimized") }) })
        return tab
    }

    /** The names of the browser's cookies on [domain] (and its subdomains): names only, never their values. */
    suspend fun cookieNames(cdpUrl: String, domain: String): Set<String> {
        val cookies = call(cdpUrl, "Storage.getCookies")["cookies"]?.jsonArray.orEmpty()
        return cookies.mapNotNull { c ->
        val o = c.jsonObject
        val d = o["domain"]?.jsonPrimitive?.content?.trimStart('.') ?: return@mapNotNull null
        if (d == domain || d.endsWith(".$domain")) o["name"]?.jsonPrimitive?.content else null
        }.toSet()
    }
}
