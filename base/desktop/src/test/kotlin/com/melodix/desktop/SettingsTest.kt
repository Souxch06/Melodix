package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import app.myspoti.api.AlbumRef
import app.myspoti.api.ArtistRef
import app.myspoti.api.ItemKind
import app.myspoti.api.Lyrics
import app.myspoti.api.LyricsLine
import app.myspoti.api.NowPlaying
import app.myspoti.api.PlayerRestrictions
import app.myspoti.api.PlayerState
import app.myspoti.api.Repeat
import app.myspoti.spotify.SpotifyApi
import app.myspoti.spotify.bridge.BridgeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Properties

class SettingsTest {
    // ── What counts as a listen ──

    private fun song(uri: String, ms: Long, kind: ItemKind = ItemKind.TRACK) = NowPlaying(kind, uri, null, "Titre $uri", listOf(ArtistRef("spotify:artist:1", "Artiste")), AlbumRef("spotify:album:1", "Album"), null, ms)
    private fun at(item: NowPlaying?, now: Long, pos: Long = 0, paused: Boolean = false) =
        PlayerState(item, null, isPaused = paused, isBuffering = false, positionMs = pos, timestampMs = now, speed = 1.0, shuffle = false, repeat = Repeat.OFF, restrictions = PlayerRestrictions())
    private fun counted(feed: ListenCounter.() -> Unit): List<Listen> = buildList { ListenCounter { add(it) }.feed() }

    @Test fun `a song counts after 30 s, or half of a short one`() {
        assertTrue(ListenCounter.counts(30_000, 200_000)); assertFalse(ListenCounter.counts(29_999, 200_000))
        assertTrue(ListenCounter.counts(20_000, 40_000)); assertFalse(ListenCounter.counts(19_999, 40_000))
        val a = song("a", 200_000)
        val b = song("b", 200_000)
        val list = counted { on(at(a, 0), 0); on(at(b, 40_000), 40_000); on(null, 60_000) }
        assertEquals(listOf("a" to 40_000L), list.map { it.uri to it.playedMs }, "b was only heard 20 s")
    }

    @Test fun `a pause and a sleeping PC are not listened to`() {
        val a = song("a", 200_000)
        // 20 s heard, an hour paused, then 5 s.
        assertEquals(0, counted { on(at(a, 0), 0); on(at(a, 20_000, 20_000, paused = true), 20_000); on(at(a, 3_620_000, 20_000), 3_620_000); on(null, 3_625_000) }.size)
        assertEquals(200_000, counted { on(at(a, 0), 0); on(null, 36_000_000) }.single().playedMs, "never more than the song")
    }

    @Test fun `a song on repeat counts each time, an advert never`() {
        val a = song("a", 100_000)
        assertEquals(2, counted { on(at(a, 0), 0); on(at(a, 100_000), 100_000); on(null, 200_000) }.size)
        assertEquals(1, counted { on(at(a, 0), 0); on(at(a, 50_000, 10_000), 50_000); on(null, 90_000) }.size, "going back is the same listen")
        assertEquals(0, counted { on(at(song("ad", 60_000, ItemKind.AD), 0), 0); on(null, 60_000) }.size)
    }

    private fun listen(day: LocalDate, title: String = "T", artists: List<String> = listOf("A"), minutes: Long = 3) =
        Listen(day.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), "spotify:track:$title", title, artists, "spotify:artist:1", "Album", "spotify:album:1", "", minutes * 60_000)

    @Test fun `history survives the file, a cut line included`(@TempDir dir: File) {
        val file = File(dir, "l.jsonl")
        val a = listen(LocalDate.of(2026, 1, 5), "Été \"1\"", listOf("A, B", "C"))
        ListenHistory(file).add(a)
        file.appendText("{\"at\":12,\"ti")
        val again = ListenHistory(file)
        assertEquals(listOf(a), again.all())
        assertTrue(again.clear()); assertEquals(0, again.all().size); assertFalse(file.exists())
    }

    @Test fun `ranking, streak and weeks`() {
        val today = LocalDate.of(2026, 1, 7) // a Wednesday
        val all = listOf(listen(today.minusDays(9), "Vieux"), listen(today.minusDays(2), "X", listOf("A", "B")), listen(today.minusDays(1), "X", listOf("A", "B")), listen(today.minusDays(1), "Y"))
        val s = statsOf(all, today.minusDays(7).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        assertEquals(3, s.count); assertEquals(9, s.minutes)
        assertEquals(listOf("X" to 2, "Y" to 1), s.songs.map { it.name to it.count })
        assertEquals(listOf("A" to 3, "B" to 2), s.artists.map { it.name to it.count })
        assertEquals("", s.artists[1].uri, "only the first artist's address is known")
        assertEquals(2, streakDays(all, today, ZoneOffset.UTC), "today is not over")
        assertEquals(0, streakDays(all, today.plusDays(1), ZoneOffset.UTC))
        val weeks = weeklyMinutes(all, today, ZoneOffset.UTC)
        assertEquals(LocalDate.of(2026, 1, 5) to 9L, weeks.last()); assertEquals(3L, weeks[6].second)
    }

    // ── Lyrics ──

    @Test fun `LRC lines, repeated choruses and timed words`() {
        val l = parseLrc("[ar:X]\n[00:10.50]Un\n[00:01.2][01:02.345] Deux \n[00:20.00] <00:20.10> Bon <00:20.60>jour<00:21.00> toi\n[00:30.00]\n[00:31.00]\n")
        assertEquals(listOf(1_200L, 10_500L, 20_000L, 30_000L, 62_345L), l.map { it.startMs })
        assertEquals("Bon jour toi", l[2].text)
        assertEquals(listOf(20_100L to "Bon ", 20_600L to "jour ", 21_000L to "toi"), l[2].words!!.map { it.startMs to it.text })
        assertNull(l[0].words)
    }

    @Test fun `LRCLIB only gives the same song, with times when it can`() {
        fun o(title: String, artist: String, seconds: Double, synced: String?) =
            Json.parseToJsonElement("""[{"trackName":"$title","artistName":"$artist","duration":$seconds,"plainLyrics":"a\nb","syncedLyrics":${synced?.let { "\"$it\"" }}}]""").jsonArray[0].jsonObject
        val best = lrclibBest(listOf(o("Déjà vu (Live)", "Beyoncé", 200.0, null), o("Deja Vu", "beyonce", 202.0, "[00:01.00]x"), o("Déjà Vu", "Autre", 200.0, "[00:01.00]y")), cleanTitle("Déjà Vu (feat. JAY-Z)"), "Beyoncé", 200)!!
        assertTrue(best.synced); assertEquals("x", best.lines.single().text)
        assertNull(lrclibBest(listOf(o("Déjà Vu", "Beyoncé", 230.0, null)), "Déjà Vu", "Beyoncé", 200), "another length is another cut")
        assertEquals(2, lrclibBest(listOf(o("Déjà Vu", "Beyoncé", 200.0, null)), "Déjà Vu", "Beyoncé", 200)!!.lines.size)
    }

    @Test fun `the second source is only asked when the first has no times`() = runBlocking {
        val timed = Lyrics(listOf(LyricsLine(1, null, "t")), true, null, "2", null, null, null)
        val plain = timed.copy(synced = false, provider = "1")
        var asked = 0
        suspend fun pick(a: Lyrics?, b: Lyrics?) = firstSynced(listOf({ asked++; a }, { asked++; b })) { it() }?.provider
        assertEquals("2", pick(plain, timed)); assertEquals("1", pick(plain, plain.copy(provider = "3"))); assertEquals("2", pick(null, timed))
        asked = 0
        pick(timed, plain); assertEquals(1, asked)
    }

    @Test fun `a translation keeps its lines`() =
        assertEquals(listOf("Bonjour", "Bien"), parseTranslation("""[[["Bonjour\n","Hello\n",null],["Bien","Good",null],[null,null,"x"]],null,"en"]"""))

    // ── Backup, updates, Windows ──

    @Test fun `a backup leaves accounts out and a restore keeps this PC's`(@TempDir dir: File) {
        val file = File(dir, "b.properties")
        writeBackup(file, Properties().apply { putAll(mapOf("theme" to "Nord", "discord.token" to "s3cret", "window.width" to "900", "lyrics.size" to "30")) })
        assertFalse("s3cret" in file.readText())
        val back = readBackup(file, Properties().apply { putAll(mapOf("theme" to "Noir", "window.width" to "1000", "tray.close" to "true")) })!!
        assertEquals(mapOf<Any, Any>("theme" to "Nord", "lyrics.size" to "30", "window.width" to "1000"), back.toMap())
        file.writeText("theme=Nord")
        assertNull(readBackup(file), "any other file is refused")
    }

    @Test fun `versions compare by number, and only Windows installers count`() {
        assertTrue(isNewer("1.0.10", "1.0.9")); assertTrue(isNewer("v1.1", "1.0.99")); assertFalse(isNewer("1.0.9", "1.0.9")); assertFalse(isNewer("1.0", "1.0.0"))
        fun release(tag: String, vararg files: String, pre: Boolean = false) = """{"tag_name":"$tag","draft":false,"prerelease":$pre,"body":"n","assets":[${
            files.joinToString { """{"name":"$it","size":5,"digest":"sha256:ab","browser_download_url":"https://github.com/Souxch06/Melodix/releases/download/$tag/$it"}""" }}]}"""
        assertNull(newestWindows("[${release("v1.0.1", "Melodix-1.0.1-ARMv8.apk")}]"))
        val r = newestWindows("[${release("v1.0.1", "M.apk", "Melodix-1.0.57.exe", "Melodix-1.0.57.msi")},${release("v1.0.0", "Melodix-1.0.9.msi")},${release("v9", "Melodix-9.0.0.msi", pre = true)}]")!!
        assertEquals("1.0.57", r.version); assertEquals("Melodix-1.0.57.msi", r.fileName); assertEquals("ab", r.sha256)
    }

    @Test fun `a second launch is sent to the first, and takes over once it closes`(@TempDir dir: File) {
        val called = java.util.concurrent.CountDownLatch(1)
        val first = SingleInstance(dir)
        assertTrue(first.claim { called.countDown() })
        assertFalse(SingleInstance(dir).claim {})
        assertTrue(called.await(2, java.util.concurrent.TimeUnit.SECONDS))
        first.closing()
        assertFalse(SingleInstance(dir).claim(waitMs = 300) {}, "the lock stays until the process ends")
    }

    @Test fun `the report holds no secret`(@TempDir dir: File) {
        File(dir, "desktop.log").writeText("targets=https://accounts.spotify.com/login?continue=abc&code=XYZ, https://open.spotify.com/\nAuthorization: Bearer BQabc.def\nmoi@exemple.fr sp_dc=AQB1\n12:00 ready")
        val text = writeReport(dir).readText()
        for (s in listOf("XYZ", "BQabc", "moi@", "AQB1")) assertFalse(s in text, "$s in $text")
        assertTrue("https://open.spotify.com/" in text); assertTrue("12:00 ready" in text)
    }

    @Test fun `the Run entry quotes a path with a space`() =
        assertTrue("\"Melodix\"=\"\\\"C:\\\\Users\\\\Jean Doe\\\\Melodix.exe\\\"\"\r\n" in runEntry("""C:\Users\Jean Doe\Melodix.exe"""), runEntry("""C:\Users\Jean Doe\Melodix.exe"""))

    @Test fun `the cover cache keeps the newest within its limit`(@TempDir dir: File) {
        val c = DiskCache(dir, 1_000)
        c.write("https://a/1", ByteArray(400) { 1 }); c.write("https://a/2", ByteArray(400)); c.write("https://a/3", ByteArray(400))
        dir.listFiles()!!.forEach { it.setLastModified(1_000) }
        assertEquals(1, c.read("https://a/1")!![0])
        c.prune()
        assertTrue(c.size() <= 750); assertNotNull(c.read("https://a/1"), "just seen"); assertNull(c.read("https://b"))
    }

    @Test fun `every accent can be read on the page`() = (Palette.map { it.second } + Accents).forEach { assertTrue(legible(it).luminance() >= 0.2f) }

    // ── The screens ──

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun `settings draw`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val offline = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("offline") }.build()
        val api = SpotifyApi(object : BridgeHost { override val messages = MutableSharedFlow<String>(); override suspend fun evaluate(script: String) {} }, scope, offline)
        var opened: DesktopRoute? = null
        val nav = Nav(api, Likes(api, scope), scope) { opened = it }
        val today = LocalDate.now()
        val heard = (0L..40).map { listen(today.minusDays(it), "Titre ${it % 7}", listOf("Artiste ${it % 4}"), 3 + it % 5) }
        val out = File("build/screens/settings").apply { mkdirs() }
        fun shot(name: String, width: Int = 1100, height: Int = 900, content: @Composable () -> Unit): ByteArray {
            val scene = ImageComposeScene(width, height, Density(1f)) {
                MaterialTheme(colorScheme = melodixScheme, typography = melodixType) {
                    CompositionLocalProvider(LocalNav provides nav) { Box(Modifier.fillMaxSize().background(Bg)) { WallpaperLayer(); content() } }
                }
            }
            var frame = 0L
            repeat(25) { scene.render(frame); frame += 16_000_000; Thread.sleep(10) }
            return scene.render(frame).encodeToData(EncodedImageFormat.PNG)!!.bytes.also { File(out, "$name.png").writeBytes(it); scene.close() }
        }
        val pages = settingsPages({}, {}, {})
        assertEquals(10, pages.size)
        try {
            val shots = mutableListOf(shot("hub") { SettingsScreen({}, {}, {}) })
            for (p in pages.filter { it.title != "Mises à jour" }) shots += shot(p.title, height = if (p.title == "Apparence") 1700 else 900) { SettingsPageScreen(p) {} }
            val now = System.currentTimeMillis()
            val words = parseLrc("[00:01.00]Première ligne\n[00:05.00]Une autre ligne\n[00:10.00]<00:10.00>Des <00:11.00>mots <00:30.00>un par un\n[00:40.00]\n[00:45.00]La ligne d’après")
            found[foundKey("spotify:track:P")] = Lyrics(words, true, null, "LRCLIB", null, null, null)
            val playing = object : app.myspoti.api.MyspotiApi by api {
                override val player = object : app.myspoti.api.Player by api.player { override val state = kotlinx.coroutines.flow.MutableStateFlow<PlayerState?>(at(song("spotify:track:P", 200_000), now, 12_000)) }
            }
            shots += shot("paroles", width = 640) { LyricsBody(playing, "spotify:track:P", Modifier.fillMaxSize()) }
            val photo = File(out, "photo.png")
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(3000, 2000, 1).apply { createGraphics().apply { paint = java.awt.GradientPaint(0f, 0f, java.awt.Color.ORANGE, 3000f, 2000f, java.awt.Color.BLUE); fillRect(0, 0, 3000, 2000) } }, "png", photo)
            runBlocking { setWallpaper(photo) }
            shots += shot("fond") { SettingsScreen({}, {}, {}) }
            removeWallpaper()
            assertEquals(0, DesktopPaths.home.listFiles()!!.count { it.name.startsWith("wallpaper") })
            shots += shot("stats-pleines", height = 1500) { StatsBody(heard) }
            chooseTheme(Themes.first { it.name == "Dracula rose" })
            shots += shot("theme", width = 480) { SettingsScreen({}, {}, {}) }
            assertEquals(shots.size, shots.map { it.contentHashCode() }.distinct().size)
        } finally { chooseTheme(Themes[0]); scope.cancel() }
        assertEquals(listOf("Taille du texte", "Taille des paroles"), searchSettings(pages, "TAILLE texte").map { it.second.title })
        assertTrue(searchSettings(pages, "demarrage").isNotEmpty(), "accents do not matter")
        assertEquals(0, searchSettings(pages, "  ").size)
    }
}
