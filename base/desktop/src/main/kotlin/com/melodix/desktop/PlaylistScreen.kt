package com.melodix.desktop

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.LocalFile
import app.myspoti.api.Album
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Playlist
import app.myspoti.api.PlaylistSort
import app.myspoti.api.Track
import app.myspoti.api.Uri
import app.myspoti.api.best
import app.myspoti.api.sortedFor
import java.io.File
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A row's own id in its playlist: the same song twice is two rows. */
private val Track.rowId get() = uid ?: uri

/** The last playlists opened, as they were then. */
private val seenPlaylists = object : LinkedHashMap<Uri, Pair<Playlist, List<Track>>>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Uri, Pair<Playlist, List<Track>>>) = size > 12
}

/** The songs whose title, artist or album holds [query]. */
internal fun List<Track>.matching(query: String): List<Track> {
    val q = query.trim()
    if (q.isEmpty()) return this
    return filter { t -> t.name.contains(q, true) || t.album?.name?.contains(q, true) == true || t.artists.any { it.name.contains(q, true) } }
}

private fun sortName(s: PlaylistSort) = when (s) {
    PlaylistSort.CUSTOM -> "Ordre de la playlist"; PlaylistSort.TITLE -> "Titre"; PlaylistSort.ARTIST -> "Artiste"
    PlaylistSort.ALBUM -> "Album"; PlaylistSort.ADDED_AT -> "Date d’ajout"; PlaylistSort.DURATION -> "Durée"
}

@Composable
internal fun PlaylistScreen(
    api: MyspotiApi, uri: Uri, title: String, onBack: () -> Unit,
) {
    val nav = LocalNav.current
    val likes = nav.likes
    val scope = rememberCoroutineScope()
    val seen = remember(uri) { seenPlaylists[uri] }
    var playlist by remember(uri) { mutableStateOf(seen?.first) }
    var tracks by remember(uri) { mutableStateOf(seen?.second) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    // Only once everything is in may rows change: that shifts the offsets still to be paged.
    var complete by remember(uri) { mutableStateOf(false) }
    var saved by remember(uri) { mutableStateOf(false) }
    var mine by remember(uri) { mutableStateOf(false) }
    var find by remember(uri) { mutableStateOf("") }
    var sort by remember(uri) { mutableStateOf(PlaylistSort.CUSTOM) }
    var descending by remember(uri) { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    /** The rows picked, null when none are being picked. */
    var picked by remember(uri) { mutableStateOf<Set<String>?>(null) }
    var adding by remember(uri) { mutableStateOf(false) }
    val lock = remember(uri) { Mutex() }
    val listState = remember(uri) { LazyListState() }
    val drag = rememberRowDrag(listState)
    val window = LocalWindowInfo.current
    val current = currentTrackUri(api)

    LaunchedEffect(uri) {
        try {
            // What was there last time stays on screen until the whole new list is in.
            var fresh = emptyList<Track>()
            coroutineScope {
                // All at once, and nothing secondary holds the songs back: each question to Spotify takes its time.
                val header = async { api.playlists.playlist(uri).also { playlist = it } }
                launch { saved = runCatching { api.library.contains(listOf(uri)).firstOrNull() == true }.getOrDefault(false) }
                launch { mine = runCatching { api.users.me().uri == header.await().ownerUri }.getOrDefault(false) }
                loadPages({ api.playlists.tracks(uri, offset = it, limit = 100) }) { page ->
                    fresh = fresh + page
                    if (seen == null) tracks = fresh
                    launch { likes.fetch(page) }
                }
            }
            tracks = fresh
            complete = true
            playlist?.let { seenPlaylists[uri] = it to fresh }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "Impossible de charger cette playlist."
        }
    }
    LaunchedEffect(tracks) { drag.settle() }
    // Shared with others: each row says who added it, as the phone does.
    var adders by remember(uri) { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(uri) {
        adders = runCatching {
            val crew = api.playlists.members(uri).associate { it.username to it.name }
            if (crew.size < 2) emptyMap() else adderNames(api.playlists.addedBy(uri), crew)
        }.getOrDefault(emptyMap())
    }

    val p = playlist
    val list = tracks
    if (p == null || list == null) { LoadingPage(title, error, onBack); return }

    /** Shows [rows] at once and sends the change; refused, the page goes back to what Spotify has. Edits go one at a time, in order. */
    fun edit(rows: List<Track>, done: String?, action: suspend () -> Unit) {
        val before = list
        tracks = rows
        nav.scope.act(done) {
            lock.withLock { attempt({ tracks = runCatching { api.playlists.sortedTracks(uri) }.getOrDefault(before) }, action) }
        }
    }
    /** The songs just added get their row ids, so they can be moved and removed. */
    suspend fun readAdded() {
        val known = tracks.orEmpty().filter { it.uid != null }
        val ids = known.map { it.uid }.toSet()
        val fresh = api.playlists.tracks(uri, offset = known.size, limit = 200).items.filter { it.uid !in ids }
        if (fresh.size >= tracks.orEmpty().size - known.size) tracks = known + fresh
    }
    fun add(songs: List<Track>) = edit(tracks.orEmpty() + songs.map { it.copy(uid = null) }, "Ajouté à la playlist") {
        api.playlists.addTracks(uri, songs.map { it.uri })
        runCatching { delay(500); readAdded() }
    }
    fun remove(rows: List<Track>) {
        val gone = rows.mapNotNull { it.uid }
        edit(tracks.orEmpty().filter { it.uid == null || it.uid !in gone }, if (gone.size > 1) "${gone.size} titres retirés" else "Titre retiré") {
            gone.chunked(100).forEach { api.playlists.removeTracks(uri, it) }
        }
    }
    fun move(m: RowMove) {
        val rows = list.associateBy { it.rowId }
        edit(moved(list.map { it.rowId }, m).mapNotNull(rows::get), null) { api.playlists.moveTracks(uri, listOf(m.id), m.before) }
    }

    val ownOrder = sort == PlaylistSort.CUSTOM && !descending
    val sorted = remember(list, sort, descending) { list.sortedFor(sort, descending) }
    val found = remember(sorted, find) { sorted.matching(find) }
    val canEdit = p.editable && complete && !p.isBlend
    val ids = remember(list) { list.map { it.uid.orEmpty() } }
    val canMove = canEdit && ownOrder && find.isBlank() && picked == null && ids.size > 1 && "" !in ids && ids.toSet().size == ids.size
    drag.rows = ids
    drag.onDrop = ::move
    val shown = drag.order?.takeIf { canMove }?.let { order -> val by = list.associateBy { it.rowId }; order.mapNotNull(by::get) } ?: found

    fun play(track: Track?) = scope.act {
        when {
            // Spotify cannot play a file of one's computer: Melodix plays its own copy.
            track != null && LocalFile.isLocal(track.uri) -> if (!api.player.playLocalMatch(track)) notice = "Ce fichier n’est pas dans vos dossiers de musique."
            ownOrder && track == null -> api.player.play(uri)
            ownOrder -> api.player.play(uri, index = list.indexOfFirst { it === track }.coerceAtLeast(0))
            else -> api.player.play(uri, trackUri = (track ?: sorted.firstOrNull())?.uri, order = sorted.map { it.uri })
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), listState, contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item(key = "head") {
                CoverHead(
                    p.images.best(600)?.url, p.name.ifBlank { title }, p.owner,
                    listOfNotNull(songsLength(if (complete) list.size else p.trackCount, if (complete) list.sumOf { it.durationMs } else null), p.description?.takeIf { it.isNotBlank() }).joinToString("\n"), onBack,
                    onPlay = { play(null) },
                    onShuffle = { scope.launch { playShuffled(api, uri) } },
                ) {
                    if (canEdit) TextButton(onClick = { adding = true }) { Text("Ajouter des titres", color = Accent) }
                    // One's own playlist leaves the library by being deleted, which is asked for in the menu.
                    if (!mine) TextButton(onClick = {
                        val on = !saved
                        saved = on
                        nav.scope.act { attempt({ saved = !on }) { setSaved(api, uri, on) } }
                    }) { Text(if (saved) "Dans la bibliothèque ✓" else "Ajouter à la bibliothèque", color = if (saved) Accent else TextSecondary) }
                    PlaylistOptions(p, mine, list, onEdited = { playlist = it }, onGone = onBack)
                }
            }
            item(key = "tools") {
                Row(Modifier.padding(horizontal = Gutter, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextInput(find, "Rechercher dans la playlist", Modifier.weight(1f)) { find = it }
                    if (complete) Box {
                        TextButton(onClick = { sortMenu = true }) { Text(sortName(sort) + if (descending) " ↓" else " ▾", color = TextSecondary, fontSize = 14.sp) }
                        DropdownMenu(sortMenu, { sortMenu = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
                            PlaylistSort.entries.forEach { s ->
                                MenuItem((if (s == sort) "✓ " else "") + sortName(s)) { sort = s; sortMenu = false }
                            }
                            MenuItem(if (descending) "Ordre croissant" else "Ordre décroissant") { descending = !descending; sortMenu = false }
                        }
                    }
                    if (complete && list.isNotEmpty()) TextButton(onClick = { picked = if (picked == null) emptySet() else null }) {
                        Text(if (picked == null) "Sélectionner" else "Terminer", color = TextSecondary, fontSize = 14.sp)
                    }
                }
            }
            items(shown.size, key = if (canMove) { i -> shown[i].rowId } else null) { i ->
                val track = shown[i]
                val id = track.rowId
                fun step(by: Int) { rowStep(ids, id, by)?.let(::move) }
                val menu = buildList<Pair<String, () -> Unit>> {
                    if (canMove && i > 0) add("Monter" to { step(-1) })
                    if (canMove && i < shown.lastIndex) add("Descendre" to { step(1) })
                    if (complete && picked == null) add("Sélectionner" to { picked = setOf(id) })
                }
                Box(if (canMove) Modifier.movable(drag, id) else Modifier) {
                    TrackRowFull(
                        track, track.uri == current,
                        onPlay = {
                            val now = picked
                            when {
                                now != null -> picked = if (id in now) now - id else now + id
                                complete && window.keyboardModifiers.isCtrlPressed -> picked = setOf(id)
                                else -> play(track)
                            }
                        },
                        onRemove = if (canEdit && track.uid != null) { { remove(listOf(track)) } } else null,
                        menuItems = menu, selected = picked?.let { id in it }, handle = if (canMove) drag.handle(id) else null,
                        addedBy = track.uid?.let { adders[it] } ?: adders[track.uri],
                    )
                }
            }
            val note = error ?: if (!complete) "Chargement de la suite…" else if (shown.isEmpty()) { if (find.isBlank()) "Cette playlist est vide." else "Aucun titre trouvé pour « ${find.trim()} »." } else null
            if (note != null) item(key = "note") { Text(note, color = TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(Gutter)) }
            if (canEdit && find.isBlank() && picked == null) item(key = "more") { Recommended(api, uri, list.isEmpty(), current) { add(listOf(it)) } }
        }
        picked?.let { now ->
            PickedBar(
                sorted.filter { it.rowId in now }, uri, Modifier.align(Alignment.TopCenter),
                onAll = { picked = found.map { it.rowId }.toSet() },
                onRemove = if (canEdit) { rows -> remove(rows); picked = null } else null,
                onDone = { picked = null },
            )
        }
    }
    if (adding) AddSongsPanel(api, tracks.orEmpty().map { it.uri }.toSet(), { adding = false }) { add(listOf(it)) }
}

/** What to do with the rows picked, floating over the page's top. */
@Composable
private fun PickedBar(rows: List<Track>, from: Uri, modifier: Modifier, onAll: () -> Unit, onRemove: ((List<Track>) -> Unit)?, onDone: () -> Unit) {
    val nav = LocalNav.current
    var menu by remember { mutableStateOf(false) }
    val uris = rows.map { it.uri }
    Row(modifier.padding(12.dp).barGlass(CircleShape).horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun action(label: String, enabled: Boolean = uris.isNotEmpty(), onClick: () -> Unit) =
            TextButton(onClick, enabled = enabled) { Text(label, color = if (enabled) TextPrimary else TextSecondary.copy(alpha = 0.5f), fontSize = 14.sp, maxLines = 1) }
        Text(if (rows.size > 1) "${rows.size} sélectionnés" else "${rows.size} sélectionné", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        action("Tout", enabled = true, onClick = onAll)
        Box {
            action("Ajouter à…") { menu = true }
            AddToPlaylistMenu(uris, menu, { menu = false }, onAdded = onDone)
        }
        action("File d’attente") { nav.scope.act("Ajouté à la file d’attente") { nav.api.player.addToQueue(uris) }; onDone() }
        action("Liker") {
            val songs = rows.filter { it.uri.startsWith("spotify:track:") }
            nav.scope.act("Ajouté aux titres likés") { songs.chunked(50).forEach { some -> nav.api.library.add(some.map { it.uri }); nav.likes.assume(some) } }
            onDone()
        }
        if (onRemove != null) action("Retirer") { onRemove(rows) }
        GlyphButton(MoreGlyphs.close, "Terminer la sélection", onClick = onDone)
    }
}

/** Under an own playlist: what Spotify suggests adding to it. */
@Composable
private fun Recommended(api: MyspotiApi, uri: Uri, empty: Boolean, current: Uri?, onAdd: (Track) -> Unit) {
    var songs by remember(uri) { mutableStateOf(emptyList<Track>()) }
    val seen = remember(uri) { mutableSetOf<Uri>() }
    var turn by remember(uri) { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(uri, turn) {
        // No suggestions is not worth an error: the section stays away.
        runCatching { api.playlists.recommended(uri, 10, seen.toList()) }.getOrNull()?.let { songs = it; seen += it.map { t -> t.uri } }
    }
    if (songs.isEmpty()) return
    Column(Modifier.padding(top = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionTitle("Titres recommandés")
                Text(if (empty) "Selon le nom de cette playlist" else "Selon le contenu de cette playlist", color = TextSecondary, fontSize = 13.sp, modifier = Modifier.padding(start = Gutter, bottom = 8.dp))
            }
            TextButton({ turn++ }, Modifier.padding(end = 8.dp)) { Text("Actualiser", color = Accent) }
        }
        songs.forEach { track ->
            MediaRow(track.album?.images?.best(200)?.url, track.name, track.artists.joinToString(", ") { it.name }, { scope.act { api.player.play(track.uri) } }, playing = track.uri == current, track = track) {
                TextButton({ onAdd(track); songs = songs - track }) { Text("Ajouter", color = Accent, fontSize = 14.sp) }
            }
        }
    }
}

/** Search for songs and add them one after the other. */
@Composable
private fun AddSongsPanel(api: MyspotiApi, inside: Set<Uri>, onDismiss: () -> Unit, onAdd: (Track) -> Unit) {
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Track>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        failed = false
        if (query.isBlank()) { found = null; return@LaunchedEffect }
        delay(300)
        try {
            found = api.search.tracks(query.trim()).items
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    PanelDialog("Ajouter à cette playlist", onDismiss) {
        TextInput(query, "Rechercher des titres", Modifier.fillMaxWidth(), autoFocus = true) { query = it }
        Spacer(Modifier.height(12.dp))
        val list = found
        LazyColumn(Modifier.fillMaxWidth().height(380.dp)) {
            if (failed || list?.isEmpty() == true) item {
                Text(if (failed) "La recherche n’a pas abouti." else "Aucun titre trouvé pour « ${query.trim()} »", color = TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(8.dp))
            }
            items(list.orEmpty()) { track ->
                val added = track.uri in inside
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    CardImage(track.album?.images?.best(200)?.url, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(track.name, color = TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artists.joinToString(", ") { it.name }, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton({ onAdd(track) }, enabled = !added) { Text(if (added) "Ajouté ✓" else "Ajouter", color = if (added) TextSecondary else Accent) }
                }
            }
        }
    }
}

/** Who added what, by row and, for rows Spotify gives no id, by song. */
internal fun adderNames(rows: List<app.myspoti.api.RowAdder>, crew: Map<String, String>): Map<String, String> = buildMap {
    for (r in rows) {
        val name = crew[r.username] ?: continue
        if (r.rowUid.isNotBlank()) put(r.rowUid, name)
        putIfAbsent(r.trackUri, name)
    }
}
