package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Image
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Playlist
import app.myspoti.api.PlaylistAccess
import app.myspoti.api.PlaylistMember
import app.myspoti.api.Track
import app.myspoti.api.Uri
import app.myspoti.api.best
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat

private enum class Asking { DETAILS, MEMBERS, STOP, LEAVE, DELETE, BLEND_NAME, BLEND_LEAVE, CODE }

/**
 * A playlist's ⋮ menu, as PlaylistOptionsSheet.kt of the Android app: its details, who may see and change it,
 * and its end for one's own ([mine]). What changes shows at once and goes back when Spotify refuses.
 */
@Composable
internal fun PlaylistOptions(p: Playlist, mine: Boolean, songs: List<Track>, onEdited: (Playlist) -> Unit, onGone: () -> Unit) {
    val nav = LocalNav.current
    val lists = nav.api.playlists
    var open by remember { mutableStateOf(false) }
    var picking by remember(open) { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Asking?>(null) }
    var access by remember(p.uri) { mutableStateOf<PlaylistAccess?>(null) }
    var published by remember(p.uri) { mutableStateOf<Boolean?>(null) }
    suspend fun readAccess() {
        access = runCatching { lists.access(p.uri) }.getOrNull()
        published = runCatching { lists.published(p.uri) }.getOrNull()
    }
    LaunchedEffect(p.uri, mine) { if (mine && !p.isBlend) readAccess() }

    fun setAccess(to: PlaylistAccess, done: String) {
        access = to
        // Made private, it leaves the profile too, as in the official apps.
        if (to == PlaylistAccess.PRIVATE) published = false
        nav.scope.act(done) { attempt(::readAccess) { lists.setAccess(p.uri, to) } }
    }
    fun invite() = nav.scope.act("Lien d’invitation copié (valable 7 jours)") {
        if (access != PlaylistAccess.COLLABORATIVE) { attempt(::readAccess) { access = PlaylistAccess.COLLABORATIVE; lists.setAccess(p.uri, PlaylistAccess.COLLABORATIVE) } }
        putOnClipboard(lists.collaboratorInvite(p.uri))
    }
    fun leave(done: String, action: suspend () -> Unit) { nav.scope.act(done) { action(); LibraryMemory.drop(p.uri) }; onGone() }
    fun ask(what: Asking) { open = false; asking = what }

    Box {
        GlyphButton(Glyphs.more, "Plus d’options") { open = true }
        DropdownMenu(open && !picking, { open = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
            if (p.isBlend) {
                MenuItem("Renommer le mix") { ask(Asking.BLEND_NAME) }
                MenuItem("Copier le lien d’invitation") { open = false; nav.scope.act { putOnClipboard(nav.api.blends.group(p.uri).link ?: error("no link")); notice = "Lien d’invitation copié" } }
                MenuItem("Quitter le mix") { ask(Asking.BLEND_LEAVE) }
            } else if (mine) {
                MenuItem("Modifier les infos") { ask(Asking.DETAILS) }
                MenuItem("Inviter des collaborateurs") { open = false; invite() }
                when (access) {
                    null -> {}
                    PlaylistAccess.PRIVATE -> MenuItem("Rendre publique") { open = false; setAccess(PlaylistAccess.PUBLIC, "La playlist est publique") }
                    PlaylistAccess.PUBLIC -> MenuItem("Rendre privée") { open = false; setAccess(PlaylistAccess.PRIVATE, "La playlist est privée") }
                    PlaylistAccess.COLLABORATIVE -> MenuItem("Arrêter la collaboration") { ask(Asking.STOP) }
                }
                val shown = published
                if (shown != null && access != null && access != PlaylistAccess.PRIVATE) MenuItem(if (shown) "Retirer du profil" else "Ajouter au profil") {
                    open = false
                    published = !shown
                    nav.scope.act(if (shown) "Retirée de votre profil" else "Ajoutée à votre profil") { attempt(::readAccess) { lists.setPublished(p.uri, !shown) } }
                }
            }
            if (!p.isBlend && (mine || p.editable || p.canLeave)) MenuItem("Collaborateurs") { ask(Asking.MEMBERS) }
            ListItems(p.uri, songs, { open = false }, onPick = { picking = true }, onCode = { asking = Asking.CODE })
            val owner = p.ownerUri
            if (!mine && !p.isBlend && owner != null) MenuItem("Voir le profil") { open = false; nav.open(DesktopRoute.UserDetail(owner)) }
            if (p.canLeave && !p.isBlend) MenuItem("Quitter la playlist") { ask(Asking.LEAVE) }
            if (mine && !p.isBlend) MenuItem("Supprimer la playlist") { ask(Asking.DELETE) }
        }
        AddToPlaylistMenu(songs.map { it.uri }, open && picking, { open = false }, onBack = { picking = false })
    }

    val done = { asking = null }
    when (asking) {
        null -> {}
        Asking.DETAILS -> DetailsPanel(p, done) { name, description, cover -> saveDetails(nav, p, name, description, cover, onEdited) }
        Asking.MEMBERS -> MembersPanel(nav.api, p.uri, mine, done, onInvite = { invite() })
        Asking.STOP -> ConfirmPanel(
            "Arrêter la collaboration",
            "Arrêter la collaboration sur « ${p.name} » ? " + (if (published == true) "Ses collaborateurs sont retirés de la playlist." else "Ses collaborateurs deviennent de simples auditeurs.") +
                " Les liens d’invitation déjà partagés restent valables jusqu’à leur expiration (7 jours maximum).",
            "Arrêter", done,
        ) {
            access = if (published == true) PlaylistAccess.PUBLIC else PlaylistAccess.PRIVATE
            nav.scope.act("Vous seul pouvez désormais ajouter des titres") { attempt(::readAccess) { lists.stopCollaboration(p.uri) } }
        }
        Asking.LEAVE -> ConfirmPanel("Quitter la playlist", "Quitter « ${p.name} » ? Vous ne pourrez plus ajouter ni retirer de titres. Pour revenir, il faudra un nouveau lien d’invitation.", "Quitter", done) {
            leave("Vous avez quitté la playlist") { lists.leave(p.uri) }
        }
        Asking.DELETE -> DeletePlaylistPanel(p.name, done) { leave("Playlist supprimée") { lists.delete(p.uri) } }
        Asking.BLEND_NAME -> NamePanel("Renommer le mix", "Nom", p.name, "Renommer", done) { name ->
            onEdited(p.copy(name = name))
            nav.scope.act("Mix renommé") { attempt({ onEdited(p) }) { nav.api.blends.rename(p.uri, name) } }
        }
        Asking.BLEND_LEAVE -> ConfirmPanel("Quitter le mix", "Quitter « ${p.name} » ? Il disparaît de votre bibliothèque ; les autres le gardent.", "Quitter", done) {
            leave("Vous avez quitté le mix") { nav.api.blends.leave(p.uri) }
        }
        Asking.CODE -> CodePanel(p.uri, p.name, done)
    }
}

@Composable
internal fun DeletePlaylistPanel(name: String, onDismiss: () -> Unit, onDelete: () -> Unit) =
    ConfirmPanel("Supprimer la playlist", "Supprimer « $name » ? Elle peut être restaurée depuis votre compte Spotify pendant 90 jours.", "Supprimer", onDismiss, onDelete)

/** The cover chosen in the details: a new picture, or [REMOVED] for Spotify's own. */
private val REMOVED = ByteArray(0)

private fun saveDetails(nav: Nav, p: Playlist, name: String, description: String, cover: ByteArray?, onEdited: (Playlist) -> Unit) {
    val lists = nav.api.playlists
    // The picture chosen shows at once, under a name of its own among the covers.
    val key = "local:" + System.nanoTime()
    if (cover != null && cover !== REMOVED) covers[key] = org.jetbrains.skia.Image.makeFromEncoded(cover).toComposeImageBitmap()
    val new = p.copy(name = name, description = description, images = if (cover == null) p.images else if (cover === REMOVED) emptyList() else listOf(Image(key, 640, 640)))
    onEdited(new)
    nav.scope.act("Playlist mise à jour") {
        attempt({ onEdited(runCatching { lists.playlist(p.uri) }.getOrDefault(p)) }) {
            if (name != p.name) lists.rename(p.uri, name)
            if (description != p.description.orEmpty()) lists.setDescription(p.uri, description)
            if (cover != null) lists.setCover(p.uri, cover.takeIf { it !== REMOVED })
        }
    }
}

@Composable
private fun DetailsPanel(p: Playlist, onDismiss: () -> Unit, onSave: (String, String, ByteArray?) -> Unit) {
    var name by remember { mutableStateOf(p.name) }
    var description by remember { mutableStateOf(p.description.orEmpty()) }
    var cover by remember { mutableStateOf<ByteArray?>(null) }
    val scope = rememberCoroutineScope()
    fun choose() = scope.launch {
        val file = pickPicture() ?: return@launch
        cover = withContext(Dispatchers.IO) { runCatching { coverJpeg(file.readBytes()) }.getOrNull() } ?: run { notice = "Cette image ne peut pas être lue."; cover }
    }
    PanelDialog("Modifier les infos", onDismiss, "Enregistrer", enabled = name.isNotBlank(), onConfirm = { onDismiss(); onSave(name.trim(), description.trim(), cover) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val shape = Modifier.size(110.dp).clip(RoundedCornerShape(12.dp))
            val made = cover?.takeIf { it !== REMOVED }?.let { remember(it) { org.jetbrains.skia.Image.makeFromEncoded(it).toComposeImageBitmap() } }
            if (made != null) Image(made, "Nouvelle pochette", shape) else CardImage(if (cover === REMOVED) null else p.images.best(300)?.url, shape)
            Column(Modifier.padding(start = 12.dp)) {
                TextButton({ choose() }) { Text("Changer la pochette", color = TextPrimary) }
                TextButton({ cover = REMOVED }) { Text("Retirer la pochette", color = TextSecondary) }
            }
        }
        Spacer(Modifier.height(14.dp))
        TextInput(name, "Nom", Modifier.fillMaxWidth()) { name = it }
        Spacer(Modifier.height(10.dp))
        TextInput(description, "Description", Modifier.fillMaxWidth()) { description = it }
    }
}

/** The system's own "open a file" window; null when it is closed without a choice. */
private suspend fun pickPicture(): File? = withContext(Dispatchers.IO) {
    val dialog = java.awt.FileDialog(null as java.awt.Frame?, "Choisir une pochette", java.awt.FileDialog.LOAD)
    // Windows shows only what this pattern lets through; the other systems use the filter.
    dialog.file = "*.jpg;*.jpeg;*.png;*.webp"
    dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp") }
    dialog.isVisible = true
    dialog.files.firstOrNull()
}

/** The picture as Spotify takes a cover: its middle square, 640 px, a JPEG under 256 KB. Throws when [bytes] are no picture. */
internal fun coverJpeg(bytes: ByteArray): ByteArray {
    val source = org.jetbrains.skia.Image.makeFromEncoded(bytes)
    val side = minOf(source.width, source.height).toFloat()
    val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(640, 640)
    surface.canvas.clear(0xFF000000.toInt())
    surface.canvas.drawImageRect(
        source, org.jetbrains.skia.Rect.makeXYWH((source.width - side) / 2, (source.height - side) / 2, side, side), org.jetbrains.skia.Rect.makeWH(640f, 640f),
        org.jetbrains.skia.SamplingMode.MITCHELL, null, true,
    )
    val picture = surface.makeImageSnapshot()
    return (90 downTo 30 step 10).firstNotNullOfOrNull { q ->
        picture.encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG, q)?.bytes?.takeIf { it.size <= 256 * 1024 || q == 30 }
    } ?: error("no jpeg")
}

/** Who is in a playlist; its owner decides who may add songs, or stays. */
@Composable
private fun MembersPanel(api: MyspotiApi, uri: Uri, mine: Boolean, onDismiss: () -> Unit, onInvite: () -> Unit) {
    val nav = LocalNav.current
    var members by remember { mutableStateOf<List<PlaylistMember>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(uri) { runCatching { members = api.playlists.members(uri) }.onFailure { failed = true } }
    fun change(new: List<PlaylistMember>, done: String, action: suspend () -> Unit) {
        val before = members
        members = new
        nav.scope.act(done) { attempt({ members = before }, action) }
    }
    PanelDialog("Collaborateurs", onDismiss) {
        val list = members.orEmpty()
        if (members == null) Text(if (failed) "Impossible de charger les collaborateurs." else "Chargement…", color = TextSecondary, fontSize = 14.sp)
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            list.forEach { m ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    CardImage(m.imageUrl, Modifier.size(40.dp).clip(CircleShape))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(m.name, color = TextPrimary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (m.isOwner) "Créateur" else if (m.isCollaborator) "Collaborateur" else "Auditeur", color = TextSecondary, fontSize = 13.sp)
                    }
                    if (mine && !m.isOwner) Box {
                        var open by remember { mutableStateOf(false) }
                        GlyphButton(Glyphs.more, "Options pour ${m.name}") { open = true }
                        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
                            MenuItem(if (m.isCollaborator) "Retirer des collaborateurs" else "Passer en collaborateur") {
                                open = false
                                change(list.map { if (it.username == m.username) it.copy(isCollaborator = !m.isCollaborator) else it }, "C’est fait") { api.playlists.setMemberCollaborator(uri, m.username, !m.isCollaborator) }
                            }
                            MenuItem("Retirer de la playlist") { open = false; change(list - m, "${m.name} ne fait plus partie de la playlist") { api.playlists.removeMember(uri, m.username) } }
                        }
                    }
                }
            }
        }
        if (mine) TextButton(onInvite) { Text("Copier un lien d’invitation", color = Accent) }
    }
}
