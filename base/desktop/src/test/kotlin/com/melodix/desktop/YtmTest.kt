package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import app.myspoti.api.Album
import app.myspoti.api.AlbumRef
import app.myspoti.api.Artist
import app.myspoti.api.ArtistRef
import app.myspoti.api.Image
import app.myspoti.api.Playlist
import app.myspoti.api.Repeat
import app.myspoti.api.Track
import app.myspoti.spotify.SpotifyApi
import app.myspoti.spotify.bridge.BridgeHost
import app.myspoti.web.PageHost
import app.myspoti.web.PageState
import app.myspoti.web.SessionCookies
import app.myspoti.web.SyncPagePlayer
import app.myspoti.ytmusic.YtmAccount
import app.myspoti.ytmusic.YtmHomeParse
import app.myspoti.ytmusic.YtmParse.Item
import app.myspoti.ytmusic.YtmParse.RecommendationShelf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class YtmTest {
    /** The hidden page: plays what it is asked at once, unless [slow] or [broken]. */
    private class FakePage : SyncPagePlayer {
        override val ready = MutableStateFlow(true)
        override val adPlaying = MutableStateFlow(false)
        override val state = MutableStateFlow<PageState?>(null)
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        @Volatile var slow: CompletableDeferred<Unit>? = null
        @Volatile var broken = false
        fun say(id: String?, paused: Boolean = false, at: Long = 0, ended: Boolean = false) {
            state.value = PageState(id, paused, false, at, System.currentTimeMillis(), 200_000, ended = ended)
        }
        override suspend fun play(trackId: String, positionMs: () -> Long) {
            asked += "$trackId@${positionMs() / 1000}"
            slow?.await()
            check(!broken)
            say(trackId, at = positionMs())
        }
        override suspend fun pause() { say(state.value?.trackId, paused = true, at = state.value!!.positionMs) }
        override suspend fun resume() { say(state.value?.trackId, at = state.value!!.positionMs) }
        override suspend fun seek(positionMs: Long) { say(state.value?.trackId, at = positionMs) }
        override suspend fun release() { asked += "released" }
        override suspend fun reload() {}
    }

    private fun song(id: String, i: Int = 0) = Track("ytmusic:track:$id", "Titre $id", 200_000, listOf(ArtistRef("ytmusic:artist:UC1", "Artiste")),
        AlbumRef("ytmusic:album:MPREb_1", "Album", listOf(Image("test:$i", 300))))

    private fun player(page: FakePage, scope: CoroutineScope, radio: List<Track> = emptyList()) = YtmPlayer(page, {}, {}, { radio }, scope)

    private suspend fun YtmPlayer.playing(name: String) = withTimeout(3_000) { state.first { it?.item?.uri == "ytmusic:track:$name" && !it.isBuffering && !it.isPaused } }

    @Test fun `the queue is Melodix's own, and the radio follows its end`() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val page = FakePage()
        val p = player(page, scope, radio = listOf(song("c"), song("r")))
        p.start(listOf(song("a"), song("b"), song("c")), 1, "ytmusic:playlist:P", "Liste")
        p.playing("b")
        p.enqueue(listOf(song("x")), next = false)
        p.enqueue(listOf(song("y")), next = true)
        assertEquals(listOf("y", "x"), p.queue.value!!.queued.map { it.uri.substringAfterLast(':') })
        assertEquals(listOf("c"), p.queue.value!!.nextUp.map { it.uri.substringAfterLast(':') })
        page.say("b", ended = true)
        p.playing("y")
        p.next(); p.playing("x")
        p.next(); p.playing("c")
        // The last song: the radio adds only what the queue did not have.
        withTimeout(3_000) { p.queue.first { it!!.nextUp.map { n -> n.name } == listOf("Titre r") } }
        // An "ended" of a song already left moves nothing.
        page.say("x", ended = true)
        page.say("c", at = 1_000)
        p.playing("c")
        page.say("c", ended = true)
        p.playing("r")
        assertEquals(listOf("b@0", "y@0", "x@0", "c@0", "r@0"), page.asked.toList())
        scope.cancel()
    }

    @Test fun `repeat, shuffle and its undoing`() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val page = FakePage()
        val p = player(page, scope)
        val songs = ('a'..'z').map { song("$it") }
        p.start(songs, 0, null, null)
        p.playing("a")
        p.setShuffle(true)
        assertFalse(p.queue.value!!.nextUp.map { it.uri } == songs.drop(1).map { it.uri })
        p.setShuffle(false)
        assertEquals(songs.drop(1).map { it.uri }, p.queue.value!!.nextUp.map { it.uri })
        p.setRepeat(Repeat.TRACK)
        page.say("a", ended = true)
        withTimeout(3_000) { while (page.asked.count { it == "a@0" } < 2) kotlinx.coroutines.delay(10) }
        p.playing("a")
        p.setRepeat(Repeat.CONTEXT)
        p.skipTo(p.queue.value!!.nextUp.last())
        p.playing("z")
        page.say("z", ended = true)
        p.playing("a")
        scope.cancel()
    }

    @Test fun `a pause before the song is there holds, a failure stops`() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val page = FakePage().apply { slow = CompletableDeferred() }
        val p = player(page, scope)
        p.start(listOf(song("a"), song("b")), 0, null, null)
        withTimeout(3_000) { while ("a@0" !in page.asked) kotlinx.coroutines.delay(10) }
        p.pause()
        assertTrue(p.state.value!!.isPaused)
        assertTrue("released" in page.asked)
        page.slow = null
        p.resume()
        p.playing("a")
        page.broken = true
        p.next()
        withTimeout(3_000) { p.state.first { it!!.isPaused && it.item!!.name == "Titre b" } }
        p.lost()
        scope.cancel()
        assertTrue(runCatching { p.resume() }.isFailure, "a closed account says so instead of looking like it plays")
    }

    private class FakeWeb : PageHost, SessionCookies {
        override val messages = MutableSharedFlow<String>()
        override val loads = MutableSharedFlow<String>()
        override suspend fun evaluate(script: String) {}
        override suspend fun navigate(url: String) {}
        override suspend fun header(url: String) = "SAPISID=test"
        override suspend fun clear() {}
    }

    private fun account(scope: CoroutineScope, answer: (String) -> String) = FakeWeb().let { web ->
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val body = okio.Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(answer(body).toResponseBody("application/json".toMediaType())).build()
        }.build()
        YtmAccount(web, web, http, scope)
    }

    @Test fun `a library grid is read to its last page, without the site's liked songs card`() = runBlocking<Unit> {
        fun grid(vararg ids: String, next: String?) = ids.joinToString(",", """{"gridRenderer":{"items":[""", "]" + (next?.let { ""","continuations":[{"nextContinuationData":{"continuation":"$it"}}]""" } ?: "") + "}}") {
            """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"$it"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"VL$it","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}}}"""
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val account = account(scope) { body -> when {
            "two" in body -> grid("PL3", next = "two")
            "one" in body -> grid("PL2", "PL1", next = "two")
            else -> grid("LM", "PL1", next = "one")
        } }
        val seen = mutableListOf<List<String>>()
        account.cards("FEmusic_liked_playlists") { l -> seen += l.map { it.uri.substringAfterLast(':') } }
        assertEquals(listOf(listOf("PL1"), listOf("PL1", "PL2"), listOf("PL1", "PL2", "PL3")), seen)
        scope.cancel()
    }

    private object NoSpotify : BridgeHost {
        override val messages = MutableSharedFlow<String>()
        override suspend fun evaluate(script: String) {}
    }

    private fun cover(rgb: Int) = java.awt.image.BufferedImage(300, 300, java.awt.image.BufferedImage.TYPE_INT_RGB).let { img ->
        img.createGraphics().apply { color = java.awt.Color(rgb); fillRect(0, 0, 300, 300); color = java.awt.Color.DARK_GRAY; fillOval(70, 70, 160, 160) }
        val out = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(img, "png", out)
        org.jetbrains.skia.Image.makeFromEncoded(out.toByteArray()).toComposeImageBitmap()
    }

    @OptIn(InternalComposeUiApi::class)
    @Test fun `the pages draw`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val offline = OkHttpClient.Builder().addInterceptor { throw java.io.IOException("offline") }.build()
        val api = DesktopApi(SpotifyApi(NoSpotify, scope, offline), scope)
        val nav = Nav(api, Likes(api, scope), scope) {}
        listOf(0x2E6FD8, 0xD8452E, 0x2ED873, 0xD8C22E, 0x9A2ED8, 0xD82E8B).forEachIndexed { i, c -> covers["test:$i"] = cover(c) }
        fun images(i: Int) = listOf(Image("test:${i % 6}", 300))
        val songs = List(8) { song("s$it", it % 6).copy(name = "Un titre numéro $it") }
        val lists = List(8) { Item.PlaylistItem(Playlist("ytmusic:playlist:$it", "Playlist $it", null, "YouTube Music", images(it), 0)) }
        val albums = List(6) { Album("ytmusic:album:$it", "Album $it", listOf(ArtistRef("", "Artiste $it")), images(it), "album", "2024", 0) }
        val page = YtmPageState(account(scope) { "{}" }).apply {
            feeds[""] = YtmHomeParse.Page(listOf(
                RecommendationShelf("Réécouter", lists), RecommendationShelf("Sélection rapide", songs.map { Item.Song(it) }),
                RecommendationShelf("Albums pour vous", albums.map { Item.AlbumItem(it) }),
            ), listOf("Énergie", "Détente", "Concentration", "Sport").map { YtmHomeParse.Chip(it, YtmHomeParse.Browse(it), false) }, null, emptyMap())
        }
        val screens = mapOf<String, Pair<Int, @Composable () -> Unit>>(
            "ytm-connect" to (1280 to { YtmConnect(YtmSession.Stage.OFF, null, {}, {}, {}) }),
            "ytm-signin" to (480 to { YtmConnect(YtmSession.Stage.SIGN_IN, null, {}, {}, {}) }),
            "ytm-home" to (1280 to { YtmContent(page, {}) }),
            "ytm-home-narrow" to (480 to { YtmContent(page, {}) }),
            "ytm-artist" to (1280 to { YtmDetailContent("ytmusic:artist:1", YtmDetail("Artiste", "test:1", null, "Une biographie.", songs.take(3), albums, listOf(Artist("ytmusic:artist:2", "Proche", images(2)))), {}) }),
            "ytm-liked" to (1280 to { YtmDetailContent("ytmusic:playlist:LM", YtmDetail("Titres likés", null, null, "8 titres", songs), {}) }),
            "ytm-entry" to (480 to { Column { YtmEntry() } }),
        )
        for ((name, shot) in screens) {
            val scene = ImageComposeScene(shot.first, 800, Density(1f)) {
                MaterialTheme(colorScheme = melodixScheme, typography = melodixType) {
                    CompositionLocalProvider(LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Bg)) { shot.second() } }
                }
            }
            var frame = 0L
            repeat(20) { scene.render(frame); frame += 16_000_000; Thread.sleep(10) }
            val png = scene.render(frame).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File("build/screens").apply { mkdirs() }.resolve("$name.png").writeBytes(png)
            assertTrue(png.size > 5_000, "$name is not empty")
            scene.close()
        }
        scope.cancel()
    }
}
