package com.melodix.desktop

import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Playlist
import app.myspoti.api.Track

@Composable
internal fun MenuItem(label: String, onClick: () -> Unit) =
    DropdownMenuItem(text = { Text(label, color = TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = onClick)

/** The phone's song menu. [onOpened] runs before a page opens (the full player closes itself). */
@Composable
internal fun TrackMenu(track: Track, expanded: Boolean, onDismiss: () -> Unit, onRemove: (() -> Unit)? = null, onOpened: () -> Unit = {}) {
    if (track.uri.isYtm()) return YtmTrackMenu(track, expanded, onDismiss, onOpened)
    val nav = LocalNav.current
    var picking by remember(expanded) { mutableStateOf(false) }
    var playlists by remember(expanded) { mutableStateOf<List<Playlist>?>(null) }
    fun run(done: String? = null, action: suspend () -> Unit) { onDismiss(); nav.scope.act(done, action) }
    fun open(route: DesktopRoute) { onDismiss(); onOpened(); nav.open(route) }
    LaunchedEffect(picking) {
        if (picking) playlists = runCatching { nav.api.playlists.editable() }.getOrElse { notice = "Impossible de charger vos playlists."; emptyList() }
    }
    DropdownMenu(expanded, onDismiss, Modifier.heightIn(max = 420.dp), shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
        if (picking) {
            MenuItem("‹ Retour") { picking = false }
            val list = playlists
            if (list == null) MenuItem("Chargement…") {}
            else if (list.isEmpty()) MenuItem("Aucune playlist modifiable") {}
            list?.forEach { p -> MenuItem(p.name) { run("Ajouté à « ${p.name} »") { nav.api.playlists.addTracks(p.uri, listOf(track.uri)) } } }
            return@DropdownMenu
        }
        val liked = track.uri in nav.likes.uris
        MenuItem(if (liked) "Retirer des titres likés" else "Ajouter aux titres likés") { onDismiss(); nav.likes.toggle(track.uri, !liked) }
        MenuItem("Ajouter à une playlist ›") { picking = true }
        onRemove?.let { MenuItem("Retirer de cette playlist") { onDismiss(); it() } }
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
        MenuItem("Paroles et crédits") { open(DesktopRoute.LyricsDetail(track.uri, track.name, track.artists.joinToString(", ") { it.name })) }
        if (track.uri.startsWith("spotify:track:")) MenuItem("Copier le lien") {
            run("Lien copié") {
                val link = java.awt.datatransfer.StringSelection("https://open.spotify.com/track/" + track.uri.substringAfterLast(':'))
                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(link, null)
            }
        }
    }
}
