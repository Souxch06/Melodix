package com.melodix.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Album
import app.myspoti.api.AlbumRef
import app.myspoti.api.Artist
import app.myspoti.api.ArtistRef
import app.myspoti.api.Episode
import app.myspoti.api.MediaCard
import app.myspoti.api.MediaKind
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Playlist
import app.myspoti.api.Track
import app.myspoti.api.Uri
import app.myspoti.api.best
import kotlinx.coroutines.launch

internal fun kindLabel(kind: MediaKind): String? = when (kind) {
    MediaKind.TRACK -> "Titre"; MediaKind.ALBUM -> "Album"; MediaKind.ARTIST -> "Artiste"; MediaKind.PLAYLIST -> "Playlist"
    MediaKind.SHOW -> "Podcast"; MediaKind.EPISODE -> "Épisode"; MediaKind.AUDIOBOOK -> "Livre audio"; MediaKind.CHAPTER -> "Chapitre"
    MediaKind.USER -> "Profil"; MediaKind.GENRE -> "Genre"; else -> null
}

internal fun Album.card() = MediaCard(uri, MediaKind.ALBUM, name, artists.joinToString(", ") { it.name }, images)
internal fun Artist.card() = MediaCard(uri, MediaKind.ARTIST, name, null, images)
internal fun Playlist.card() = MediaCard(uri, MediaKind.PLAYLIST, name, owner, images)
internal fun Track.card() = MediaCard(uri, MediaKind.TRACK, name, artists.joinToString(", ") { it.name }, album?.images.orEmpty())
internal fun Episode.card() = MediaCard(uri, MediaKind.of(uri), name, show?.name, images.ifEmpty { show?.images.orEmpty() })

internal fun MediaCard.isLiked() = kind == MediaKind.COLLECTION && (uri.endsWith(":collection") || uri.endsWith(":collection:tracks"))

/** The open.spotify.com page of [uri]; null when it has none (Liked Songs, a folder). */
internal fun shareLink(uri: Uri): String? = when (MediaKind.of(uri)) {
    MediaKind.COLLECTION, MediaKind.FOLDER, MediaKind.UNKNOWN, MediaKind.GENRE -> null
    else -> "https://open.spotify.com/" + uri.removePrefix("spotify:").replaceFirst(':', '/')
}

internal fun copyText(text: String) =
    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)

/** What a click on a card does: a song plays, anything else opens. */
internal fun Nav.openCard(card: MediaCard) {
    when {
        card.kind == MediaKind.TRACK -> scope.act { api.player.play(card.uri) }
        card.isLiked() -> open(DesktopRoute.Liked)
        // A book can carry a show's uri: only its kind tells.
        card.kind == MediaKind.AUDIOBOOK -> open(DesktopRoute.AudiobookDetail(card.uri))
        else -> open(routeFor(card.uri, card.title))
    }
}

internal suspend fun setSaved(api: MyspotiApi, uri: Uri, on: Boolean) = if (on) api.library.add(listOf(uri)) else api.library.remove(listOf(uri))

/** The button that keeps [uri] (an artist, a podcast, a book) in the library, in the words that suit it. */
@Composable
internal fun SavePill(uri: Uri, add: String, added: String) {
    val nav = LocalNav.current
    var saved by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(uri) { saved = orNull { nav.api.library.contains(listOf(uri)).single() } == true }
    Chip(if (saved) added else add, saved) {
        saved = !saved
        nav.scope.act { val on = saved; try { setSaved(nav.api, uri, on) } catch (e: Exception) { saved = !on; throw e } }
    }
}

/** The menu of a card (right click or ⋮); a song has the song's own. */
@Composable
internal fun CardMenu(card: MediaCard, expanded: Boolean, onDismiss: () -> Unit) {
    if (card.kind == MediaKind.TRACK) {
        val artists = card.subtitle?.let { listOf(ArtistRef("", it)) }.orEmpty()
        return TrackMenu(Track(card.uri, card.title, 0, artists, AlbumRef("", "", card.images)), expanded, onDismiss)
    }
    val nav = LocalNav.current
    val music = card.kind == MediaKind.ALBUM || card.kind == MediaKind.ARTIST || card.kind == MediaKind.PLAYLIST
    val episode = card.kind == MediaKind.EPISODE
    val savable = music || episode || card.kind == MediaKind.SHOW || card.kind == MediaKind.AUDIOBOOK
    var saved by remember(card.uri) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(expanded) { if (expanded && savable) saved = orNull { nav.api.library.contains(listOf(card.uri)).single() } }
    fun run(done: String? = null, action: suspend () -> Unit) { onDismiss(); nav.scope.act(done, action) }
    DropdownMenu(expanded, onDismiss, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
        if (savable || card.isLiked()) MenuItem("Lire") { run { nav.api.player.play(card.uri) } }
        if (music || card.isLiked()) MenuItem("Lecture aléatoire") { run { nav.api.player.setShuffle(true); nav.api.player.play(card.uri) } }
        if (episode) {
            MenuItem("Lire ensuite") { run("À lire ensuite") { nav.api.player.playNext(listOf(card.uri)) } }
            MenuItem("Ajouter à la file d’attente") { run("Ajouté à la file d’attente") { nav.api.player.addToQueue(listOf(card.uri)) } }
        }
        MenuItem("Ouvrir") { onDismiss(); nav.openCard(card) }
        shareLink(card.uri)?.let { link -> MenuItem("Copier le lien") { run("Lien copié") { copyText(link) } } }
        // Last: it comes once Spotify has said whether the item is saved, and must not move the others.
        saved?.let { on ->
            val (add, remove) = when (card.kind) {
                MediaKind.ARTIST -> "S’abonner" to "Se désabonner"
                MediaKind.EPISODE -> "Ajouter à Vos épisodes" to "Retirer de Vos épisodes"
                else -> "Ajouter à la bibliothèque" to "Retirer de la bibliothèque"
            }
            MenuItem(if (on) remove else add) {
                if (episode) { onDismiss(); nav.likes.toggle(card.uri, !on) } else run(if (on) "Retiré" else "Ajouté") { setSaved(nav.api, card.uri, !on) }
            }
        }
    }
}

/** A right click anywhere on [content], or its ⋮, opens the card's menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WithCardMenu(card: MediaCard, modifier: Modifier = Modifier, content: @Composable BoxScope.(more: @Composable () -> Unit) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(modifier.onClick(matcher = PointerMatcher.mouse(PointerButton.Secondary)) { menu = true }) {
        content {
            Box {
                IconButton(onClick = { menu = true }) { Image(Glyphs.more, "Plus d’options", Modifier.size(20.dp), colorFilter = ColorFilter.tint(TextPrimary)) }
                CardMenu(card, menu) { menu = false }
            }
        }
    }
}

/** The list form of a card. */
@Composable
internal fun CardRow(card: MediaCard, subtitle: String? = listOfNotNull(kindLabel(card.kind), card.subtitle?.ifBlank { null }).joinToString(" · "), playing: Boolean = false, onClick: (() -> Unit)? = null) {
    val nav = LocalNav.current
    WithCardMenu(card) { more ->
        MediaRow(
            card.images.best(200)?.url, card.title, subtitle, onClick ?: { nav.openCard(card) },
            round = card.kind == MediaKind.ARTIST || card.kind == MediaKind.USER, playing = playing,
        ) { more() }
    }
}

/** A titled row of cards; [onAll] opens the whole list. */
@Composable
internal fun ShelfRow(title: String, cards: List<MediaCard>, big: Boolean = false, action: String = "Tout afficher", onAll: (() -> Unit)? = null, onCard: ((MediaCard) -> Unit)? = null) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun page(direction: Int) {
        scope.launch { state.animateScrollBy(direction * state.layoutInfo.viewportSize.width * 0.8f) }
    }
    Column(Modifier.padding(bottom = 26.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            onAll?.let { TextAction(action, it) }
            // A mouse cannot swipe the row as a finger does.
            if (state.canScrollBackward || state.canScrollForward) {
                Arrow("‹", "Précédents", state.canScrollBackward) { page(-1) }
                Arrow("›", "Suivants", state.canScrollForward) { page(1) }
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyRow(state = state, contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            items(cards) { card -> ShelfCard(card, big, onCard) }
        }
    }
}

/** A quiet word to click beside a title. */
@Composable
internal fun TextAction(label: String, onClick: () -> Unit) =
    Text(label, color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp))

@Composable
private fun Arrow(glyph: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.padding(start = 8.dp).size(32.dp).clip(CircleShape).background(Panel2).clickable(enabled = enabled) { onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = if (enabled) TextPrimary else TextSecondary.copy(alpha = 0.4f), fontSize = 20.sp, lineHeight = 20.sp)
    }
}

/** A cover with its caption, under it or ([big], the lead shelf's) over a scrim on the artwork. */
@Composable
private fun ShelfCard(card: MediaCard, big: Boolean, onCard: ((MediaCard) -> Unit)?) {
    val nav = LocalNav.current
    val pointer = remember { MutableInteractionSource() }
    val hovered by pointer.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    WithCardMenu(card, Modifier.hoverable(pointer).onFocusChanged { focused = it.hasFocus }) { more ->
        // Under a cover, round bottom corners would cut the caption's first letter.
        val foot = if (big) 14.dp else 0.dp
        val open = Modifier.clip(RoundedCornerShape(14.dp, 14.dp, foot, foot)).clickable { if (onCard != null) onCard(card) else nav.openCard(card) }
        if (big) Box(Modifier.width(300.dp).aspectRatio(1f).then(open)) {
            CardImage(card.images.best(640)?.url, Modifier.fillMaxSize())
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                    .padding(start = 14.dp, end = 14.dp, top = 40.dp, bottom = 12.dp),
            ) {
                Text(card.title, color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                card.subtitle?.let { Text(it, color = TextSecondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        } else Column(Modifier.width(170.dp).then(open)) {
            val round = card.kind == MediaKind.ARTIST || card.kind == MediaKind.USER
            CardImage(card.images.best(300)?.url, Modifier.size(170.dp).clip(if (round) CircleShape else RoundedCornerShape(14.dp)))
            Spacer(Modifier.height(8.dp))
            Text(card.title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            card.subtitle?.let { Text(it, color = TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        // Always there for the keyboard; seen under the pointer or once focused.
        Box(Modifier.align(Alignment.TopEnd).padding(6.dp).alpha(if (hovered || focused) 1f else 0f).size(36.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape), contentAlignment = Alignment.Center) { more() }
    }
}
