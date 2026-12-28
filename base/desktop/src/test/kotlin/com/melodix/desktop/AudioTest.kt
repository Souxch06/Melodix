package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import app.myspoti.api.ArtistRef
import app.myspoti.api.ItemKind
import app.myspoti.api.LocalFile
import app.myspoti.api.NowPlaying
import app.myspoti.api.Player
import app.myspoti.api.PlayerState
import app.myspoti.api.Repeat
import app.myspoti.api.Track
import app.myspoti.spotify.SpotifyApi
import app.myspoti.spotify.bridge.BridgeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Melodix's own sound: tags, matching, queue, the local server, and (with a Chrome and MELODIX_CHROME_TEST set) real playback. */
class AudioTest {
    private fun sample(name: String) = File(javaClass.getResource("/tags/$name")!!.toURI())

    private fun entry(name: String) = Entry(NowPlaying(ItemKind.TRACK, "melodix:local:$name", name, name, emptyList(), null, null, 1000), file = name)
    private fun LocalQueue.names() = queued.joinToString("") { it.uid } + "|" + upcoming.joinToString("") { it.uid }

    @Test fun `the tags and the cover of every kind of file are read`() {
        for (name in listOf("v3.mp3", "v4.mp3", "a.m4a", "a.flac", "a.opus", "a.ogg", "a.wav")) {
            val t = readTags(sample(name))
            assertEquals(listOf("Été_indien", "Joe_Dassin", "Le_Disque"), listOf(t.title, t.artist, t.album), name)
            val length = if (name == "a.wav") 500 else 3000
            assertTrue(abs(t.durationMs - length) < 200, "$name lasts ${t.durationMs}")
            val picture = readCover(sample(name))
            assertEquals(name.substringAfter('.') in listOf("mp3", "m4a", "flac"), t.hasCover, name)
            if (t.hasCover) assertEquals(40, org.jetbrains.skia.Image.makeFromEncoded(picture!!).width, name) else assertNull(picture)
        }
    }

    @Test fun `a broken or empty file goes by its name`(@TempDir dir: File) {
        val bytes = sample("v3.mp3").readBytes()
        for (cut in listOf(0, 5, 40, 300)) {
            val file = File(dir, "03 - Daft Punk - One More Time.mp3").apply { writeBytes(bytes.copyOf(cut)) }
            readCover(file)
            if (cut < 40) assertEquals("Daft Punk" to "One More Time", readTags(file).let { it.artist to it.title })
        }
        val random = java.util.Random(7)
        for (name in listOf("v3.mp3", "v4.mp3", "a.m4a", "a.flac", "a.opus", "a.ogg", "a.wav")) repeat(200) {
            val damaged = sample(name).readBytes().also { b -> repeat(20) { b[random.nextInt(minOf(b.size, 600))] = random.nextInt().toByte() } }
            val file = File(dir, "x.${name.substringAfter('.')}").apply { writeBytes(damaged) }
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(5)) { readTags(file); readCover(file) }
        }
        assertEquals("99 Luftballons", readTags(File(dir, "99 Luftballons.mp3").apply { writeText("") }).title)
    }

    private fun song(title: String, artist: String, seconds: Int, album: String = "") = LocalSong(title + artist + seconds, File("$title.mp3"), 0, Tags(title, artist, album, seconds * 1000L))

    @Test fun `a playlist's local row finds the user's file`() {
        val songs = listOf(song("Été indien", "Joe Dassin", 260), song("One More Time (feat. Romanthony)", "Daft Punk", 320), song("One More Time", "Autre", 320), song("Sans artiste", "", 100), song("Live", "X", 100), song("Live", "X", 200))
        fun find(uri: String) = songs.matching(LocalFile.track(uri)!!)
        assertEquals(songs[0], find("spotify:local:JOE+DASSIN::Ete+Indien+-+Remastered+2011:262"))
        assertEquals(songs[1], find("spotify:local:Daft+Punk:Discovery:One+More+Time:320"))
        assertEquals(songs[3], find("spotify:local:Quelqu%27un::Sans+artiste:0"))
        assertEquals(songs[5], find("spotify:local:X::Live:199"), "the nearest length")
        assertNull(find("spotify:local:Joe+Dassin::Ete+Indien:120"), "another version")
        assertNull(find("spotify:local:Johnny::Ete+Indien:260"), "another artist")
        assertNull(find("spotify:local::::0"))
    }

    @Test fun `search and order`() {
        val songs = listOf(song("Zèbre", "Anne", 1, "B"), song("abricot", "Zoé", 1, "A"), song("Été", "", 1))
        assertEquals(listOf("abricot", "Été", "Zèbre"), songs.shown("", LocalSort.TITLE).map { it.tags.title })
        assertEquals(listOf("Zèbre", "abricot", "Été"), songs.shown("", LocalSort.ARTIST).map { it.tags.title }, "unknown artists last")
        assertEquals(listOf("Zèbre"), songs.shown("anne zebre", LocalSort.TITLE).map { it.tags.title })
    }

    @Test fun `the queue goes on, back, repeats and shuffles`() {
        val list = "abcd".map { entry("$it") }
        val q = LocalQueue.of(list, 1, false, Repeat.OFF)
        assertEquals("|cd", q.names())
        val queued = q.copy(queued = listOf(entry("x")))
        assertEquals("x", queued.next()!!.current!!.uid)
        assertEquals("c", queued.next()!!.next()!!.current!!.uid, "the list goes on after a queued song")
        assertEquals("|cd", queued.next()!!.shuffled(true).shuffled(false).names(), "in its place too when the shuffle goes")
        assertEquals("a", q.previous()!!.current!!.uid)
        assertNull(q.previous()!!.previous())
        val end = q.jump("d")!!
        assertNull(end.next())
        assertEquals("a", end.copy(repeat = Repeat.CONTEXT).next()!!.current!!.uid)
        assertEquals("acd", q.shuffled(true).upcoming.map { it.uid }.sorted().joinToString(""))
        assertEquals("|dc", q.moved("d", "c", false).names())
        assertEquals("|cd", q.moved("d", "zz", false).names())
        assertEquals("|cxd", q.inserted(listOf(entry("x")), "d").names())
        assertEquals("|d", q.without(setOf("c")).names())
        assertEquals("a", LocalQueue.of(list, 0, true, Repeat.OFF).current!!.uid)
    }

    @Test fun `ranges, HLS addresses and stations`() {
        assertEquals(0L..99L, byteRange(null, 100))
        assertEquals(10L..99L, byteRange("bytes=10-", 100))
        assertEquals(10L..20L, byteRange("bytes=10-20", 100))
        assertEquals(90L..99L, byteRange("bytes=-10", 100))
        assertEquals(10L..99L, byteRange("bytes=10-5000", 100))
        for (bad in listOf("bytes=100-", "bytes=20-10", "bytes=-", "items=1-2")) assertNull(byteRange(bad, 100), bad)
        assertEquals(
            "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"<https://r.fr/a/key>\"\n#EXTINF:4,\n<https://r.fr/a/1.ts?x=1>\n<https://cdn.fr/2.ts>",
            hlsThrough("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:4,\n1.ts?x=1\nhttps://cdn.fr/2.ts", "https://r.fr/a/live.m3u8") { "<$it>" },
        )
        val s = RadioBrowser.stations(Json.parseToJsonElement("""[{"stationuuid":"u","name":" FIP ","url":"http://a/raw","url_resolved":"https://a/b.mp3","favicon":null,"tags":"jazz,rock","countrycode":"FR","codec":"MP3","bitrate":128},{"name":"x","url":"file:///etc/passwd"}]""") as JsonArray).single()
        assertEquals("FIP" to "https://a/b.mp3", s.name to s.stream)
        assertEquals("France · jazz, rock · MP3 128 kb/s", s.detail)
        assertEquals(listOf(s), RadioBrowser.stations(Json.parseToJsonElement(RadioBrowser.json(listOf(s))) as JsonArray))
        assertEquals(List(11) { 0f }, curve("n'importe quoi"))
    }

    private fun wav(file: File, seconds: Double, hz: Int, silentAfter: Double = seconds) {
        val rate = 16000
        val n = (seconds * rate).toInt()
        val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(n * 2)
        repeat(n) { i -> b.putShort(if (i > silentAfter * rate) 0 else (sin(2 * PI * hz * i / rate) * 12000).toInt().toShort()) }
        file.writeBytes(b.array())
    }

    @Test fun `the server gives the library's files and nothing else`(@TempDir dir: File) = runBlocking<Unit> {
        wav(File(dir, "a.wav"), 1.0, 440)
        File(dir, "secret.txt").writeText("no")
        LocalLibrary.folders.forEach(LocalLibrary::remove)
        LocalLibrary.add(listOf(dir))
        LocalLibrary.scan()
        val song = LocalLibrary.songs!!.single()
        fun ask(url: String, range: String? = null) = (URL(url).openConnection() as HttpURLConnection).apply { range?.let { setRequestProperty("Range", it) } }
        val good = AudioServer.file(song.id)
        assertTrue(song.file.readBytes().contentEquals(ask(good).inputStream.readBytes()))
        ask(good, "bytes=44-47").let { assertEquals(206, it.responseCode); assertEquals("bytes 44-47/${song.file.length()}", it.getHeaderField("Content-Range")); assertEquals(4, it.inputStream.readBytes().size) }
        assertEquals(416, ask(good, "bytes=999999999-").responseCode)
        val origin = AudioServer.root.removeSuffix("/").substringBeforeLast('/')
        for (bad in listOf("$origin/", "$origin/file/${song.id}", "$origin/x/file/${song.id}", AudioServer.file("nope"), AudioServer.file("../secret.txt"), AudioServer.file(File(dir, "secret.txt").path), "${AudioServer.root}stream/nope"))
            assertEquals(404, ask(bad).responseCode, bad)
        LocalLibrary.remove(dir)
    }

    private class FakeHost : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
        override suspend fun evaluate(script: String) {}
    }

    @Test fun `the pages draw`(@TempDir dir: File) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val api = SpotifyApi(FakeHost(), scope, okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("offline") }.build())
        val nav = Nav(api, Likes(api, scope), scope) {}
        for (name in listOf("v3.mp3", "a.flac", "a.ogg")) sample(name).copyTo(File(dir, name))
        wav(File(dir, "02 - Daft Punk - Voyager.wav"), 3.0, 440)
        fun shot(name: String, page: @Composable () -> Unit) {
            val scene = ImageComposeScene(1000, 900, Density(1f)) {
                MaterialTheme(colorScheme = melodixScheme, typography = melodixType) {
                    CompositionLocalProvider(LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Bg)) { page() } }
                }
            }
            var frame = 0L
            repeat(if (name.startsWith("radio")) 400 else 60) { scene.render(frame); frame += 16_000_000; Thread.sleep(10) }
            val png = scene.render(frame).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File("build/screens").apply { mkdirs() }.resolve("$name.png").writeBytes(png)
            assertTrue(png.size > 5_000, "$name is not empty")
            scene.close()
        }
        LocalLibrary.folders.forEach(LocalLibrary::remove)
        shot("local-none") { LocalFilesScreen {} }
        LocalLibrary.add(listOf(dir))
        shot("local") { LocalFilesScreen {} }
        shot("extras") { Column { LibraryExtras() } }
        shot("fx-off") { EffectsScreen() }
        Prefs.replaceAll(java.util.Properties().apply { put("fx.eq", "true"); put("fx.spatial", "true"); put("fx.curve", "5,4,2,-1,-2,-1,1,3,4,5,-4") })
        shot("fx-on") { EffectsScreen() }
        shot("radio") { RadioScreen {} }
        Prefs.replaceAll(java.util.Properties())
        scope.cancel()
    }

    @Test fun `Chrome plays, seeks, chains, equalises and streams`(@TempDir dir: File) = runBlocking<Unit> {
        assumeTrue(System.getenv("MELODIX_CHROME_TEST") != null)
        val port = java.net.ServerSocket(0).use { it.localPort }
        val chrome = ProcessBuilder(
            findBrowser(), "--headless=new", "--no-sandbox", "--user-data-dir=$dir/profile", "--remote-debugging-port=$port", "--remote-allow-origins=*",
            "--autoplay-policy=no-user-gesture-required", "about:blank",
        ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        val music = File(dir, "music").apply { mkdirs() }
        try {
            withTimeout(20_000) { while (runCatching { URL("http://127.0.0.1:$port/json/version").readText() }.isFailure) delay(200) }
            wav(File(music, "1 - un.wav"), 30.0, 1000)
            wav(File(music, "2 - deux.wav"), 8.0, 100)
            wav(File(music, "3 - trois.wav"), 12.0, 440, silentAfter = 1.0)
            LocalLibrary.folders.forEach(LocalLibrary::remove)
            LocalLibrary.add(listOf(music))
            LocalLibrary.scan()
            LocalAudio.browser = "http://127.0.0.1:$port"
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val spotify = SpotifyApi(FakeHost(), scope)
            val player: Player = DesktopPlayer(spotify.player, scope)
            suspend fun until(what: String, ok: (PlayerState) -> Boolean): PlayerState =
                runCatching { withTimeout(15_000) { player.state.first { it != null && ok(it) }!! } }.getOrElse { throw AssertionError("$what: ${player.state.value}") }
            suspend fun page(script: String) = LocalAudio.javaClass.getDeclaredField("page").apply { isAccessible = true }.get(LocalAudio).let { (it as AudioPage).run(script)!! }
            suspend fun time() = page("decks[cur].el.currentTime").toDouble()
            suspend fun loud(): Double {
                page("globalThis.probe ??= (() => { const a = ctx.createAnalyser(); a.fftSize = 8192; master.connect(a); return a })(); 1")
                delay(300)
                // The best of a few: a busy PC leaves holes in the sound.
                return (1..4).maxOf {
                    delay(200)
                    page("(() => { const s = new Float32Array(8192); probe.getFloatTimeDomainData(s); return Math.sqrt(s.reduce((t, v) => t + v * v, 0) / s.length) })()").toDouble()
                }
            }
            fun set(vararg fx: Pair<String, String>) { Prefs.replaceAll(java.util.Properties().apply { put("local.folders", music.path); fx.forEach { put(it.first, it.second) } }); Snapshot.sendApplyNotifications() }

            val songs = LocalLibrary.songs!!.shown("", LocalSort.TITLE).let { l -> listOf("un", "deux", "trois").map { t -> l.first { it.tags.title == t } } }
            LocalAudio.start(player, songs.map { it.entry() })
            until("plays") { it.item?.name == "un" && !it.isPaused && !it.isBuffering }
            assertEquals(LocalAudio, (player as DesktopPlayer).holder.value)
            assertEquals(30000, player.state.value!!.item!!.durationMs)
            delay(1200); val t1 = time(); delay(1000); val t2 = time()
            assertTrue(t1 > 0.8 && t2 - t1 in 0.7..1.4, "the time goes on: $t1 $t2")
            val plainLevel = loud()
            assertTrue(plainLevel > 0.1, "it is heard: $plainLevel")

            // The equaliser: 1 kHz down by 12 dB, then the same through the width and the volume.
            set("fx.eq" to "true", "fx.curve" to "0,0,0,0,0,-12,0,0,0,0,0"); delay(100)
            val cut = loud()
            assertTrue(cut / plainLevel in 0.2..0.32, "-12 dB at 1 kHz: $plainLevel $cut")
            set(); delay(500)
            assertTrue(abs(loud() / plainLevel - 1) < 0.05, "off: as it was")
            set("fx.spatial" to "true"); delay(500)
            assertTrue(abs(loud() / plainLevel - 1) < 0.05, "a mono song is not changed by the width: ${loud()}")
            player.setVolume(0.5); set("fx.speed" to "2.0"); delay(400)
            assertTrue(abs(loud() / plainLevel - 0.5) < 0.05, "half the volume")
            until("speed") { it.speed == 2.0 }
            val f1 = time(); delay(800); assertTrue(time() - f1 in 1.2..2.2, "twice as fast")
            set(); player.setVolume(1.0)

            player.pause(); until("pauses") { it.isPaused }
            val p1 = time(); delay(400); assertEquals(p1, time())
            player.seek(28500); delay(300); assertTrue(abs(time() - 28.5) < 0.1, "seek: ${time()}")
            player.resume()
            until("the next song follows") { it.item?.name == "deux" && !it.isBuffering && !it.isPaused }
            player.previous(); until("back") { it.item?.name == "un" && !it.isBuffering }

            // Crossfade: both songs are heard before the first ends.
            set("fx.crossfade" to "2")
            player.seek(27500)
            until("the next comes in early") { it.item?.name == "deux" && !it.isBuffering }
            assertEquals("false", page("decks[1-cur].el.paused").lowercase(), "the first is still there")
            delay(2500); assertEquals("true", page("decks[1-cur].el.paused"))
            set("fx.silence" to "true")

            player.next()
            until("trois") { it.item?.name == "trois" && !it.isBuffering }
            val before = System.currentTimeMillis()
            until("the end") { it.isPaused }
            assertTrue(System.currentTimeMillis() - before < 9_000, "11 s of silence hurried through")
            set()
            player.resume(); until("again") { !it.isPaused && !it.isBuffering && it.item?.name == "trois" }

            // A radio, through the local server: a real one when the network allows it.
            val radio = java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))
            val mp3 = File(dir, "r.mp3").also { f -> ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=440:d=60", "-b:a", "128k", f.path).start().waitFor() }.readBytes()
            val calls = java.util.concurrent.atomic.AtomicInteger()
            Thread {
                runCatching {
                    while (true) radio.accept().let { s ->
                        Thread { runCatching { s.use {
                            calls.incrementAndGet()
                            s.getInputStream().read(ByteArray(4096))
                            val out = s.getOutputStream()
                            out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nicy-name: x\r\n\r\n".toByteArray())
                            mp3.toList().chunked(16_000).forEach { out.write(it.toByteArray()); out.flush(); Thread.sleep(700) }
                        } } }.apply { isDaemon = true }.start()
                    }
                }
            }.apply { isDaemon = true }.start()
            LocalAudio.start(player, listOf(RadioStation("r", "Essai", "http://127.0.0.1:${radio.localPort}/live", "", "", "FR", "", 0).entry()))
            until("radio") { it.item?.name == "Essai" && !it.isBuffering && !it.isPaused }
            delay(1500); assertTrue(time() > 1 && loud() > 0.03, "radio is heard: ${time()} ${loud()}")
            assertFalse(player.state.value!!.restrictions.canSeek)
            player.pause(); delay(300); player.resume()
            until("radio again") { !it.isPaused && !it.isBuffering }
            assertEquals(2, calls.get(), "a new connection, not the past")
            if (System.getenv("MELODIX_CHROME_TEST") == "net") {
                LocalAudio.start(player, listOf(RadioBrowser.search("fip", "FR").first { "m3u8" in it.stream }.entry()))
                until("HLS") { it.item?.name != "Essai" && !it.isBuffering && !it.isPaused }
                delay(3000); assertTrue(time() > 1 && loud() > 0.0001, "HLS is heard: ${time()} ${loud()}")
            }

            // A row of a Spotify playlist.
            assertTrue(player.playLocalMatch(Track("spotify:local:::deux:8", "deux", 8000, emptyList<ArtistRef>(), null)))
            until("the match plays under its row's address") { it.item?.uri == "spotify:local:::deux:8" && !it.isBuffering }
            assertFalse(player.playLocalMatch(Track("spotify:local:::rien:8", "rien", 8000, emptyList(), null)))

            // The tab is lost (Chrome restarted, sign-out): paused, then it goes on from there.
            delay(1500)
            val port2 = LocalAudio.browser!!
            LocalAudio.javaClass.getDeclaredField("page").apply { isAccessible = true }.get(LocalAudio).let { (it as AudioPage).run("1"); val f = AudioPage::class.java.getDeclaredField("socket").apply { isAccessible = true }; (f.get(it) as okhttp3.WebSocket).cancel() }
            until("lost") { it.isPaused }
            assertEquals(port2, LocalAudio.browser)
            player.resume(); until("found again") { !it.isPaused && !it.isBuffering }
            assertTrue(time() > 1.2, "where it was: ${time()}")
            val tabs = URL("$port2/json/list").readText()
            assertNotNull(tabs)
            assertFalse(Regex("\"type\":\\s*\"page\",\\s*\"url\":\\s*\"http://127").containsMatchIn(tabs), "not a tab CdpHost could take: $tabs")
            player.release(); assertTrue(LocalAudio.state.value!!.isPaused)
            scope.cancel()
        } finally {
            LocalLibrary.folders.forEach(LocalLibrary::remove)
            chrome.destroy(); chrome.waitFor()
        }
    }
}
