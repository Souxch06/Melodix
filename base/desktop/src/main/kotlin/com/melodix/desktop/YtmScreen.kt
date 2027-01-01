package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Album
import app.myspoti.api.Artist
import app.myspoti.api.Image
import app.myspoti.api.MediaCard
import app.myspoti.api.MediaKind
import app.myspoti.api.Shelf
import app.myspoti.api.Track
import app.myspoti.api.Uri
import app.myspoti.api.best
import app.myspoti.ytmusic.Ytm
import app.myspoti.ytmusic.YtmAccount
import app.myspoti.ytmusic.YtmActions
import app.myspoti.ytmusic.YtmHome
import app.myspoti.ytmusic.YtmHomeParse
import app.myspoti.ytmusic.YtmLibrary
import app.myspoti.ytmusic.YtmParse
import app.myspoti.ytmusic.YtmParse.Item
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

private const val LIKED = "ytmusic:playlist:LM"
private const val LIKED_ALBUMS = "FEmusic_liked_albums"

/** The library's row for the YouTube Music account. */
@Composable
internal fun YtmEntry() {
    val nav = LocalNav.current
    MediaRow(null, "YouTube Music", if (ytm.stage == YtmSession.Stage.ON) "Compte connecté" else "Votre compte YouTube Music",
        { nav.open(DesktopRoute.Page("ytmusic") { YtmScreen(it) }) },
        cover = {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFE8112D)), contentAlignment = Alignment.Center) {
                Image(Glyphs.play, null, Modifier.size(28.dp), colorFilter = ColorFilter.tint(Color.White))
            }
        })
}

internal enum class YtmTab(val label: String) { HOME("Accueil"), PLAYLISTS("Playlists"), ALBUMS("Albums"), HISTORY("Historique") }

/** What one account's page showed, kept while a playlist or an album of it is open. */
internal class YtmPageState(val account: YtmAccount) {
    var tab by mutableStateOf(YtmTab.HOME)
    var query by mutableStateOf("")
    var filter by mutableStateOf("")
    val feeds = mutableStateMapOf<String, YtmHomeParse.Page>()
    val lists = mutableStateMapOf<YtmTab, List<Item>>()
}

private var kept: YtmPageState? = null

@Composable
internal fun YtmScreen(onBack: () -> Unit) {
    // An account already signed in on this PC opens by itself.
    LaunchedEffect(Unit) { ytm.connect(ask = false) }
    val account = ytm.account
    if (ytm.stage == YtmSession.Stage.ON && account != null) {
        val page = kept?.takeIf { it.account === account } ?: YtmPageState(account).also { kept = it }
        YtmContent(page, onBack)
    } else YtmConnect(ytm.stage, ytm.error, onBack, onConnect = { ytm.connect(ask = true) }, onCancel = { ytm.cancel() })
}

@Composable
internal fun YtmConnect(stage: YtmSession.Stage, error: String?, onBack: () -> Unit, onConnect: () -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackHead("YouTube Music", null, onBack)
        Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(when (stage) {
                YtmSession.Stage.OPENING -> "Ouverture de YouTube Music…"
                YtmSession.Stage.SIGN_IN -> "Connectez-vous à Google dans la petite fenêtre qui s’est ouverte : elle se rangera toute seule."
                else -> error ?: "Connectez votre compte Google pour retrouver vos playlists, vos titres likés et vos recommandations YouTube Music, et les écouter dans Melodix."
            }, color = TextSecondary, fontSize = 15.sp)
            when (stage) {
                YtmSession.Stage.OFF -> Button(onClick = onConnect) { Text("Se connecter") }
                else -> Button(onClick = onCancel) { Text("Annuler") }
            }
        }
    }
}

/** Plays [track] among [tracks] on YouTube Music. */
private suspend fun Nav.playYtm(tracks: List<Track>, track: Track?, context: Uri?, name: String?, shuffled: Boolean? = null) {
    val player = checkNotNull(ytm.player) { "YouTube Music is closed" }
    val list = tracks.filter { it.playable }
    val at = track?.let { t -> list.indexOf(t).also { if (it < 0) { notice = "Ce titre n’est pas disponible."; return } } }
    (api.player as DesktopPlayer).take(player)
    player.start(list, at, context, name, shuffled)
}

@Composable
internal fun YtmContent(page: YtmPageState, onBack: () -> Unit) {
    val nav = LocalNav.current
    val account = page.account
    val current = currentTrackUri(nav.api)
    var results by remember { mutableStateOf<List<Item>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    val query = page.query.trim()

    LaunchedEffect(query, attempt) {
        results = null
        if (query.isEmpty()) return@LaunchedEffect
        failed = false
        delay(350)
        try { results = ytmResults(account.api.search(query)) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = true }
    }
    LaunchedEffect(page.tab, page.filter, query.isEmpty(), attempt) {
        if (query.isNotEmpty()) return@LaunchedEffect
        failed = false
        try {
            when (page.tab) {
                YtmTab.HOME -> if (page.filter !in page.feeds) page.feeds[page.filter] = account.home.page(page.filter)
                YtmTab.PLAYLISTS -> account.cards(YtmLibrary.LIKED_PLAYLISTS) { page.lists[YtmTab.PLAYLISTS] = it }
                YtmTab.ALBUMS -> account.cards(LIKED_ALBUMS) { page.lists[YtmTab.ALBUMS] = it }
                YtmTab.HISTORY -> page.lists[YtmTab.HISTORY] = account.library.history(100).map { Item.Song(it) }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = true }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            BackHead("YouTube Music", null, onBack) {
                TextButton(onClick = {
                    nav.scope.act("Compte YouTube Music déconnecté") {
                        (nav.api.player as DesktopPlayer).run { if (holder.value === ytm.player) release() }
                        ytm.disconnect()
                    }
                }) { Text("Se déconnecter", color = TextSecondary) }
            }
            TextInput(page.query, "Rechercher sur YouTube Music", Modifier.padding(horizontal = Gutter).fillMaxWidth()) { page.query = it }
        }
        if (query.isNotEmpty()) {
            val r = results
            if (r == null) item { Note(if (failed) null else "Recherche…") { attempt++ } }
            else {
                if (r.isEmpty()) item { Note("Aucun résultat.") {} }
                for ((title, list) in r.groupBy(::kindOf)) {
                    item { SectionTitle(title) }
                    rows(nav, list, current, null, "Recherche")
                }
            }
            return@LazyColumn
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YtmTab.entries.forEach { t -> Chip(t.label, t == page.tab) { page.tab = t } }
            }
        }
        if (page.tab == YtmTab.HOME) {
            val feed = page.feeds[page.filter]
            // The filters are the home's own: they stay while another one's page loads.
            val chips = page.feeds[""]?.chips.orEmpty()
            if (chips.isNotEmpty()) item {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    chips.forEach { c -> Chip(c.title, c.browse.key == page.filter) { page.filter = if (c.browse.key == page.filter) "" else c.browse.key } }
                }
            }
            if (feed == null) item { Note(if (failed) null else "Chargement…") { attempt++ } }
            else {
                items(feed.shelves) { shelf -> YtmShelf(nav, shelf) }
                feed.continuation?.let { token ->
                    item(token) {
                        var stuck by remember { mutableStateOf(false) }
                        var again by remember { mutableStateOf(0) }
                        val filter = page.filter
                        // Shown only when the end of the page is: the next shelves are asked then.
                        LaunchedEffect(again) {
                            stuck = false
                            try {
                                val next = account.home.page(filter, token)
                                page.feeds[filter] = feed.copy(shelves = feed.shelves + next.shelves, continuation = next.continuation?.takeIf { it != token })
                            } catch (e: CancellationException) { throw e } catch (e: Exception) { stuck = true }
                        }
                        Note(if (stuck) null else "Chargement…") { again++ }
                    }
                }
            }
            return@LazyColumn
        }
        if (page.tab == YtmTab.PLAYLISTS) item {
            MediaRow(null, "Titres likés", "Playlist", { nav.openYtm(LIKED, "Titres likés") }, cover = { LikedCover(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)), 24.dp) })
        }
        val list = page.lists[page.tab]
        when {
            list == null -> item { Note(if (failed) null else "Chargement…") { attempt++ } }
            list.isEmpty() -> item { Note("Rien à afficher ici.") {} }
            else -> rows(nav, list, current, null, page.tab.label)
        }
    }
}

/** A line under the page's head; null is a failure, with its retry. */
@Composable
private fun Note(text: String?, onRetry: () -> Unit) {
    Column(Modifier.padding(horizontal = Gutter, vertical = 12.dp)) {
        Text(text ?: "Impossible de charger cette page.", color = TextSecondary, fontSize = 15.sp)
        if (text == null) TextButtonSmall("Réessayer", onRetry)
    }
}

/** Every card of a library grid ([browseId]), handed over as its pages arrive. */
internal suspend fun YtmAccount.cards(browseId: String, onItems: (List<Item>) -> Unit) {
    var answer: JsonObject = api.browse(browseId)
    val all = LinkedHashMap<Uri, Item>()
    val seen = mutableSetOf<String>()
    while (true) {
        home.remember(answer)
        // The site's own "Liked music" card is Melodix's first row already.
        YtmParse.cards(answer).ifEmpty { YtmParse.rows(answer) }.filter { it.uri != LIKED }.forEach { all.putIfAbsent(it.uri, it) }
        onItems(all.values.toList())
        val next = YtmParse.continuation(answer)?.takeIf(seen::add) ?: return
        answer = api.browseMore(next)
    }
}

internal val Item.uri: Uri get() = when (this) {
    is Item.Song -> track.uri; is Item.AlbumItem -> album.uri; is Item.ArtistItem -> artist.uri; is Item.PlaylistItem -> playlist.uri
}

/** A search answer's items. The shared reader knows the shelves the site used to make; its rows now come without them. */
internal fun ytmResults(answer: JsonObject): List<Item> =
    (YtmParse.search(answer) + YtmParse.deep(answer, "musicResponsiveListItemRenderer").mapNotNull(YtmParse::row)).distinctBy { it.uri }

private fun kindOf(item: Item) = when (item) {
    is Item.Song -> "Titres"; is Item.AlbumItem -> "Albums"; is Item.ArtistItem -> "Artistes"; is Item.PlaylistItem -> "Playlists"
}

/** [TrackRow], without a length when the site did not give one (search, history). */
@Composable
private fun SongRow(track: Track, playing: Boolean, onClick: () -> Unit) =
    MediaRow(track.album?.images?.best(200)?.url, track.name, track.artists.joinToString(", ") { it.name }, onClick, playing = playing, track = track) {
        if (track.durationMs > 0) Text(formatMs(track.durationMs), color = TextSecondary, fontSize = 12.sp)
    }

private fun LazyListScope.rows(nav: Nav, list: List<Item>, current: Uri?, context: Uri?, name: String) {
    val songs = list.filterIsInstance<Item.Song>().map { it.track }
    items(list) { item ->
        when (item) {
            is Item.Song -> SongRow(item.track, playing = item.track.uri == current) { nav.scope.act { nav.playYtm(songs, item.track, context, name) } }
            is Item.AlbumItem -> AlbumRow(item.album) { nav.openYtm(item.uri, item.album.name) }
            is Item.PlaylistItem -> PlaylistRow(item.playlist) { nav.openYtm(item.uri, item.playlist.name) }
            is Item.ArtistItem -> ArtistRow(item.artist) { nav.openYtm(item.uri, item.artist.name) }
        }
    }
}

@Composable
private fun YtmShelf(nav: Nav, shelf: YtmParse.RecommendationShelf) = ShelfRow(shelf.title, remember(shelf) { shelf.asShelf().items }) { card ->
    val song = shelf.items.firstOrNull { it.uri == card.uri } as? Item.Song
    if (song == null) nav.openYtm(card.uri, card.title)
    else nav.scope.act { nav.playYtm(shelf.items.filterIsInstance<Item.Song>().map { it.track }, song.track, null, shelf.title) }
}

internal fun YtmParse.RecommendationShelf.asShelf() = Shelf(null, title.ifBlank { null }, items.map { item ->
    fun card(kind: MediaKind, title: String, subtitle: String?, images: List<Image>) =
        MediaCard(item.uri, kind, title, subtitle?.ifBlank { null }, images.ifEmpty { artwork[item.uri].orEmpty() })
    when (item) {
        is Item.Song -> card(MediaKind.TRACK, item.track.name, item.track.artists.joinToString(", ") { it.name }, item.track.album?.images.orEmpty())
        is Item.AlbumItem -> card(MediaKind.ALBUM, item.album.name, item.album.artists.joinToString(", ") { it.name }.ifBlank { "Album" }, item.album.images)
        is Item.ArtistItem -> card(MediaKind.ARTIST, item.artist.name, "Artiste", item.artist.images)
        is Item.PlaylistItem -> card(MediaKind.PLAYLIST, item.playlist.name, item.playlist.owner ?: "Playlist", item.playlist.images)
    }
}, items.size)

private fun Nav.openYtm(uri: Uri, title: String) = open(DesktopRoute.Page(uri) { YtmDetailScreen(uri, title, it) })

/** An album, a playlist or an artist of YouTube Music. */
internal data class YtmDetail(
    val title: String, val image: String?, val subtitle: String?, val meta: String?, val tracks: List<Track>,
    val albums: List<Album> = emptyList(), val related: List<Artist> = emptyList(), val loading: Boolean = false,
)

private suspend fun YtmAccount.detail(uri: Uri, title: String, onPart: (YtmDetail) -> Unit) = when {
    uri.startsWith("ytmusic:album:") -> {
        val id = uri.substringAfterLast(':')
        val (album, songs) = YtmParse.album(id, api.browse(id))
        onPart(YtmDetail(album.name.ifBlank { title }, album.images.best(600)?.url, album.artists.joinToString(", ") { it.name },
            listOfNotNull(frKind(album.type.uppercase()), album.releaseDate, "${songs.size} titres").joinToString(" · "), songs))
    }
    uri.startsWith("ytmusic:artist:") -> {
        val p = metadata.artistPage(uri)
        onPart(YtmDetail(p.artist.name.ifBlank { title }, p.headerImages.best(600)?.url, null, p.biography, p.topTracks.map { it.track }, p.popularReleases, p.related))
    }
    else -> library.playlistPages(uri) { first, tracks, done ->
        val head = YtmParse.header(first)
        val count = "${tracks.size}${if (done) "" else "+"} titres"
        onPart(YtmDetail(if (uri == LIKED) title else head?.title ?: title, head?.images.orEmpty().best(600)?.url,
            head?.artists?.joinToString(", ") { it.name }, listOfNotNull(count, head?.description).joinToString("\n"), tracks, loading = !done))
    }
}

@Composable
internal fun YtmDetailScreen(uri: Uri, title: String, onBack: () -> Unit) {
    val nav = LocalNav.current
    val account = ytm.account
    var detail by remember(uri) { mutableStateOf<YtmDetail?>(null) }
    var failed by remember(uri) { mutableStateOf(false) }
    var saved by remember(uri) { mutableStateOf<Boolean?>(null) }
    var attempt by remember(uri) { mutableStateOf(0) }
    LaunchedEffect(uri, account, attempt) {
        failed = account == null
        try {
            account?.detail(uri, title) { detail = it; if (uri == LIKED) nav.likes.assume(it.tracks) }
            if (uri != LIKED) saved = account?.home?.actions(uri)?.saved
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = true }
    }
    val d = detail
    if (d == null) Column(Modifier.fillMaxSize()) {
        BackHead(title, null, onBack)
        Note(if (failed) null else "Chargement…") { attempt++ }
    } else YtmDetailContent(uri, d, onBack) {
        saved?.let { inLibrary ->
            TextButton(onClick = {
                nav.scope.act {
                    account?.home?.act(uri, if (inLibrary) YtmHome.Action.UNSAVE else YtmHome.Action.SAVE)
                    saved = !inLibrary
                }
            }) { Text(if (inLibrary) "Dans la bibliothèque ✓" else "Ajouter à la bibliothèque", color = if (inLibrary) Accent else TextSecondary) }
        }
    }
}

@Composable
internal fun YtmDetailContent(uri: Uri, d: YtmDetail, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    val nav = LocalNav.current
    val current = currentTrackUri(nav.api)
    // shortcut: a playlist still loading plays the songs shown so far; feed the queue as pages arrive if that is missed.
    fun play(track: Track?, shuffled: Boolean?) { nav.scope.act { nav.playYtm(d.tracks, track, uri, d.title, shuffled) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            CoverHead(d.image, d.title, d.subtitle, d.meta, onBack,
                onPlay = { play(d.tracks.firstOrNull { it.playable }, false) }.takeIf { d.tracks.isNotEmpty() },
                onShuffle = { play(null, true) }.takeIf { d.tracks.isNotEmpty() },
                round = uri.startsWith("ytmusic:artist:"),
                cover = if (uri == LIKED) { m -> LikedCover(m, 96.dp) } else null) { actions() }
        }
        if (d.albums.isNotEmpty() && d.tracks.isNotEmpty()) item { SectionTitle("Titres populaires") }
        items(d.tracks) { t -> SongRow(t, playing = t.uri == current) { play(t, null) } }
        if (d.loading) item { Note("Chargement de la suite…") {} }
        if (d.albums.isNotEmpty()) {
            item { SectionTitle("Albums et singles") }
            rows(nav, d.albums.map { Item.AlbumItem(it) }, current, null, d.title)
        }
        if (d.related.isNotEmpty()) {
            item { SectionTitle("Artistes similaires") }
            rows(nav, d.related.map { Item.ArtistItem(it) }, current, null, d.title)
        }
    }
}

/** The song menu of YouTube Music's songs: everything in it goes to that account. */
@Composable
internal fun YtmTrackMenu(track: Track, expanded: Boolean, onDismiss: () -> Unit, onOpened: () -> Unit) {
    if (!expanded) return
    val nav = LocalNav.current
    val account = ytm.account
    // The player's copy has no links.
    val song = ytm.player?.trackOf(track.uri) ?: track
    var picking by remember { mutableStateOf(false) }
    var playlists by remember { mutableStateOf<List<YtmActions.PlaylistOption>?>(null) }
    fun run(done: String? = null, action: suspend () -> Unit) { onDismiss(); nav.scope.act(done, action) }
    LaunchedEffect(Unit) { nav.likes.fetch(listOf(song)) }
    LaunchedEffect(picking) {
        if (picking) playlists = try { checkNotNull(account).actions.playlists(song.uri).filter { it.canAdd && it.id != "LM" } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { notice = "Impossible de charger vos playlists."; emptyList() }
    }
    DropdownMenu(true, onDismiss, Modifier.heightIn(max = 420.dp), shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
        if (picking) {
            MenuItem("‹ Retour") { picking = false }
            val list = playlists
            if (list == null) MenuItem("Chargement…") {}
            else if (list.isEmpty()) MenuItem("Aucune playlist modifiable") {}
            list?.forEach { p -> MenuItem(p.title) { run("Ajouté à « ${p.title} »") { account!!.actions.inPlaylist(song.uri, p, true) } } }
            return@DropdownMenu
        }
        val liked = song.uri in nav.likes.uris
        MenuItem(if (liked) "Retirer des titres likés" else "Ajouter aux titres likés") { onDismiss(); nav.likes.toggle(song.uri, !liked) }
        MenuItem("Ajouter à une playlist ›") { picking = true }
        // Spotify's queue cannot hold these songs: only while YouTube Music plays.
        val player = ytm.player?.takeIf { (nav.api.player as? DesktopPlayer)?.holder?.value === it }
        if (player != null && song.playable) {
            MenuItem("Lire ensuite") { run("À lire ensuite") { player.enqueue(listOf(song), next = true) } }
            MenuItem("Ajouter à la file d’attente") { run("Ajouté à la file d’attente") { player.enqueue(listOf(song), next = false) } }
        }
        MenuItem("Radio du titre") {
            run {
                val radio = checkNotNull(account).actions.radio(song.uri)
                if (radio.isEmpty()) notice = "Pas de radio pour ce titre."
                else nav.playYtm(radio, radio.first(), "ytmusic:radio:" + song.uri.substringAfterLast(':'), "Radio · ${song.name}", shuffled = false)
            }
        }
        song.album?.takeIf { it.uri.isYtm() }?.let { a -> MenuItem("Voir l’album") { onDismiss(); onOpened(); nav.openYtm(a.uri, a.name) } }
        song.artists.filter { it.uri.isYtm() }.forEach { a ->
            MenuItem(if (song.artists.size == 1) "Voir l’artiste" else "Voir ${a.name}") { onDismiss(); onOpened(); nav.openYtm(a.uri, a.name) }
        }
        MenuItem("Copier le lien") {
            run("Lien copié") {
                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(Ytm.watchUrl(song.uri.substringAfterLast(':'))), null)
            }
        }
    }
}
