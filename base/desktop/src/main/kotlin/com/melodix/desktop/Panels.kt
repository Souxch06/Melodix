package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.myspoti.api.Album
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Playlist
import app.myspoti.api.Uri
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Material Icons paths (Apache-2.0) of the library, playlist, queue and device panels. */
internal object MoreGlyphs {
    private fun icon(path: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.White)).build()

    val handle = icon("M20,9H4v2h16V9zM4,15h16v-2H4V15z")
    val close = icon("M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z")
    val grid = icon("M3,3v8h8V3H3zM9,9H5V5h4V9zM3,13v8h8v-8H3zM9,19H5v-4h4V19zM13,3v8h8V3H13zM19,9h-4V5h4V9zM13,13v8h8v-8H13zM19,19h-4v-4h4V19z")
    val rows = icon("M3,13h2v-2L3,11v2zM3,17h2v-2L3,15v2zM3,9h2L5,7L3,7v2zM7,13h14v-2L7,11v2zM7,17h14v-2L7,15v2zM7,7v2h14L21,7L7,7z")
    val pin = icon("M16,9V4h1c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H7C6.45,2 6,2.45 6,3s0.45,1 1,1h1v5c0,1.66 -1.34,3 -3,3v2h5.97v7l1,1l1,-1v-7H19v-2C17.34,12 16,10.66 16,9z")
    val folder = icon("M10,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8L10,4z")
    val checked = icon("M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM10,17l-5,-5 1.41,-1.41L10,14.17l7.59,-7.59L19,8l-9,9z")
    val unchecked = icon("M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8z")
    val timer = icon("M9.37,5.51C9.19,6.15 9.1,6.82 9.1,7.5c0,4.08 3.32,7.4 7.4,7.4c0.68,0 1.35,-0.09 1.99,-0.27C17.45,17.19 14.93,19 12,19c-3.86,0 -7,-3.14 -7,-7C5,9.07 6.81,6.55 9.37,5.51zM12,3c-4.97,0 -9,4.03 -9,9s4.03,9 9,9s9,-4.03 9,-9c0,-0.46 -0.04,-0.92 -0.1,-1.36c-0.98,1.37 -2.58,2.26 -4.4,2.26c-2.98,0 -5.4,-2.42 -5.4,-5.4c0,-1.81 0.89,-3.42 2.26,-4.4C12.92,3.04 12.46,3 12,3L12,3z")
    val people = icon("M16,11c1.66,0 2.99,-1.34 2.99,-3S17.66,5 16,5c-1.66,0 -3,1.34 -3,3s1.34,3 3,3zM8,11c1.66,0 2.99,-1.34 2.99,-3S9.66,5 8,5C6.34,5 5,6.34 5,8s1.34,3 3,3zM8,13c-2.33,0 -7,1.17 -7,3.5V19h14v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5zM16,13c-0.29,0 -0.62,0.02 -0.97,0.05 1.16,0.84 1.97,1.97 1.97,3.45V19h6v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5z")
    val back15 = icon("M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6s-6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8S16.42,5 12,5z")
    val forward15 = icon("M4,13c0,4.42 3.58,8 8,8s8,-3.58 8,-8h-2c0,3.31 -2.69,6 -6,6s-6,-2.69 -6,-6s2.69,-6 6,-6v4l5,-5l-5,-5v4C7.58,5 4,8.58 4,13z")
    val computer = icon("M20,18c1.1,0 1.99,-0.9 1.99,-2L22,6c0,-1.1 -0.9,-2 -2,-2H4c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2H0v2h24v-2H20zM4,6h16v10H4V6z")
    val phone = icon("M17,1.01L7,1C5.9,1 5,1.9 5,3v18c0,1.1 0.9,2 2,2h10c1.1,0 2,-0.9 2,-2V3C19,1.9 18.1,1.01 17,1.01zM17,19H7V5h10V19z")
    val tv = icon("M21,3H3c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h5v2h8v-2h5c1.1,0 1.99,-0.9 1.99,-2L23,5c0,-1.1 -0.9,-2 -2,-2zM21,17H3V5h18V17z")
    val speaker = icon("M17,2L7,2c-1.1,0 -2,0.9 -2,2v16c0,1.1 0.9,1.99 2,1.99L17,22c1.1,0 2,-0.9 2,-2L19,4c0,-1.1 -0.9,-2 -2,-2zM12,4c1.1,0 2,0.9 2,2s-0.9,2 -2,2c-1.11,0 -2,-0.9 -2,-2s0.89,-2 2,-2zM12,20c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zM12,12c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z")
}

/** A small icon that acts: a tooltip-sized target, named for screen readers. */
@Composable
internal fun GlyphButton(glyph: ImageVector, label: String, color: Color = TextSecondary, size: Int = 20, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled) { Image(glyph, label, Modifier.size(size.dp), colorFilter = ColorFilter.tint(color)) }
}

/** The app's dialog: Escape or a click outside closes it. Without [confirm] it only has "Fermer". */
@Composable
internal fun PanelDialog(
    title: String, onDismiss: () -> Unit, confirm: String? = null, danger: Boolean = false, enabled: Boolean = true,
    onConfirm: () -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties()) {
        val shape = RoundedCornerShape(20.dp)
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().clip(shape).background(Panel).border(1.dp, Color.White.copy(alpha = 0.12f), shape).padding(24.dp)) {
            Text(title, color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            content()
            Spacer(Modifier.height(16.dp))
            Row(Modifier.align(Alignment.End)) {
                TextButton(onDismiss) { Text(if (confirm == null) "Fermer" else "Annuler", color = TextSecondary) }
                if (confirm != null) TextButton(onConfirm, enabled = enabled) {
                    Text(confirm, color = if (!enabled) TextSecondary.copy(alpha = 0.5f) else if (danger) Danger else Accent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

internal val Danger = Color(0xFFFF6B6B)

@Composable
internal fun ConfirmPanel(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) =
    PanelDialog(title, onDismiss, confirm, danger = true, onConfirm = { onDismiss(); onConfirm() }) { Text(text, color = TextSecondary, fontSize = 15.sp) }

/** Asks for a name; Enter confirms. */
@Composable
internal fun NamePanel(title: String, hint: String, initial: String, confirm: String, onDismiss: () -> Unit, onName: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val done = { if (name.isNotBlank()) { onDismiss(); onName(name.trim()) } }
    PanelDialog(title, onDismiss, confirm, enabled = name.isNotBlank(), onConfirm = done) {
        TextInput(name, hint, Modifier.fillMaxWidth(), onEnter = done, autoFocus = true) { name = it }
    }
}

internal val TileShape = RoundedCornerShape(14.dp, 14.dp, 2.dp, 2.dp)

/** What one item is ([frKind] names the filters, in the plural). */
internal fun kindName(kind: String) = when (kind.uppercase()) {
    "PLAYLIST" -> "Playlist"; "ALBUM" -> "Album"; "ARTIST" -> "Artiste"; "SHOW" -> "Podcast"; "AUDIOBOOK" -> "Livre audio"; "EP" -> "EP"
    else -> frKind(kind.uppercase())
}

/** A round-cornered cover with its name under it, for grids. */
@Composable
internal fun CoverTile(imageUrl: String?, title: String, subtitle: String?, modifier: Modifier = Modifier, round: Boolean = false, cover: (@Composable (Modifier) -> Unit)? = null) {
    Column(modifier) {
        val sleeve = Modifier.fillMaxWidth().aspectRatio(1f).clip(if (round) CircleShape else RoundedCornerShape(14.dp))
        if (cover != null) cover(sleeve) else CardImage(imageUrl, sleeve)
        Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        if (!subtitle.isNullOrBlank()) Text(subtitle, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Runs [action]; when it is refused, [undo] puts back what the screen already showed. */
internal suspend fun attempt(undo: suspend () -> Unit, action: suspend () -> Unit) = try {
    action()
} catch (e: Exception) {
    withContext(NonCancellable) { undo() }
    throw e
}

/** In the library or not. Playlists have their own list; the library's own calls refuse them. */
internal suspend fun setSaved(api: MyspotiApi, uri: Uri, on: Boolean) = when {
    ":playlist:" in uri -> if (on) api.playlists.follow(uri) else api.playlists.unfollow(uri)
    on -> api.library.add(listOf(uri))
    else -> api.library.remove(listOf(uri))
}

/** `spotify:album:x` as a web link anyone can open. */
internal fun webAddress(uri: Uri) = "https://open.spotify.com/" + uri.split(':').takeLast(2).joinToString("/")

internal fun putOnClipboard(text: String) =
    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)

/** "42 titres · 2 h 14 min"; [ms] null while the songs are still coming. */
internal fun songsLength(count: Int, ms: Long?): String {
    val songs = if (count == 1) "1 titre" else "$count titres"
    val minutes = (ms ?: 0) / 60_000
    return when {
        minutes < 1 -> songs
        minutes < 60 -> "$songs · $minutes min"
        else -> "$songs · ${minutes / 60} h ${minutes % 60} min"
    }
}
