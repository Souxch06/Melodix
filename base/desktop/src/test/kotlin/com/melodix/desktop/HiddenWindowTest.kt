package com.melodix.desktop

import app.myspoti.host.cdp.CdpBrowser
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/** Windows only: whether a window is minimised needs a real desktop. */
class HiddenWindowTest {
    @Test fun `signed in before, the player's window is born minimised`() = runBlocking {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        DesktopPaths.home.mkdirs()
        signedInMarker.createNewFile()
        val endpoint = launchBrowser()
        try {
            val pages = java.net.URL("$endpoint/json/list").readText()
            val tabs = Regex("\"id\":\\s*\"([^\"]+)\"[^}]*?\"type\":\\s*\"page\"").findAll(pages).map { it.groupValues[1] }.toList()
            assertEquals(1, tabs.size, "one tab, no window besides it: $pages")
            val window = CdpBrowser.call(endpoint, "Browser.getWindowForTarget", buildJsonObject { put("targetId", tabs.single()) })
            assertEquals("minimized", window["bounds"]!!.jsonObject["windowState"]!!.jsonPrimitive.content)
        } finally {
            signedInMarker.delete()
            runCatching { CdpBrowser.call(endpoint, "Browser.close") }
            awaitBrowserExit()
        }
    }

    /** The player's window is never shown: sound must load in it all the same, and at once. */
    @Test fun `sound loads in a window that was born minimised`() = runBlocking {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        DesktopPaths.home.mkdirs()
        signedInMarker.createNewFile()
        val seen = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        fun reply(x: com.sun.net.httpserver.HttpExchange, type: String, body: ByteArray) {
            x.responseHeaders.add("Content-Type", type)
            x.sendResponseHeaders(200, body.size.toLong())
            x.responseBody.use { it.write(body) }
        }
        val started = System.currentTimeMillis()
        server.createContext("/") { x ->
            val path = x.requestURI.path
            seen.putIfAbsent(path, System.currentTimeMillis() - started)
            when (path) {
                "/a.wav" -> reply(x, "audio/wav", silentWav(seconds = 5))
                "/page" -> reply(x, "text/html", ("<script>const a=new Audio('/a.wav');a.onloadedmetadata=()=>fetch('/loaded');" +
                    "a.onplaying=()=>fetch('/playing');a.play().catch(e=>fetch('/refused?'+e.name))</script>").toByteArray())
                else -> reply(x, "text/plain", ByteArray(0))
            }
        }
        server.start()
        val endpoint = launchBrowser()
        val http = okhttp3.OkHttpClient()
        val sockets = mutableListOf<okhttp3.WebSocket>()
        try {
            val results = mutableMapOf<String, Boolean>()
            // Which way of keeping the window out of sight still lets sound load.
            for (way in listOf("minimised", "minimised+focus", "offscreen", "hidden+focus")) {
                seen.clear()
                val id = CdpBrowser.call(endpoint, "Target.createTarget", buildJsonObject { put("url", "about:blank"); put("newWindow", true) })["targetId"]!!.jsonPrimitive.content
                val window = CdpBrowser.call(endpoint, "Browser.getWindowForTarget", buildJsonObject { put("targetId", id) })["windowId"]!!
                val bounds = buildJsonObject { if (way == "offscreen") { put("left", -32000); put("top", -32000) } else put("windowState", "minimized") }
                CdpBrowser.call(endpoint, "Browser.setWindowBounds", buildJsonObject { put("windowId", window); put("bounds", bounds) })
                Thread.sleep(1_000)
                val opened = java.util.concurrent.CountDownLatch(1)
                val socket = http.newWebSocket(okhttp3.Request.Builder().url(endpoint.replace("http", "ws") + "/devtools/page/$id").build(), object : okhttp3.WebSocketListener() {
                    override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) = opened.countDown()
                })
                sockets += socket
                opened.await(10, java.util.concurrent.TimeUnit.SECONDS)
                if (way.endsWith("focus")) socket.send("""{"id":1,"method":"Emulation.setFocusEmulationEnabled","params":{"enabled":true}}""")
                // As the app leaves it: not on the screen, not on the taskbar.
                if (way.startsWith("hidden")) { assertTrue(hidePlayerWindow(endpoint) > 0, "a window to hide"); Thread.sleep(500) }
                socket.send("""{"id":2,"method":"Page.navigate","params":{"url":"http://127.0.0.1:${server.address.port}/page"}}""")
                repeat(80) { if (!seen.containsKey("/playing")) Thread.sleep(100) }
                val where = CdpBrowser.call(endpoint, "Browser.getWindowForTarget", buildJsonObject { put("targetId", id) })["bounds"]
                println("SOUND $way played=${seen.containsKey("/playing")} window=$where")
                results[way] = seen.containsKey("/playing")
                CdpBrowser.call(endpoint, "Target.closeTarget", buildJsonObject { put("targetId", id) })
            }
            assertTrue(results["minimised+focus"] == true, "sound in a hidden window, as the app keeps it: $results")
            assertTrue(results["hidden+focus"] == true, "sound in a window off the taskbar: $results")
        } finally {
            server.stop(0)
            signedInMarker.delete()
            sockets.forEach { it.close(1000, null) }
            runCatching { CdpBrowser.call(endpoint, "Browser.close") }
            awaitBrowserExit()
        }
    }

    private fun silentWav(seconds: Int): ByteArray {
        val rate = 8000
        val data = rate * seconds
        val b = java.nio.ByteBuffer.allocate(44 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(1).putInt(rate).putInt(rate).putShort(1).putShort(8)
        b.put("data".toByteArray()).putInt(data)
        repeat(data) { b.put(128.toByte()) }
        return b.array()
    }
}
