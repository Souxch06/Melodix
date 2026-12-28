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
import androidx.compose.ui.input.pointer.PointerButtons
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
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** The search, artist, podcast, people and home pages over made-up answers (pictures in build/screens). */
class BrowseTest {
    private object SilentHost : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
        override suspend fun evaluate(script: String) {
            val id = Regex("""Myspoti\.call\((\d+),""").find(script)?.groupValues?.get(1) ?: return
            messages.emit("""{"type":"result","id":$id,"ok":true,"value":null}""")
        }
    }

    private val colours = listOf(0x2E6FD8, 0xD8452E, 0x2ED873, 0xD8C22E, 0x9A2ED8, 0xD82E8B)
    private fun pic(i: Int) = listOf(Image("test:b${i % colours.size}", 640))
    private fun track(i: Int) = Track("spotify:track:$i", "Un titre numéro $i", 200_000L + i * 7000, listOf(ArtistRef("spotify:artist:1", "Artiste")), AlbumRef("spotify:album:1", "Album", pic(i)))
    private fun album(i: Int, type: String = "ALBUM") = Album("spotify:album:$i", "Sortie $i", listOf(ArtistRef("spotify:artist:1", "Artiste")), pic(i), type, "202${i % 7}-03-1${i % 9}", 10)
    private fun artist(i: Int) = Artist("spotify:artist:$i", "Artiste $i", pic(i))
    private fun playlist(i: Int) = Playlist("spotify:playlist:$i", "Playlist $i", null, "Spotify", pic(i), 30, isBlend = true)
    private fun episode(i: Int) = Episode(
        "spotify:episode:$i", "Épisode $i : une histoire", "Une description de l’épisode qui prend bien plus d’une ligne quand on la laisse courir. Voir https://open.spotify.com/show/7?si=x et https://exemple.fr.\n".repeat(3),
        3_900_000, "2026-03-1${i % 9}T00:00:00Z", pic(i), AlbumRef("spotify:show:1", "Le podcast"), if (i == 1) 1_500_000 else 0, i == 2, false, true, null,
    )
    private fun card(i: Int, kind: MediaKind = MediaKind.PLAYLIST) = MediaCard("spotify:${kind.name.lowercase()}:$i", kind, "${kindLabel(kind)} $i", "Par quelqu’un", pic(i))
    private fun <T> page(items: List<T>, offset: Int = 0, total: Int = items.size) = Page(items, offset, total, (offset + items.size).takeIf { it < total })

    private val banned = mutableListOf<Boolean>()
    private val usersAsked = mutableListOf<Int>()
    private val played = mutableListOf<String>()

    private fun fake(base: MyspotiApi): MyspotiApi = object : MyspotiApi by base {
        override val player = object : Player by base.player {
            override suspend fun play(contextUri: Uri, trackUri: Uri?, index: Int?, positionMs: Long?, order: List<Uri>?) { played += "$contextUri $trackUri $positionMs" }
        }
        override val library = object : Library by base.library {
            override suspend fun contains(uris: List<Uri>) = uris.map { it.endsWith("1") }
        }
        override val search = object : Search by base.search {
            override suspend fun all(query: String, limit: Int) = SearchResults(page(List(limit) { track(it) }), page(List(limit) { artist(it) }), page(List(limit) { album(it) }), page(List(limit) { playlist(it) }))
            override suspend fun shows(query: String, offset: Int, limit: Int) = page(List(limit) { card(it, MediaKind.SHOW) })
            override suspend fun episodes(query: String, offset: Int, limit: Int) = page(List(limit) { episode(it) })
            override suspend fun suggestions(query: String, limit: Int) = listOf("daft punk", "daft punk one more time", "daft")
            override suspend fun recent() = List(4) { card(it, MediaKind.ALBUM) }
            override suspend fun users(query: String, offset: Int, limit: Int) = page(List(minOf(30, 95 - offset)) { card(offset + it, MediaKind.USER) }, offset, 95).also { usersAsked += offset }
        }
        override val home = object : Home by base.home {
            override suspend fun categories() = List(17) { Category("spotify:page:$it", "Catégorie $it", pic(it), listOf("#1E3264", "#E8115B", "#DC148C", "#F0E68C")[it % 4]) }
            override suspend fun category(uri: Uri) = BrowsePage(uri, "Pop", List(4) { s -> Shelf(null, "Étagère $s", List(12) { card(it + s) }, 12) })
            override suspend fun whatsNewFeed(offset: Int, limit: Int, content: WhatsNewContent) = page(List(8) {
                val state = if (it < 3) WhatsNewState.NEW else WhatsNewState.SEEN
                if (it % 3 == 1) WhatsNewItem("$it", state, episode = episode(it)) else WhatsNewItem("$it", state, album = album(it, "SINGLE"))
            })
        }
        override val catalog = object : Catalog by base.catalog {
            override suspend fun artistPage(uri: Uri) = ArtistPage(artist(1).copy(monthlyListeners = 12_345_678, verified = true), "Une biographie. ".repeat(90), if (uri.endsWith("2")) emptyList() else pic(1), List(10) { TopTrack(track(it), 1_234_567_890L / (it + 1)) }, List(3) { album(it) }, List(6) { album(it) }, List(8) { artist(it) })
            override suspend fun discography(uri: Uri, offset: Int, limit: Int) = page(List(limit) { album(offset + it, if (it % 2 == 0) "SINGLE" else "ALBUM") }, offset, 120)
        }
        override val podcasts = object : Podcasts by base.podcasts {
            override suspend fun show(uri: Uri) = Show(uri, "Le podcast", "Radio Test", "Une description. ".repeat(60), pic(3), false, 4.7, listOf("Histoire", "Société"))
            override suspend fun episodes(uri: Uri, offset: Int, limit: Int) = page(List(minOf(limit, 120 - offset)) { episode(offset + it) }, offset, 120)
            override suspend fun episode(uri: Uri) = episode(1)
            override suspend fun savedEpisodes(offset: Int, limit: Int) = page(List(5) { episode(it) })
            override suspend fun audiobook(uri: Uri) = Audiobook(uri, "Un livre", listOf("Une autrice"), listOf("Un lecteur"), "Résumé. ".repeat(20), pic(4), 12)
            override suspend fun chapters(uri: Uri, offset: Int, limit: Int) = page(List(12) { episode(it).copy(uri = "spotify:chapter:$it", name = "Chapitre $it") })
        }
        override val users = object : Users by base.users {
            override suspend fun me() = Account("spotify:user:moi", "moi", "Moi", pic(0), true, "FR")
            override suspend fun profile(userUri: Uri) = UserProfile(userUri, "Camille", emptyList(), 12, 1, List(5) { playlist(it) })
            override suspend fun isFollowing(userUris: List<Uri>) = listOf(false)
            override suspend fun isBlocked(userUri: Uri) = false
            override suspend fun top(range: TimeRange, limit: Int) = TopContent(List(4) { artist(it) }, List(4) { track(it) })
            override suspend fun history() = emptyList<HistoryEntry>()
            override suspend fun followers(userUri: Uri) = List(6) { UserRef("spotify:user:$it", "Ami $it", null) }
            override suspend fun friendActivity() = List(5) { i ->
                FriendActivity(UserRef("spotify:user:$i", "Ami $i", null), track(i), "spotify:playlist:1", System.currentTimeMillis() - i * 3_000_000L, "Une playlist", "test:b$i")
            }
        }
        override val playlists = object : Playlists by base.playlists {
            override suspend fun mine() = List(3) { playlist(it) }
            override suspend fun playlist(uri: Uri) = playlist(uri.substringAfterLast(':').toInt())
        }
        override val recents = object : Recents {
            override suspend fun recentEntries(offset: Int, limit: Int): Page<RecentEntry> {
                fun item(i: Int, kind: MediaKind) = RecentItem("spotify:${kind.name.lowercase()}:$i", kind, "${kindLabel(kind)} $i", "Quelqu’un", pic(i), playedAtMs = System.currentTimeMillis() - i / 3 * 86_400_000L)
                return page(List(6) { g -> listOf(RecentEntry(item(g, MediaKind.PLAYLIST), childrenGroup = "$g", groupCount = 2)) + List(2) { RecentEntry(item(g * 3 + it, MediaKind.TRACK), group = "$g") } }.flatten())
            }
        }
        override val extras = object : TrackExtras by base.extras {
            override suspend fun isArtistBanned(artistUris: List<Uri>) = listOf(false)
            override suspend fun setArtistBanned(artistUri: Uri, banned: Boolean) { this@BrowseTest.banned += banned }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val offline = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("offline") }.build()
    private val api = fake(SpotifyApi(SilentHost, scope, offline))
    private val opened = mutableListOf<DesktopRoute>()

    init {
        colours.forEachIndexed { i, c ->
            val img = java.awt.image.BufferedImage(300, 300, java.awt.image.BufferedImage.TYPE_INT_RGB)
            img.createGraphics().apply { color = java.awt.Color(c); fillRect(0, 0, 300, 300); color = java.awt.Color.DARK_GRAY; fillOval(70, 70, 160, 160) }
            val out = java.io.ByteArrayOutputStream()
            javax.imageio.ImageIO.write(img, "png", out)
            covers["test:b$i"] = org.jetbrains.skia.Image.makeFromEncoded(out.toByteArray()).toComposeImageBitmap()
        }
    }

    private inner class Stage(private val name: String, width: Int = 1280, height: Int = 900, content: @Composable () -> Unit) {
        private val scene = ImageComposeScene(width, height, Density(1f)) {
            MaterialTheme(colorScheme = melodixScheme, typography = melodixType) {
                CompositionLocalProvider(LocalNav provides Nav(api, Likes(api, scope), scope) { opened += it }) { Box(Modifier.fillMaxSize().background(Bg)) { content() } }
            }
        }
        private var frame = 0L

        fun shot(suffix: String = ""): ByteArray {
            repeat(50) { scene.render(frame); frame += 16_000_000; Thread.sleep(8) }
            val png = scene.render(frame).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File("build/screens").apply { mkdirs() }.resolve("browse-$name$suffix.png").writeBytes(png)
            assertTrue(png.size > 10_000, "$name is not empty")
            return png
        }

        @OptIn(InternalComposeUiApi::class)
        fun click(x: Float, y: Float, button: PointerButton = PointerButton.Primary) {
            val at = Offset(x, y)
            scene.sendPointerEvent(PointerEventType.Move, at)
            scene.sendPointerEvent(PointerEventType.Press, at, buttons = PointerButtons(isPrimaryPressed = button == PointerButton.Primary, isSecondaryPressed = button == PointerButton.Secondary), button = button)
            scene.sendPointerEvent(PointerEventType.Release, at, button = button)
        }

        fun scroll(by: Float) = repeat(6) { scene.sendPointerEvent(PointerEventType.Scroll, Offset(400f, 500f), scrollDelta = Offset(0f, by)); scene.render(frame); frame += 16_000_000 }

        fun close() = scene.close()
    }

    @Test fun `the pages draw`() {
        val pages: Map<String, @Composable () -> Unit> = mapOf(
            "category" to { (categoryPage("spotify:page:1", "Pop")).content {} },
            "artist-no-header" to { ArtistScreen(api, "spotify:artist:2", {}, {}) },
            "discography" to { discographyPage("spotify:artist:1", "Artiste", "Albums").content {} },
            "show" to { ShowScreen(api, "spotify:show:1") {} },
            "episode" to { episodePage("spotify:episode:1").content {} },
            "saved-episodes" to { savedEpisodesPage.content {} },
            "audiobook" to { AudiobookScreen(api, "spotify:audiobook:1") {} },
            "user" to { UserScreen(api, "spotify:user:2", {}, {}) },
            "followers" to { followPage("spotify:user:2", true).content {} },
            "friends" to { friendsPage.content {} },
            "blends" to { blendPage.content {} },
            "whats-new" to { whatsNewPage.content {} },
            "recents" to { RecentsScreen(api, {}, {}) },
            "profile" to { ProfileScreen(api, {}, {}) },
        )
        for ((name, page) in pages) Stage(name, content = page).run { shot(); close() }
        Stage("artist-narrow", 480) { ArtistScreen(api, "spotify:artist:1", {}, {}) }.run { shot(); close() }
        scope.cancel()
    }

    @Test fun `an artist's page scrolls through everything`() {
        Stage("artist") { ArtistScreen(api, "spotify:artist:1", {}, { opened += it }) }.run {
            shot()
            scroll(20f); shot("-2")
            scroll(200f); shot("-3")
            close()
        }
        Stage("artist-menu") { ArtistScreen(api, "spotify:artist:1", {}, {}) }.run {
            shot(); click(358f, 427f); shot(); click(420f, 580f); shot("-after")
            assertEquals(listOf(true), banned, "« Ne plus jouer cet artiste » is told to Spotify")
            close()
        }
        scope.cancel()
    }

    @Test fun `search starts with the categories, then answers, then pages one kind`() {
        forgetSearches()
        Stage("search") { SearchScreen(api) { opened += it } }.run {
            shot("-start")
            click(150f, 560f); shot()
            assertTrue(opened.isNotEmpty(), "a category opens")
            close()
        }
        Stage("search-all") { SearchTyped("daft punk") }.run {
            shot()
            click(300f, 330f)
            shot("-played")
            assertEquals("spotify:track:0 null null", played.lastOrNull())
            close()
        }
        startSearch("camille", SearchKind.USERS)
        Stage("search-users") { SearchScreen(api) {} }.run {
            shot()
            assertTrue(usersAsked.size in 1..2, "only what is near the screen: $usersAsked")
            repeat(8) { scroll(100f); shot() }
            assertEquals(listOf(0, 30, 60, 90), usersAsked, "every page, each once")
            close()
        }
        forgetSearches()
        scope.cancel()
    }

    @Composable private fun SearchTyped(text: String) { androidx.compose.runtime.remember { startSearch(text) }; SearchScreen(api) { opened += it } }

    @Test fun `home draws its skeleton, its chips and its menus`() {
        val chips = listOf(HomeChip("music-chip", "Musique", listOf(HomeChip("music-following", "Abonnements"))), HomeChip("podcasts-chip", "Podcasts"))
        val feed = HomeFeed("Bonsoir", HomeFilter.entries, listOf(Shelf(null, null, List(7) { card(it) }, 7), Shelf(null, "Conçu pour vous", List(8) { card(it) }, 8), Shelf(null, "Vos podcasts", List(8) { card(it, MediaKind.SHOW) }, 8)), chips)
        assertEquals(listOf("Tout", "Musique", "Podcasts"), homeChips(feed, "").map { it.label })
        assertEquals(listOf("Tout", "Musique", "Abonnements", "Podcasts"), homeChips(feed, "music-following").map { it.label })
        assertEquals(listOf("Tout", "Musique", "Podcasts", "Livres audio"), homeChips(feed.copy(chips = emptyList()), "").map { it.label })
        Stage("home-skeleton") { HomeContent(null, homeChips(null, ""), "", false, {}, {}, {}) }.run { shot(); close() }
        Stage("home") { HomeContent(feed, homeChips(feed, "music-chip"), "music-chip", false, {}, {}, {}) }.run {
            val plain = shot()
            click(150f, 450f, PointerButton.Secondary)
            assertFalse(plain.contentEquals(shot("-card-menu")), "a right click opens the card's menu")
            close()
        }
        Stage("home2") { HomeContent(feed, homeChips(feed, ""), "", false, {}, {}, {}) }.run { click(1238f, 44f); shot("-profile-menu"); close() }
        scope.cancel()
    }

    @Test fun `a list asks for its next page once, and again after a failure`() = runBlocking {
        val asked = mutableListOf<Int>()
        var broken = true
        val pages = PageLoader<Int> { offset ->
            asked += offset
            if (offset == 2 && broken) { broken = false; error("offline") }
            Page(listOf(offset, offset + 1), offset, 6, (offset + 2).takeIf { it < 6 })
        }
        pages.more(); pages.more()
        assertTrue(pages.failed)
        repeat(5) { pages.more() }
        assertEquals(listOf(0, 2, 2, 4), asked)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), pages.items)
        assertTrue(pages.done)
    }

    @Test fun `the oldest episodes come first, page by page`() = runBlocking {
        val all = (1..7).toList()
        val got = mutableListOf<List<Int>>()
        loadPages({ offset -> oldestFirst(offset, 3) { o, l -> Page(all.drop(o).take(l), o, all.size, null) } }) { got += it }
        assertEquals(listOf(listOf(7, 6, 5), listOf(4, 3, 2), listOf(1)), got)
        assertEquals(emptyList<Int>(), oldestFirst(0, 3) { o, _ -> Page(emptyList<Int>(), o, 0, null) }.items)
    }

    @Test fun `dates, lengths and links read as they should`() {
        assertEquals("12 mars 2026", frDate("2026-03-12T00:00:00Z"))
        assertEquals("2024", frDate("2024"))
        assertEquals("", frDate("bientôt"))
        assertEquals("45 min", frLength(2_700_000))
        assertEquals("1 h 05 min", frLength(3_900_000))
        assertEquals("il y a 5 min", ago(0, 300_000))
        assertEquals("il y a 2 j", ago(0, 2 * 86_400_000L))
        assertEquals("https://open.spotify.com/album/1", shareLink("spotify:album:1"))
        assertNull(shareLink("spotify:collection:tracks"))
        assertEquals("spotify:show:7", spotifyUri("https://open.spotify.com/intl-fr/show/7?si=x"))
        assertNull(spotifyUri("https://exemple.fr/show/7"))
        assertEquals("Aujourd’hui", dayName(System.currentTimeMillis()))
        assertEquals("Hier", dayName(System.currentTimeMillis() - 86_400_000))
    }

    @Test fun `opened results survive a restart, whatever their names hold`() {
        val cards = listOf(MediaCard("spotify:album:1", MediaKind.ALBUM, "Un\ttitre\nétrange", null, emptyList()), card(2, MediaKind.SHOW))
        assertEquals(listOf(cards[0].copy(title = "Un titre étrange"), cards[1].copy(images = listOf(Image("test:b2")))), unpackCards(packCards(cards)))
        assertEquals(emptyList<MediaCard>(), unpackCards(""))
    }

    @Test fun `the best answer is the artist of that very name, else the first song`() {
        val results = SearchResults(page(listOf(track(1))), page(listOf(artist(3))), page(emptyList()), page(emptyList()))
        assertEquals("spotify:artist:3", topResult("artiste 3", results)?.uri)
        assertEquals("spotify:track:1", topResult("autre", results)?.uri)
        assertNull(topResult("x", SearchResults(page(emptyList()), page(emptyList()), page(emptyList()), page(emptyList()))))
    }
}
