package com.melodix.desktop

import app.myspoti.api.Track
import app.myspoti.api.PlayerState
import app.myspoti.host.cdp.CdpPageHost
import app.myspoti.ytmusic.Ytm
import app.myspoti.ytmusic.YtmAccount
import app.myspoti.ytmusic.YtmParse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.io.File

/**
 * The real site, signed out, in a Chrome already running with Spotify's window:
 * MELODIX_YTM_CDP=http://127.0.0.1:<port>, MELODIX_YTM_WINDOW=<script that opens its argument in that Chrome>.
 */
@EnabledIfEnvironmentVariable(named = "MELODIX_YTM_CDP", matches = ".+")
class YtmLiveTest {
    private val cdp = System.getenv("MELODIX_YTM_CDP").orEmpty()
    private fun window(url: String) { ProcessBuilder(System.getenv("MELODIX_YTM_WINDOW"), "--app=$url").inheritIO().start() }
    private fun urls() = Regex("\"url\":\\s*\"([^\"]+)\"").findAll(java.net.URL("$cdp/json/list").readText()).map { it.groupValues[1] }.toList()

    @Test fun `the sign-in opens in its own window and leaves Spotify's alone`() = runBlocking {
        val session = YtmSession({ cdp }, ::window)
        session.connect(ask = false)
        delay(3_000)
        assertEquals(YtmSession.Stage.OFF, session.stage, "a visitor is not asked anything")
        assertTrue(urls().none { "robots" in it })
        session.connect(ask = true)
        withTimeout(40_000) { while (urls().none { it.startsWith("https://accounts.google.com/") }) delay(300) }
        assertEquals(YtmSession.Stage.SIGN_IN, session.stage)
        assertTrue(urls().any { it.startsWith("https://open.spotify.com/") })
        delay(2_000)
        session.cancel()
        withTimeout(10_000) { while (urls().any { it.startsWith("https://accounts.google.com/") } || session.stage != YtmSession.Stage.OFF) delay(200) }
        assertTrue(urls().any { it.startsWith("https://open.spotify.com/") })
    }

    @Test fun `two songs play one after the other, minimised, and answer the controls`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        window("${Ytm.ORIGIN}/robots.txt")
        withTimeout(15_000) { while (urls().none { "robots" in it }) delay(200) }
        val host = CdpPageHost.connect(Ytm.ORIGIN, Ytm.HOME_URL, Ytm.SESSION_URLS, cdp)
        val window = host.send("Browser.getWindowForTarget", buildJsonObject {})["windowId"]!!
        host.send("Browser.setWindowBounds", buildJsonObject { put("windowId", window); put("bounds", buildJsonObject { put("windowState", "minimized") }) })
        val account = YtmAccount(host, host, OkHttpClient(), scope)
        account.open()
        withTimeout(30_000) { account.bridge.ready.first { it } }
        val player = ytmPlayer(account, scope)
        account.bridge.logger = { println("LIVE ${System.currentTimeMillis() % 1_000_000} $it") }
        scope.launch { account.page.state.collect { println("LIVE ${System.currentTimeMillis() % 1_000_000} $it") } }
        suspend fun heard(id: String, from: Long = 1_000): PlayerState = withTimeout(100_000) {
            player.state.first { it != null && it.item!!.uri.endsWith(id) && !it.isPaused && !it.isBuffering && it.positionMs > from }!!
        }
        suspend fun media() = host.send("Runtime.evaluate", buildJsonObject {
            put("expression", "document.visibilityState + ' ' + [...document.querySelectorAll('video')].map(v => v.paused + ' ' + v.volume + ' ' + v.muted).join()")
        }).toString()
        val ids = listOf("gAjR4_CbPpQ", "FGBhQbmPwH8")
        player.start(ids.map { Track("ytmusic:track:$it", it, 0, emptyList(), null) }, 0, null, null)
        println("LIVE first ${heard(ids[0])}\nLIVE ${media()}")
        player.setVolume(0.3)
        player.pause()
        withTimeout(5_000) { player.state.first { it!!.isPaused } }
        delay(2_000)
        assertTrue(player.state.value!!.isPaused)
        println("LIVE paused ${media()}")
        player.resume()
        heard(ids[0])
        player.seek(player.state.value!!.item!!.durationMs - 6_000)
        println("LIVE second ${heard(ids[1])}\nLIVE ${media()}")
        assertTrue("0.3" in media(), "the volume holds over the next song")
        player.pause()
        host.send("Page.close", buildJsonObject {})
        scope.cancel()
    }

    @Test fun `real answers read as shelves and results`() {
        val dir = File(System.getenv("MELODIX_YTM_ANSWERS") ?: return)
        fun read(name: String) = Json.parseToJsonElement(File(dir, "$name.json").readText())
        val shelves = YtmParse.home(read("home")).map { it.asShelf() }
        println("LIVE home " + shelves.map { "${it.title}: ${it.items.size} ${it.items.first()}" })
        assertTrue(shelves.isNotEmpty() && shelves.all { s -> s.items.all { it.images.isNotEmpty() } })
        val found = ytmResults(read("search").jsonObject)
        println("LIVE search " + found.map { it::class.simpleName + " " + it.uri })
        assertTrue(found.count { it is YtmParse.Item.Song } > 5)
    }
}
