package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.myspoti.api.*
import app.myspoti.spotify.SpotifyApi
import app.myspoti.spotify.bridge.BridgeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** Playlists, albums, the library, the queue and the Jam: their rules, then their screens (pictures in build/screens). */
class PlaylistsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @AfterEach fun end() = scope.cancel()

    private val colours = listOf(0x2E6FD8, 0xD8452E, 0x2ED873, 0xD8C22E, 0x9A2ED8, 0xD82E8B)
    private fun picture(rgb: Int, w: Int = 300, h: Int = 300): ByteArray {
        val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
        img.createGraphics().apply { color = java.awt.Color(rgb); fillRect(0, 0, w, h); color = java.awt.Color.DARK_GRAY; fillOval(w / 4, h / 4, w / 2, h / 2) }
        return java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
    }
    init { colours.forEachIndexed { i, c -> covers["p:$i"] = org.jetbrains.skia.Image.makeFromEncoded(picture(c)).toComposeImageBitmap() } }
    private fun art(i: Int) = listOf(Image("p:${i % colours.size}", 640))

    private fun song(i: Int, name: String = "Un titre numéro $i") =
        Track("spotify:track:$i", name, 200_000L + i * 7000, listOf(ArtistRef("spotify:artist:1", "Artiste $i")), AlbumRef("spotify:album:$i", "Album $i", art(i)), uid = "u$i")
    private fun playing(i: Int, kind: ItemKind = ItemKind.TRACK) =
        NowPlaying(kind, if (kind == ItemKind.EPISODE) "spotify:episode:$i" else "spotify:track:$i", "u$i", "Un titre numéro $i", listOf(ArtistRef("spotify:artist:1", "Artiste $i")), null, "p:${i % 6}", 215_000)
    private fun state(item: NowPlaying, positionMs: Long = 60_000, paused: Boolean = true, speed: Double = 1.0) =
        PlayerState(item, "spotify:playlist:C", "Ma playlist", isPaused = paused, isBuffering = false, positionMs = positionMs, timestampMs = 1_000, speed = speed, shuffle = false, repeat = Repeat.OFF, restrictions = PlayerRestrictions())

    private class Quiet : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
        override suspend fun evaluate(script: String) {
            val id = Regex("""Myspoti\.call\((\d+),""").find(script)?.groupValues?.get(1) ?: return
            messages.emit("""{"type":"result","id":$id,"ok":true,"value":null}""")
        }
    }

    /** An account with one playlist of its own; what is asked of it is kept in [asked], and [refuse] turns writes down. */
    private inner class Account(base: SpotifyApi) : MyspotiApi by base {
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        @Volatile var refuse = false
        var songs = List(9) { song(it) }
        fun write(what: String) { asked += what; if (refuse) error("refused") }
        val now = MutableStateFlow<PlayerState?>(state(playing(1)))
        val waiting = MutableStateFlow<Queue?>(Queue(playing(1), List(3) { playing(10 + it) }, List(8) { playing(20 + it) }))
        override val player = object : Player by base.player {
            override val state = now
            override val queue = waiting
            override suspend fun volume() = 0.6
            override suspend fun setVolume(level: Double) = write("volume")
            override suspend fun seek(positionMs: Long) = write("seek $positionMs")
            override suspend fun setSpeed(speed: Double) = write("speed $speed")
            override suspend fun play(contextUri: Uri, trackUri: Uri?, index: Int?, positionMs: Long?, order: List<Uri>?) = write("play $contextUri $trackUri $index ${order?.map { it.substringAfterLast(':') }}")
            override suspend fun moveInQueue(item: NowPlaying, target: NowPlaying, after: Boolean) = write("queue ${item.uid} ${target.uid} $after")
        }
        private val list = Playlist("spotify:playlist:C", "Ma playlist", "Pour la route", "Souxch", art(1), 9, editable = true, ownerUri = "spotify:user:me")
        override val playlists = object : Playlists by base.playlists {
            override suspend fun playlist(uri: Uri) = list
            override suspend fun tracks(uri: Uri, offset: Int, limit: Int) = Page(songs.drop(offset), offset, songs.size, null)
            override suspend fun sortedTracks(uri: Uri, sort: PlaylistSort, descending: Boolean) = songs
            override suspend fun moveTracks(uri: Uri, uids: List<String>, beforeUid: String?) = write("move $uids $beforeUid")
            override suspend fun access(uri: Uri) = PlaylistAccess.PUBLIC
            override suspend fun published(uri: Uri) = true
            override suspend fun recommended(uri: Uri, limit: Int, skip: List<Uri>) = List(3) { song(40 + it, "Une suggestion $it") }
        }
        override val users = object : Users by base.users { override suspend fun me() = Account("spotify:user:me", "me", "Souxch", emptyList(), true, "FR") }
        override val library = object : Library by base.library {
            override suspend fun contains(uris: List<Uri>) = uris.map { it.endsWith("2") }
            override suspend fun items(filter: LibraryFilter, sort: LibrarySort, folderUri: Uri?, offset: Int, limit: Int) = Page(
                List(14) { i ->
                    val kind = when { i == 2 -> MediaKind.FOLDER; i % 4 == 3 -> MediaKind.ARTIST; i % 3 == 0 -> MediaKind.ALBUM; else -> MediaKind.PLAYLIST }
                    LibraryItem("spotify:${kind.name.lowercase()}:$i", kind, if (kind == MediaKind.FOLDER) "Soirées" else "Élément $i", "Souxch", if (kind == MediaKind.FOLDER) emptyList() else art(i), i < 2, null, count = 4, ownerUri = "spotify:user:me")
                }, 0, 14, null)
        }
        override val catalog = object : Catalog by base.catalog {
            private fun album(i: Int) = Album("spotify:album:$i", "Album $i", listOf(ArtistRef("spotify:artist:1", "Artiste")), art(i), "album", "2023-05-${10 + i}", 5, "Label", listOf("© 2023 Label", "℗ 2023 Label"))
            override suspend fun album(uri: Uri) = album(1)
            override suspend fun albumTracks(uri: Uri, offset: Int, limit: Int) = Page(songs.take(5), 0, 5, null)
            override suspend fun discography(uri: Uri, offset: Int, limit: Int) = Page(List(9) { album(it) }, 0, 9, null)
        }
        val jamNow = MutableStateFlow<JamSession?>(null)
        override val jam = object : Jam by base.jam {
            override val session = jamNow
            override suspend fun availability() = JamAvailability.AVAILABLE
            override suspend fun refresh() {}
        }
        override val devices = object : Devices by base.devices {
            override val devices = MutableStateFlow(listOf(Device("1", "Salon", "SPEAKER", true, 0.4, false), Device("2", "Web", "COMPUTER", false, 1.0, true), Device("3", "Pixel", "SMARTPHONE", false, null, false)))
            override suspend fun refresh() {}
        }
    }

    private fun account() = Account(SpotifyApi(Quiet(), scope, okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("offline") }.build()))

    @OptIn(InternalComposeUiApi::class)
    private inner class Screen(api: MyspotiApi, width: Int = 1280, height: Int = 860, content: @Composable () -> Unit) {
        val opened = mutableListOf<DesktopRoute>()
        private val nav = Nav(api, Likes(api, scope), scope) { opened += it }
        val scene = ImageComposeScene(width, height, Density(1f)) {
            MaterialTheme(colorScheme = melodixScheme, typography = melodixType) { CompositionLocalProvider(LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Bg)) { content() } } }
        }
        private var frame = 0L
        fun shot(name: String? = null) {
            repeat(35) { scene.render(frame); frame += 16_000_000; Thread.sleep(8) }
            val png = scene.render(frame).encodeToData(EncodedImageFormat.PNG)!!.bytes
            assertTrue(png.size > 8_000, "$name is not empty")
            if (name != null) File("build/screens").apply { mkdirs() }.resolve("$name.png").writeBytes(png)
        }
        fun at(type: PointerEventType, x: Float, y: Float, button: PointerButton? = PointerButton.Primary) = scene.sendPointerEvent(type, Offset(x, y), button = if (type == PointerEventType.Move) null else button)
        fun click(x: Float, y: Float, button: PointerButton = PointerButton.Primary) { at(PointerEventType.Move, x, y); at(PointerEventType.Press, x, y, button); at(PointerEventType.Release, x, y, button) }
        fun drag(x: Float, from: Float, to: Float) {
            at(PointerEventType.Move, x, from); at(PointerEventType.Press, x, from)
            for (i in 1..12) { at(PointerEventType.Move, x, from + (to - from) * i / 12); scene.render(frame); frame += 16_000_000 }
            at(PointerEventType.Release, x, to)
        }
    }

    @Test fun `moves are said as Spotify takes them`() {
        val ids = listOf("a", "b", "c", "d")
        assertEquals(RowMove("a", "d"), rowMove(ids, listOf("b", "c", "a", "d"), "a"))
        assertEquals(RowMove("a", null), rowMove(ids, listOf("b", "c", "d", "a"), "a"))
        assertNull(rowMove(ids, ids, "b"))
        assertEquals(listOf("b", "a", "c", "d"), moved(ids, rowStep(ids, "b", -1)!!))
        assertEquals(listOf("a", "c", "b", "d"), moved(ids, rowStep(ids, "b", 1)!!))
        assertEquals(listOf("a", "b", "d", "c"), moved(ids, rowStep(ids, "c", 1)!!))
        assertNull(rowStep(ids, "a", -1))
        assertNull(rowStep(ids, "d", 1))
        assertEquals(ids, moved(ids, RowMove("a", "gone")))
        assertEquals(3, queueIds(listOf(playing(1), playing(1), playing(2)), "q").toSet().size)
    }

    @Test fun `lengths, dates, search and Jam codes`() {
        assertEquals("42 titres · 2 h 14 min", songsLength(42, (2 * 60 + 14) * 60_000L))
        assertEquals("1 titre · 3 min", songsLength(1, 200_000))
        assertEquals("5 titres", songsLength(5, null))
        assertEquals("12 mai 2023", longDate("2023-05-12T00:00:00Z"))
        assertEquals("2023", longDate("2023"))
        val songs = List(9) { song(it) }
        assertEquals(listOf(songs[3]), songs.matching(" ARTISTE 3 "))
        assertEquals(songs, songs.matching(" "))
        assertEquals("Ab_1-c", jamCode("Rejoins-moi : https://open.spotify.com/socialsession/Ab_1-c?si=x"))
        assertEquals("xyz", jamCode("spotify:socialsession:xyz"))
        assertNull(jamCode("https://open.spotify.com/playlist/xyz"))
        assertEquals("https://open.spotify.com/playlist/C", webAddress("spotify:playlist:C"))
    }

    @Test fun `a cover is a square JPEG Spotify takes`() {
        val jpeg = coverJpeg(picture(0x2E6FD8, 1600, 900))
        val made = org.jetbrains.skia.Image.makeFromEncoded(jpeg)
        assertEquals(640 to 640, made.width to made.height)
        assertTrue(jpeg.size <= 256 * 1024 && jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte())
        assertThrows(Exception::class.java) { coverJpeg("not a picture".toByteArray()) }
    }

    @Test fun `the sleep timer knows the end of the song`() {
        val item = playing(1)
        assertFalse(songOver(state(item, 100_000, paused = false), item.uri, 1_000))
        assertTrue(songOver(state(item, 100_000, paused = false), item.uri, 1_000 + 114_600))
        assertFalse(songOver(state(item, 214_900), item.uri, 1_000), "paused near the end, it waits")
        assertTrue(songOver(state(playing(2)), item.uri, 1_000), "the next song plays already")
        assertFalse(songOver(null, item.uri, 1_000))
    }

    @Test fun `a playlist of one's own - dragged, refused, sorted, picked`() {
        val api = account()
        Screen(api, height = 1400) { PlaylistScreen(api, "spotify:playlist:C", "Ma playlist", {}) }.run {
            shot("own-playlist")
            // The first row is at 647, its handle at 1194.
            api.refuse = true
            drag(1194f, 647f, 725f)
            shot("own-playlist-refused")
            assertEquals("move [u0] u2", api.asked.last())
            api.refuse = false
            drag(1194f, 647f, 725f)
            shot("own-playlist-moved")
            assertEquals(2, api.asked.count { it == "move [u0] u2" }, "refused, the row went back to its place: ${api.asked}")
            click(1070f, 583f); shot("own-playlist-sort"); click(1070f, 640f + 48f * 4); shot()
            click(300f, 647f); shot()
            assertTrue(api.asked.last().startsWith("play spotify:playlist:C spotify:track:"), api.asked.last())
            assertTrue(api.asked.last().endsWith("]"), "a sorted list plays in the order shown: ${api.asked.last()}")
            click(1205f, 583f); shot(); click(300f, 647f); click(300f, 717f); shot("own-playlist-picked")
            click(710f, 513f); shot("own-playlist-options")
            click(710f, 560f); shot("own-playlist-details")
            scene.close()
        }
    }

    @Test fun `the bars are dragged and wheeled, the queue is put in order`() {
        val api = account()
        Screen(api) { FullPlayer(api) {} }.run {
            shot()
            at(PointerEventType.Move, 500f, 638f); at(PointerEventType.Press, 500f, 638f); at(PointerEventType.Move, 640f, 638f)
            assertTrue(api.asked.none { it.startsWith("seek") }, "nothing is sent while it is dragged")
            shot("player-seeking")
            at(PointerEventType.Release, 640f, 638f); shot()
            assertEquals(1, api.asked.count { it.startsWith("seek 1") }, "one jump, to the middle: ${api.asked}")
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(640f, 751f), scrollDelta = Offset(0f, -1f)); shot()
            assertTrue("volume" in api.asked)
            click(640f, 828f); shot("player-queue")
            scene.close()
        }
        Screen(api, 640) { QueuePanel(api) }.run {
            shot(); drag(622f, 84f, 160f); shot()
            assertEquals("queue u10 u12 false", api.asked.last())
            scene.close()
        }
    }

    @Test fun `album, library, queue, devices and Jam draw`() {
        val api = account()
        Screen(api) { AlbumScreen(api, "spotify:album:1", {}) }.run { shot("album"); scene.sendPointerEvent(PointerEventType.Scroll, Offset(600f, 500f), scrollDelta = Offset(0f, 30f)); shot("album-end"); scene.close() }
        Screen(api) { LibraryScreen(api, {}, {}) }.run {
            shot("library-list")
            click(600f, 580f, PointerButton.Secondary); shot("library-menu"); click(200f, 40f); shot()
            click(1236f, 146f); shot("library-grid"); click(1236f, 146f); shot()
            scene.close()
        }
        Screen(api) { FullPlayer(api) {} }.run { shot("player"); scene.close() }
        api.now.value = state(playing(3, ItemKind.EPISODE), speed = 1.5)
        Screen(api) { FullPlayer(api) {} }.run { shot("player-podcast"); scene.close() }
        Screen(api, 640) { QueuePanel(api) }.run { shot("queue"); scene.close() }
        Screen(api, 640) { DevicesSheet(api) }.run { shot("devices"); scene.close() }
        Screen(api) { JamScreen(api, {}) }.run {
            shot("jam-none")
            api.jamNow.value = JamSession("1", "t", null, listOf(JamMember("spotify:user:me", "Souxch", "p:1", true), JamMember("spotify:user:x", "Camille", "p:2", false)), true, false)
            shot("jam"); scene.close()
        }
    }
}
