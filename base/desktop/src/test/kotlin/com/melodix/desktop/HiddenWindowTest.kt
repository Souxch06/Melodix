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
        try {
            CdpBrowser.openMinimized(endpoint, "http://127.0.0.1:${server.address.port}/page")
            repeat(150) { if (!seen.containsKey("/playing")) Thread.sleep(100) }
            assertTrue(seen.containsKey("/playing"), "no sound after 15 s in a minimised window: $seen")
        } finally {
            server.stop(0)
            signedInMarker.delete()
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
