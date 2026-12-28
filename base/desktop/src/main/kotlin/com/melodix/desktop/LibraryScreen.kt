package com.melodix.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.LibraryFilter
import app.myspoti.api.LibraryItem
import app.myspoti.api.LibrarySort
import app.myspoti.api.MediaKind
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Playlist
import app.myspoti.api.Uri
import app.myspoti.api.best
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private fun sortLabel(s: LibrarySort) = when (s) {
    LibrarySort.RECENTS -> "Récents"; LibrarySort.RECENTLY_ADDED -> "Ajoutés récemment"; LibrarySort.ALPHABETICAL -> "Alphabétique"
    LibrarySort.CREATOR -> "Créateur"; LibrarySort.CUSTOM -> "Tri personnalisé"
}

private var libraryGrid by pref("library.grid", false)
private var librarySort by pref("library.sort", LibrarySort.RECENTS.name)

/** What the library last showed, for one account: coming back shows it at once, where it was, while it is read again. */
internal class LibraryMemory private constructor(private val api: MyspotiApi) {
    val lists = mutableStateMapOf<String, List<LibraryItem>>()
    val scroll = mutableMapOf<Uri?, LazyGridState>()
    var filter by mutableStateOf(LibraryFilter.ALL)
    var me by mutableStateOf<Uri?>(null)

    companion object {
        private var last: LibraryMemory? = null
        fun of(api: MyspotiApi) = last?.takeIf { it.api === api } ?: LibraryMemory(api).also { last = it }
        /** [uri] is gone (a playlist deleted from its page): it must not show again meanwhile. */
        fun drop(uri: Uri) { last?.lists?.let { lists -> lists.keys.toList().forEach { k -> lists[k] = lists.getValue(k).filter { it.uri != uri } } } }
    }
}

private sealed interface LibraryAsk {
    data object NewPlaylist : LibraryAsk
    data object NewFolder : LibraryAsk
    class Rename(val item: LibraryItem) : LibraryAsk
    class Delete(val item: LibraryItem) : LibraryAsk
}

/** The library, or one [folder] of it. */
@Composable
internal fun LibraryScreen(api: MyspotiApi, onOpen: (DesktopRoute) -> Unit, onOpenLiked: () -> Unit, folder: DesktopRoute.Folder? = null, onBack: () -> Unit = {}) {
    val nav = LocalNav.current
    val memory = remember(api) { LibraryMemory.of(api) }
    val grid = remember(memory, folder?.uri) { memory.scroll.getOrPut(folder?.uri) { LazyGridState() } }
    val filter = if (folder == null) memory.filter else LibraryFilter.ALL
    val sort = LibrarySort.entries.firstOrNull { it.name == librarySort } ?: LibrarySort.RECENTS
    val key = "${folder?.uri} $filter $sort"
    val items = memory.lists[key]
    var loadError by remember { mutableStateOf<String?>(null) }
    var sortMenu by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var query by remember(folder) { mutableStateOf("") }
    var folderName by remember(folder) { mutableStateOf(folder?.name.orEmpty()) }
    var asking by remember { mutableStateOf<LibraryAsk?>(null) }
    var reload by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val contextUri = api.player.state.collectAsState().value?.contextUri

    LaunchedEffect(memory) { if (memory.me == null) memory.me = runCatching { api.users.me().uri }.getOrNull() }
    LaunchedEffect(api) { api.library.changes.collectLatest { delay(400); reload++ } }
    LaunchedEffect(memory, key, reload) {
        loadError = null
        try {
            // The first time the pages show as they come; after that the old list stays until the new one is whole.
            val first = memory.lists[key] == null
            var got = emptyList<LibraryItem>()
            loadPages({ api.library.items(filter, sort, folder?.uri, it, 100) }) { got = got + it; if (first) memory.lists[key] = got }
            memory.lists[key] = got
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = "Impossible de charger votre bibliothèque."
        }
    }

    /** A change to the library itself: the list is read again once Spotify has it, and put back when it refuses. */
    fun change(done: String, now: (List<LibraryItem>) -> List<LibraryItem> = { it }, action: suspend () -> Unit) {
        val before = memory.lists[key]
        before?.let { memory.lists[key] = now(it) }
        nav.scope.act(done) { attempt({ before?.let { memory.lists[key] = it } }, action); reload++ }
    }
    fun top() = scope.launch { grid.scrollToItem(0) }

    val shown = items?.filter { it.name.contains(query.trim(), ignoreCase = true) && !(it.kind == MediaKind.COLLECTION && it.uri.endsWith(":collection")) }
    val liked = folder == null && query.isBlank() && (filter == LibraryFilter.ALL || filter == LibraryFilter.PLAYLISTS)
    val side = if (libraryGrid) Gutter else 0.dp
    // One list for both views: rows are a grid of one column.
    LazyVerticalGrid(
        if (libraryGrid) GridCells.Adaptive(160.dp) else GridCells.Fixed(1), Modifier.fillMaxSize(), grid,
        contentPadding = PaddingValues(start = side, end = side, bottom = BarsRoom),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(if (libraryGrid) 16.dp else 2.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.bleed(side)) {
                val add = @Composable {
                    Box {
                        GlyphButton(Glyphs.add, "Créer", TextPrimary, 28) { addMenu = true }
                        DropdownMenu(addMenu, { addMenu = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
                            MenuItem("Nouvelle playlist") { addMenu = false; asking = LibraryAsk.NewPlaylist }
                            MenuItem("Nouveau dossier") { addMenu = false; asking = LibraryAsk.NewFolder }
                        }
                    }
                }
                if (folder != null) BackHead(folderName, "Dossier" + (items?.let { " · " + itemCount(it.size) } ?: ""), onBack) { add() }
                else Row(Modifier.padding(end = Gutter), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { PageTitle("Bibliothèque") }
                    add()
                }
                if (folder == null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LibraryFilter.entries.forEach { f -> Chip(frKind(f.name), f == filter) { memory.filter = f; top() } }
                }
                Row(Modifier.padding(horizontal = Gutter, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextInput(query, "Rechercher dans la bibliothèque", Modifier.weight(1f)) { query = it }
                    Box {
                        TextButton(onClick = { sortMenu = true }) { Text(sortLabel(sort) + " ▾", color = TextSecondary, fontSize = 14.sp) }
                        DropdownMenu(sortMenu, { sortMenu = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
                            LibrarySort.entries.forEach { s -> MenuItem((if (s == sort) "✓ " else "") + sortLabel(s)) { librarySort = s.name; sortMenu = false; top() } }
                        }
                    }
                    GlyphButton(if (libraryGrid) MoreGlyphs.rows else MoreGlyphs.grid, if (libraryGrid) "Afficher en liste" else "Afficher en grille") { libraryGrid = !libraryGrid; top() }
                }
                if (folder == null && shown != null) Text(itemCount(shown.size), color = TextSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = Gutter, vertical = 4.dp))
            }
        }
        if (liked) item {
            if (libraryGrid) CoverTile(null, "Titres likés", "Playlist", Modifier.clip(TileShape).clickable(onClick = onOpenLiked), cover = { LikedCover(it, 48.dp) })
            else MediaRow(null, "Titres likés", "Playlist", onOpenLiked, cover = { LikedCover(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)), 24.dp) })
        }
        if (liked) item { LibraryExtras() }
        items(shown.orEmpty()) { item ->
            val open = { onOpen(if (item.kind == MediaKind.FOLDER) DesktopRoute.Folder(item.uri, item.name) else routeFor(item.uri, item.name)) }
            val menu = @Composable { expanded: Boolean, dismiss: () -> Unit ->
                LibraryMenu(api, item, memory.me, inFolder = folder != null, expanded, dismiss, onAsk = { asking = it }, onChange = ::change)
            }
            if (libraryGrid) LibraryTile(item, item.uri == contextUri, menu, open) else LibraryRow(item, item.uri == contextUri, menu, open)
        }
        val note = loadError ?: if (shown == null) "Chargement de votre bibliothèque…" else if (shown.isEmpty() && !liked) "Rien à afficher ici." else null
        if (note != null) item(span = { GridItemSpan(maxLineSpan) }) { Text(note, color = TextSecondary, fontSize = 14.sp, modifier = Modifier.bleed(side).padding(Gutter)) }
    }

    val done = { asking = null }
    when (val a = asking) {
        null -> {}
        LibraryAsk.NewPlaylist -> NamePanel("Nouvelle playlist", "Nom de la playlist", "", "Créer", done) { name ->
            change("Playlist créée") { val uri = api.playlists.create(name); if (folder != null) api.library.moveToFolder(uri, folder.uri) }
        }
        LibraryAsk.NewFolder -> NamePanel("Nouveau dossier", "Nom du dossier", "", "Créer", done) { name -> change("Dossier créé") { api.library.createFolder(name, folder?.uri) } }
        is LibraryAsk.Rename -> NamePanel(if (a.item.kind == MediaKind.FOLDER) "Renommer le dossier" else "Renommer la playlist", "Nom", a.item.name, "Renommer", done) { name ->
            change("Renommé", { list -> list.map { if (it.uri == a.item.uri) it.copy(name = name) else it } }) {
                if (a.item.kind == MediaKind.FOLDER) api.library.renameFolder(a.item.uri, name) else api.playlists.rename(a.item.uri, name)
            }
        }
        is LibraryAsk.Delete -> {
            val gone = { list: List<LibraryItem> -> list.filter { it.uri != a.item.uri } }
            if (a.item.kind == MediaKind.FOLDER) ConfirmPanel("Supprimer le dossier", "Supprimer le dossier « ${a.item.name} » ? Ses playlists restent dans votre bibliothèque.", "Supprimer", done) {
                change("Dossier supprimé", gone) { api.library.deleteFolder(a.item.uri) }
            } else DeletePlaylistPanel(a.item.name, done) { change("Playlist supprimée", gone) { api.playlists.delete(a.item.uri) } }
        }
    }
}

private fun itemCount(n: Int) = if (n == 1) "1 élément" else "$n éléments"

/** As wide as the window inside a padded grid: the head and the notes have their own margins. */
private fun Modifier.bleed(side: Dp) = layout { measurable, constraints ->
    val extra = side.roundToPx() * 2
    val placed = measurable.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth + extra))
    layout(placed.width - extra, placed.height) { placed.place(-extra / 2, 0) }
}

private fun subtitleOf(item: LibraryItem) = listOfNotNull(
    kindName(item.kind.name), item.count?.takeIf { item.kind == MediaKind.FOLDER }?.let(::itemCount), item.subtitle?.takeIf { it.isNotBlank() && it != kindName(item.kind.name) },
).joinToString(" · ")

@Composable
private fun FolderCover(modifier: Modifier, glyph: Dp) {
    Box(modifier.background(Panel2), contentAlignment = Alignment.Center) { Image(MoreGlyphs.folder, null, Modifier.size(glyph), colorFilter = ColorFilter.tint(TextSecondary)) }
}

@Composable
internal fun LibraryRow(item: LibraryItem, playing: Boolean = false, menu: (@Composable (Boolean, () -> Unit) -> Unit)? = null, onClick: () -> Unit) {
    val cover: (@Composable () -> Unit)? = if (item.kind == MediaKind.FOLDER) { { FolderCover(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)), 26.dp) } } else null
    MediaRow(item.images.best(200)?.url, item.name, subtitleOf(item), onClick, round = item.kind == MediaKind.ARTIST, playing = playing, cover = cover, ownMenu = menu) {
        if (item.pinned) Image(MoreGlyphs.pin, "Épinglé", Modifier.size(16.dp), colorFilter = ColorFilter.tint(Accent))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryTile(item: LibraryItem, playing: Boolean, menu: @Composable (Boolean, () -> Unit) -> Unit, onClick: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(
        Modifier.clip(TileShape).onClick(matcher = PointerMatcher.mouse(PointerButton.Secondary)) { open = true }.clickable(onClick = onClick),
    ) {
        CoverTile(
            item.images.best(300)?.url, item.name, subtitleOf(item), round = item.kind == MediaKind.ARTIST,
            cover = if (item.kind == MediaKind.FOLDER) { { FolderCover(it, 64.dp) } } else null,
        )
        Row(Modifier.align(Alignment.TopEnd).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            for ((glyph, label) in listOfNotNull((Glyphs.play to "En lecture").takeIf { playing }, (MoreGlyphs.pin to "Épinglé").takeIf { item.pinned })) {
                Image(glyph, label, Modifier.padding(end = 4.dp).size(32.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(8.dp), colorFilter = ColorFilter.tint(Accent))
            }
            Box {
                Box(Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).clickable { open = true }, contentAlignment = Alignment.Center) {
                    Image(Glyphs.more, "Plus d’options", Modifier.size(18.dp), colorFilter = ColorFilter.tint(TextPrimary))
                }
                menu(open) { open = false }
            }
        }
    }
}

/** Every folder of the library, the ones inside others too. */
private suspend fun allFolders(api: MyspotiApi, inside: Uri? = null, depth: Int = 0): List<LibraryItem> {
    val here = mutableListOf<LibraryItem>()
    loadPages({ api.library.items(LibraryFilter.PLAYLISTS, LibrarySort.ALPHABETICAL, inside, it, 100) }) { page -> here += page.filter { it.kind == MediaKind.FOLDER } }
    // Spotify's folders do not go deep; the limit is against a list that would hold itself.
    return here.flatMap { f -> listOf(f) + if (depth < 4 && (f.count ?: 1) > 0) allFolders(api, f.uri, depth + 1) else emptyList() }
}

@Composable
private fun LibraryMenu(
    api: MyspotiApi, item: LibraryItem, me: Uri?, inFolder: Boolean, expanded: Boolean, onDismiss: () -> Unit,
    onAsk: (LibraryAsk) -> Unit, onChange: (String, (List<LibraryItem>) -> List<LibraryItem>, suspend () -> Unit) -> Unit,
) {
    val nav = LocalNav.current
    var moving by remember(expanded) { mutableStateOf(false) }
    var folders by remember(expanded) { mutableStateOf<List<LibraryItem>?>(null) }
    LaunchedEffect(moving) {
        if (moving) folders = runCatching { allFolders(api) }.getOrElse { notice = "Impossible de charger vos dossiers."; emptyList() }.filter { it.uri != item.uri }
    }
    val isFolder = item.kind == MediaKind.FOLDER
    val gone = { list: List<LibraryItem> -> list.filter { it.uri != item.uri } }
    DropdownMenu(expanded, onDismiss, Modifier.heightIn(max = 420.dp), shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
        if (moving) {
            MenuItem("‹ Retour") { moving = false }
            if (inFolder) MenuItem("Hors des dossiers") { onDismiss(); onChange("Déplacé dans la bibliothèque", gone) { api.library.moveToFolder(item.uri, null) } }
            val list = folders
            if (list == null || list.isEmpty()) DropdownMenuItem(text = { Text(if (list == null) "Chargement…" else "Aucun dossier", color = TextSecondary, fontSize = 14.sp) }, onClick = {}, enabled = false)
            list?.forEach { f -> MenuItem(f.name) { onDismiss(); onChange("Déplacé dans « ${f.name} »", gone) { api.library.moveToFolder(item.uri, f.uri) } } }
            return@DropdownMenu
        }
        if (!isFolder) MenuItem("Lire") { onDismiss(); nav.scope.act { api.player.play(item.uri) } }
        MenuItem(if (item.pinned) "Désépingler" else "Épingler") {
            onDismiss()
            onChange(if (item.pinned) "Désépinglé" else "Épinglé en haut de la bibliothèque", { list -> list.map { if (it.uri == item.uri) it.copy(pinned = !item.pinned) else it } }) {
                if (item.pinned) api.library.unpin(item.uri) else api.library.pin(item.uri)
            }
        }
        if (isFolder || item.kind == MediaKind.PLAYLIST) MenuItem("Déplacer dans un dossier ›") { moving = true }
        if (!isFolder && item.kind != MediaKind.COLLECTION) MenuItem("Copier le lien") { onDismiss(); nav.scope.act("Lien copié") { putOnClipboard(webAddress(item.uri)) } }
        val mine = item.kind == MediaKind.PLAYLIST && me != null && item.ownerUri == me
        if (isFolder || mine) {
            MenuItem("Renommer") { onDismiss(); onAsk(LibraryAsk.Rename(item)) }
            MenuItem(if (isFolder) "Supprimer le dossier" else "Supprimer la playlist") { onDismiss(); onAsk(LibraryAsk.Delete(item)) }
        } else if (item.kind != MediaKind.COLLECTION && (item.kind != MediaKind.PLAYLIST || me != null)) {
            MenuItem("Retirer de la bibliothèque") { onDismiss(); onChange("Retiré de la bibliothèque", gone) { setSaved(api, item.uri, false) } }
        }
    }
}
