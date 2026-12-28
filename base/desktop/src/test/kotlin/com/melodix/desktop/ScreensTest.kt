package com.melodix.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import app.myspoti.api.Track
import app.myspoti.api.ArtistRef
import app.myspoti.api.AlbumRef
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.myspoti.api.HomeFeed
import app.myspoti.api.HomeFilter
import app.myspoti.api.Image
import app.myspoti.api.MediaCard
import app.myspoti.api.MediaKind
import app.myspoti.api.Shelf
import app.myspoti.spotify.SpotifyApi
import app.myspoti.spotify.bridge.BridgeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** Draws the signed-in screens without Spotify (pictures in build/screens) and checks the cover's colour. */
class ScreensTest {
    private class FakeHost : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
        override suspend fun evaluate(script: String) {
            sent += script
            val id = Regex("""Myspoti\.call\((\d+),""").find(script)?.groupValues?.get(1) ?: return
            messages.emit("""{"type":"result","id":$id,"ok":true,"value":null}""")
        }
    }

    private fun cover(rgb: Int, size: Int = 300) = java.awt.image.BufferedImage(size, size, java.awt.image.BufferedImage.TYPE_INT_RGB).also { img ->
        img.createGraphics().apply { color = java.awt.Color(rgb); fillRect(0, 0, size, size); color = java.awt.Color.DARK_GRAY; fillOval(70, 70, 160, 160) }
    }.let { img ->
        val out = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(img, "png", out)
        org.jetbrains.skia.Image.makeFromEncoded(out.toByteArray()).toComposeImageBitmap()
    }

    @Test fun `the accent is the cover's vivid colour, none for a grey cover`() {
        val red = accentFrom(IntArray(900) { 0xFF303030.toInt() } + IntArray(100) { 0xFFC02020.toInt() })!!
        assertTrue(red.red > red.green && red.red > red.blue)
        assertNull(accentFrom(IntArray(100) { 0xFF777777.toInt() }))
        // A few stray pixels do not decide.
        assertNull(accentFrom(IntArray(999) { 0xFF777777.toInt() } + intArrayOf(0xFF00FF00.toInt())))
    }

    @OptIn(InternalComposeUiApi::class)
    @Test fun `every tab and the full player draw`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val host = FakeHost()
        val offline = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("offline") }.build()
        val api = SpotifyApi(host, scope, offline)
        val colours = listOf(0x2E6FD8, 0xD8452E, 0x2ED873, 0xD8C22E, 0x9A2ED8, 0xD82E8B)
        colours.forEachIndexed { i, c -> covers["test:$i"] = cover(c) }
        covers["test:cover"] = cover(0x2E6FD8)
        fun card(i: Int, name: String) = MediaCard("spotify:playlist:$i", MediaKind.PLAYLIST, name, "Spotify", listOf(Image("test:${i % colours.size}", 640)))
        homeFeeds[HomeFilter.ALL.facet] = HomeFeed("Bonsoir", HomeFilter.entries, listOf(
            Shelf(null, null, List(7) { card(it, "Playlist $it") }, 7),
            Shelf(null, "Conçu pour vous", List(8) { card(it, "Mix $it") }, 8),
            Shelf(null, "Écoutés récemment", List(8) { card(it, "Album $it") }, 8),
        ))
        val now = System.currentTimeMillis()
        val scene = ImageComposeScene(1280, 800, Density(1f)) {
            MaterialTheme(colorScheme = melodixScheme, typography = melodixType) { Box(Modifier.fillMaxSize().background(Bg)) { AppRoot(api) } }
        }
        val out = File("build/screens").apply { mkdirs() }
        var frame = 0L
        fun shot(name: String): ByteArray {
            repeat(40) { scene.render(frame); frame += 16_000_000; Thread.sleep(10) }
            return scene.render(frame).encodeToData(EncodedImageFormat.PNG)!!.bytes.also { File(out, "$name.png").writeBytes(it) }
        }
        fun click(x: Float, y: Float) {
            scene.sendPointerEvent(PointerEventType.Press, Offset(x, y))
            scene.sendPointerEvent(PointerEventType.Release, Offset(x, y))
        }
        shot("start")
        host.messages.emit("""{"type":"ready"}""")
        shot("ready") // The app asks the page for its state (none here) before the one below comes.
        host.messages.emit(
            """{"type":"state","state":{"track":{"kind":"track","uri":"spotify:track:A","uid":"u","name":"Titre d’essai","durationMs":215000,
              |"image":"test:cover","artists":[{"uri":"spotify:artist:1","name":"Artiste"}]},"contextUri":"spotify:playlist:C","next":null,
              |"isPaused":true,"isBuffering":false,"positionMs":60000,"timestamp":$now,"restrictions":{}}}""".trimMargin(),
        )
        val shots = mutableListOf(shot("home"))
        // The tab bar is centred, 540 wide: Accueil, Bibliothèque, Effets, Paramètres, then the search circle.
        for ((name, x) in listOf("library" to 543f, "effects" to 660f, "settings" to 777f, "search" to 879f)) { click(x, 757f); shots += shot(name) }
        click(400f, 670f)
        shots += shot("player")
        click(850f, 580f)
        shots += shot("menu")
        fun press(key: Key) = appKeys!!(KeyEvent(key, KeyEventType.KeyDown))
        press(Key.Escape)
        assertTrue(shots.none { it === shots.last() && it.contentEquals(shot("closed")) }, "Escape closes the player")
        typing = false
        host.sent.clear()
        assertTrue(press(Key.Spacebar))
        shot("closed")
        assertTrue(host.sent.any { "player.resume" in it || "player.play" in it }, "space resumes: ${host.sent}")
        typing = true
        assertEquals(false, press(Key.Spacebar), "a space typed in a field stays there")
        assertEquals(shots.size, shots.map { it.contentHashCode() }.distinct().size, "each click shows another screen")
        scene.close()
        scope.cancel()
    }

    @OptIn(InternalComposeUiApi::class)
    @Test fun `a playlist page draws, wide and narrow`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val offline = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("offline") }.build()
        val api = SpotifyApi(FakeHost(), scope, offline)
        covers["test:cover"] = cover(0xD8452E)
        val songs = List(9) { Track("spotify:track:$it", "Un titre numéro $it", 200_000L + it * 7000, listOf(ArtistRef("spotify:artist:1", "Artiste")), AlbumRef("spotify:album:1", "Album", listOf(Image("test:cover", 300)))) }
        val nav = Nav(api, Likes(api, scope).apply { assume(songs.take(3)) }, scope) {}
        for ((name, width) in listOf("playlist" to 1280, "playlist-narrow" to 480)) {
            val scene = ImageComposeScene(width, 800, Density(1f)) {
                MaterialTheme(colorScheme = melodixScheme, typography = melodixType) {
                    CompositionLocalProvider(LocalNav provides nav) {
                        LazyColumn(Modifier.fillMaxSize().background(Bg)) {
                            item { CoverHead("test:cover", "Ma playlist", "Souxch", "9 titres", {}, {}, {}) }
                            items(songs) { TrackRowFull(it, it == songs[1], {}) }
                        }
                    }
                }
            }
            var frame = 0L
            repeat(20) { scene.render(frame); frame += 16_000_000; Thread.sleep(10) }
            val png = scene.render(frame).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File("build/screens").apply { mkdirs() }.resolve("$name.png").writeBytes(png)
            assertTrue(png.size > 10_000, "the page is not empty")
            scene.close()
        }
        scope.cancel()
    }
}
