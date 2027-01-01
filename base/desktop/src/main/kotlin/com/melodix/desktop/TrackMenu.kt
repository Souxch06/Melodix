package com.melodix.desktop

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.application
import app.myspoti.api.Playlist
import app.myspoti.api.Track
import app.myspoti.api.Uri

@Composable
internal fun MenuItem(label: String, onClick: () -> Unit) =
    DropdownMenuItem(text = { Text(label, color = TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = onClick)

/**
 * Adds [uris] to one of the account's playlists, or to a new one named here. [onBack]: the menu it opened from.
 * It stays composed while closed, as the name is asked after the menu has gone.
 */
@Composable
internal fun AddToPlaylistMenu(uris: List<Uri>, expanded: Boolean, onDismiss: () -> Unit, onBack: (() -> Unit)? = null, onAdded: () -> Unit = {}) {
    val nav = LocalNav.current
    var playlists by remember(expanded) { mutableStateOf<List<Playlist>?>(null) }
    var naming by remember { mutableStateOf(false) }
    var failed by remember(expanded) { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(expanded, attempt) {
        if (!expanded) return@LaunchedEffect
        failed = false
        playlists = twice { nav.api.playlists.editable() }
        failed = playlists == null
    }
    DropdownMenu(expanded, onDismiss, Modifier.heightIn(max = 420.dp), shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
        if (onBack != null) MenuItem("‹ Retour", onBack)
        MenuItem("Nouvelle playlist…") { onDismiss(); naming = true }
        val list = playlists
        if (list == null && failed) MenuItem("Impossible de charger · Réessayer") { attempt++ }
        else if (list == null) DropdownMenuItem(text = { Text("Chargement…", color = TextSecondary, fontSize = 14.sp) }, onClick = {}, enabled = false)
        list?.forEach { p ->
            MenuItem(p.name) {
                onDismiss()
                nav.scope.act {
                    val added = addMissing(nav.api.playlists, p.uri, uris)
                    notice = if (added == 0) "Déjà dans « ${p.name} »" else "Ajouté à « ${p.name} »"
                    if (added > 0) onAdded()
                }
            }
        }
    }
    if (naming) NamePanel("Nouvelle playlist", "Nom de la playlist", "", "Créer", { naming = false }) { name ->
        nav.scope.act("Ajouté à « $name »") { nav.api.playlists.addTracks(nav.api.playlists.create(name), uris); onAdded() }
    }
}

/** The phone's song menu. [items] come first: what the page itself can do with the row. [onOpened] runs before a page opens (the full player closes itself). */
@Composable
internal fun TrackMenu(
    track: Track, expanded: Boolean, onDismiss: () -> Unit, onRemove: (() -> Unit)? = null,
    items: List<Pair<String, () -> Unit>> = emptyList(), onOpened: () -> Unit = {},
) {
    if (track.uri.isYtm()) return YtmTrackMenu(track, expanded, onDismiss, onOpened)
    val nav = LocalNav.current
    var picking by remember(expanded) { mutableStateOf(false) }
    var removing by remember(expanded) { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var excluded by remember(expanded) { mutableStateOf<Boolean?>(null) }
    val isSong = track.uri.startsWith("spotify:track:")
    fun run(done: String? = null, action: suspend () -> Unit) { onDismiss(); nav.scope.act(done, action) }
    fun open(route: DesktopRoute) { onDismiss(); onOpened(); nav.open(route) }
    LaunchedEffect(expanded) {
        if (expanded && isSong) excluded = runCatching { nav.api.extras.isExcludedFromTaste(listOf(track.uri)).firstOrNull() }.getOrNull()
    }
    DropdownMenu(expanded && !picking && !removing, onDismiss, Modifier.heightIn(max = 420.dp), shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
        val liked = track.uri in nav.likes.uris
        MenuItem(if (liked) "Retirer des titres likés" else "Ajouter aux titres likés") { onDismiss(); nav.likes.toggle(track.uri, !liked) }
        MenuItem("Ajouter à une playlist ›") { picking = true }
        items.forEach { (label, action) -> MenuItem(label) { onDismiss(); action() } }
        onRemove?.let { MenuItem("Retirer de cette playlist") { onDismiss(); it() } }
        if (onRemove == null && isSong) MenuItem("Retirer d’une playlist ›") { removing = true }
        MenuItem("Lire ensuite") { run("À lire ensuite") { nav.api.player.playNext(listOf(track.uri)) } }
        MenuItem("Ajouter à la file d’attente") { run("Ajouté à la file d’attente") { nav.api.player.addToQueue(listOf(track.uri)) } }
        MenuItem("Radio du titre") {
            run {
                val radio = nav.api.extras.radio(track.uri)
                if (radio == null) notice = "Pas de radio pour ce titre." else { onOpened(); nav.open(routeFor(radio, "Radio · ${track.name}")) }
            }
        }
        track.album?.uri?.takeIf { it.isNotBlank() }?.let { uri -> MenuItem("Voir l’album") { open(DesktopRoute.AlbumDetail(uri)) } }
        track.artists.filter { it.uri.isNotBlank() }.forEach { a ->
            MenuItem(if (track.artists.size == 1) "Voir l’artiste" else "Voir ${a.name}") { open(DesktopRoute.ArtistDetail(a.uri)) }
        }
        if (isSong) MenuItem("Signification") { open(DesktopRoute.Page("meaning/${track.uri}") { MeaningPage(track.name, track.artists.joinToString(", ") { it.name }, it) }) }
        val now = nav.api.player.state.value?.takeIf { it.item?.uri == track.uri }
        if (now != null) {
            fun position() = nav.api.player.state.value?.positionAt(System.currentTimeMillis()) ?: 0L
            when {
                AbLoop.track != track.uri -> MenuItem("Boucle A-B : marquer le début") { onDismiss(); AbLoop.start(track.uri, position()); notice = "Début marqué : marquez la fin" }
                AbLoop.to == null -> MenuItem("Boucle A-B : marquer la fin") { onDismiss(); notice = if (AbLoop.end(position())) "Boucle active" else "La fin doit suivre le début" }
                else -> MenuItem("Arrêter la boucle A-B") { onDismiss(); AbLoop.stop() }
            }
        }
        if (isSong) {
            val hidden = isHidden(track.uri)
            MenuItem(if (hidden) "Afficher à nouveau" else "Pas intéressé") {
                onDismiss(); setHidden(track.asHidden(), !hidden)
                notice = if (hidden) "Titre affiché à nouveau" else "Titre masqué : il sera passé"
                if (!hidden && now != null) nav.scope.act { nav.api.player.next() }
            }
        }
        MenuItem("Paroles et crédits") { open(DesktopRoute.LyricsDetail(track.uri, track.name, track.artists.joinToString(", ") { it.name })) }
        excluded?.let { out ->
            MenuItem(if (out) "Inclure dans votre profil d’écoute" else "Exclure de votre profil d’écoute") {
                run(if (out) "Inclus dans votre profil d’écoute" else "Exclu de votre profil d’écoute") { nav.api.extras.setExcludedFromTaste(track.uri, !out) }
            }
        }
        if (isSong) {
            MenuItem("Copier le lien") { run("Lien copié") { putOnClipboard(webAddress(track.uri)) } }
            MenuItem("Afficher le Spotify Code") { onDismiss(); sharing = true }
        }
    }
    AddToPlaylistMenu(listOf(track.uri), expanded && picking, onDismiss, onBack = { picking = false })
    RemoveFromPlaylistMenu(track.uri, expanded && removing, onDismiss, onBack = { removing = false })
    if (sharing) CodePanel(track.uri, track.name) { sharing = false }
}

/**
 * [read] with a second try: just after a start or a reload the page is not ready yet and the first
 * call fails at once. Null when both failed, which is not the same as an empty answer.
 */
internal suspend fun <T> twice(timeoutMs: Long = 15_000, pauseMs: Long = 1_500, read: suspend () -> T): T? {
    repeat(2) { attempt ->
        val got = withTimeoutOrNull(timeoutMs) {
            try { Result.success(read()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
        }
        got?.getOrNull()?.let { return it }
        if (attempt == 0) delay(pauseMs)
    }
    return null
}

/** Adds what [playlist] does not hold yet and says how many; unreadable, everything goes as asked. */
internal suspend fun addMissing(playlists: app.myspoti.api.Playlists, playlist: Uri, uris: List<Uri>): Int {
    val there = twice(30_000) {
        val found = mutableSetOf<Uri>()
        loadPages({ playlists.tracks(playlist, offset = it, limit = 100) }) { page -> found += page.map { it.uri } }
        found
    }.orEmpty()
    val missing = uris.filterNot { it in there }
    if (missing.isNotEmpty()) playlists.addTracks(playlist, missing)
    return missing.size
}

/** The row ids of [track] in [playlist]; empty when it is not there. */
internal suspend fun rowsOf(playlists: app.myspoti.api.Playlists, playlist: Uri, track: Uri): List<String> {
    val found = mutableListOf<String>()
    loadPages({ playlists.tracks(playlist, offset = it, limit = 100) }) { page -> found += page.filter { it.uri == track }.mapNotNull { it.uid } }
    return found
}

/** Only the playlists holding the song: a click takes it out. */
@Composable
internal fun RemoveFromPlaylistMenu(track: Uri, expanded: Boolean, onDismiss: () -> Unit, onBack: () -> Unit) {
    val nav = LocalNav.current
    var holding by remember(expanded) { mutableStateOf<List<Pair<Playlist, List<String>>>>(emptyList()) }
    var searching by remember(expanded) { mutableStateOf(true) }
    var unread by remember(expanded) { mutableStateOf(0) }
    LaunchedEffect(expanded) {
        if (!expanded) return@LaunchedEffect
        // Each playlist has to be read: a few at a time, each shown as soon as it is known.
        val gate = Semaphore(4)
        runCatching {
            val all = checkNotNull(twice { nav.api.playlists.editable() })
            coroutineScope {
                all.forEach { p ->
                    launch {
                        gate.withPermit {
                            val rows = twice(30_000) { rowsOf(nav.api.playlists, p.uri, track) }
                            if (rows == null) unread++ else if (rows.isNotEmpty()) holding = holding + (p to rows)
                        }
                    }
                }
            }
        }.onFailure { notice = "Impossible de charger vos playlists." }
        searching = false
    }
    DropdownMenu(expanded, onDismiss, Modifier.heightIn(max = 420.dp), shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
        MenuItem("‹ Retour", onBack)
        holding.forEach { (p, rows) ->
            MenuItem(p.name) { onDismiss(); nav.scope.act("Retiré de « ${p.name} »") { nav.api.playlists.removeTracks(p.uri, rows) } }
        }
        val note = when {
            searching -> "Recherche dans vos playlists…"
            unread > 0 -> "$unread playlist(s) illisible(s) : réessayez"
            holding.isEmpty() -> "Dans aucune de vos playlists"
            else -> null
        }
        if (note != null) DropdownMenuItem(text = { Text(note, color = TextSecondary, fontSize = 14.sp) }, onClick = {}, enabled = false)
    }
}

/** Spotify's own picture of [uri]'s code, to scan with the Spotify app's camera. */
@Composable
internal fun CodePanel(uri: Uri, name: String, onDismiss: () -> Unit) {
    val nav = LocalNav.current
    PanelDialog(name, onDismiss, "Copier le lien", onConfirm = { onDismiss(); nav.scope.act("Lien copié") { putOnClipboard(webAddress(uri)) } }) {
        CardImage("https://scannables.scdn.co/uri/plain/png/000000/white/640/$uri", Modifier.fillMaxWidth().aspectRatio(4f).clip(RoundedCornerShape(12.dp)))
        Spacer(Modifier.height(10.dp))
        Text("À scanner depuis la recherche de l’application Spotify.", color = TextSecondary, fontSize = 13.sp)
    }
}
