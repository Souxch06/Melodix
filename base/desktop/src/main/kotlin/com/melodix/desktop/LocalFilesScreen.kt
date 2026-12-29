package com.melodix.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import javax.swing.JFileChooser
import javax.swing.UIManager

/** The library page's two entries to what Melodix plays itself. */
@Composable
internal fun LibraryExtras() {
    val nav = LocalNav.current
    // A column of its own: the three rows share one item of the library, where they would be drawn on top of each other.
    Column {
        MediaRow(null, "Fichiers locaux", "La musique de vos dossiers", { nav.open(DesktopRoute.Page("local-files") { LocalFilesScreen(it) }) }, cover = { Sleeve(null, SourceGlyphs.note, 52) })
        MediaRow(null, "Radio en direct", "Les stations du monde entier", { nav.open(DesktopRoute.Page("radio") { RadioScreen(it) }) }, cover = { Sleeve(null, SourceGlyphs.radio, 52) })
        YtmEntry()
    }
}

/** Asks for one or more folders, in Windows' own look. */
private fun askFolders(): List<File> {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val chooser = JFileChooser(File(System.getProperty("user.home"), "Music").takeIf { it.isDirectory }).apply {
        dialogTitle = "Choisir des dossiers de musique"
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isMultiSelectionEnabled = true
    }
    return if (chooser.showDialog(null, "Choisir") == JFileChooser.APPROVE_OPTION) chooser.selectedFiles.toList() else emptyList()
}

@Composable
internal fun LocalFilesScreen(onBack: () -> Unit) {
    val nav = LocalNav.current
    var find by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(LocalSort.TITLE) }
    var showFolders by remember { mutableStateOf(false) }
    val folders = LocalLibrary.folders
    LaunchedEffect(folders) { LocalLibrary.scan() }
    val songs = LocalLibrary.songs
    val shown = remember(songs, find, sort) { songs.orEmpty().shown(find, sort) }
    val current = currentTrackUri(nav.api)
    val holder = (nav.api.player as? DesktopPlayer)?.holder?.collectAsState()?.value
    fun play(index: Int, shuffle: Boolean = false) = nav.scope.act { LocalAudio.start(nav.api.player, shown.map { it.entry() }, index, shuffle) }
    fun addFolders() = askFolders().let { if (it.isNotEmpty()) LocalLibrary.add(it) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding) {
        item {
            BackHead("Fichiers locaux", songs?.takeIf { folders.isNotEmpty() }?.let { "${it.size} ${if (it.size > 1) "titres" else "titre"}" }, onBack) {
                if (folders.isNotEmpty()) Chip("Dossiers", showFolders) { showFolders = !showFolders }
            }
        }
        if (folders.isEmpty()) {
            item {
                Notice("Choisissez les dossiers où se trouve votre musique (MP3, M4A, FLAC, OGG, Opus, WAV, AAC). Rien n’est envoyé : les fichiers sont lus sur ce PC.")
                Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) { Chip("Choisir des dossiers", true) { addFolders() } }
            }
            return@LazyColumn
        }
        if (showFolders) item {
            folders.forEach { folder ->
                Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(folder.path + if (folder.isDirectory) "" else " (introuvable)", color = TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Chip("Retirer", false) { LocalLibrary.remove(folder) }
                }
            }
            Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) { Chip("Ajouter des dossiers", true) { addFolders() } }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(find, "Rechercher dans les fichiers locaux", Modifier.weight(1f)) { find = it }
                if (shown.isNotEmpty()) {
                    RoundButton(Glyphs.shuffle, "Lecture aléatoire", false) { play(shown.indices.random(), shuffle = true) }
                    RoundButton(Glyphs.play, "Tout lire", true) { play(0) }
                }
            }
            Chips(LocalSort.entries.map { it.label }, sort.label) { label -> sort = LocalSort.entries.first { it.label == label } }
        }
        if (shown.isEmpty()) item {
            Notice(if (songs == null) "Lecture de vos dossiers…" else if (find.isNotBlank()) "Aucun résultat pour « ${find.trim()} »" else "Aucun fichier audio dans ces dossiers.")
        }
        itemsIndexed(shown, key = { _, s -> s.id }) { i, s ->
            MediaRow(
                null, s.tags.title, listOf(s.tags.artist, s.tags.album).filter { it.isNotEmpty() }.joinToString(" · "), { play(i) },
                playing = current == s.uri, cover = { Sleeve(s.cover, SourceGlyphs.note, 52) },
            ) {
                if (s.tags.durationMs > 0) Text(formatMs(s.tags.durationMs), color = TextSecondary, fontSize = 12.sp)
                // Only its own queue can hold a file: Spotify's cannot.
                if (holder === LocalAudio) SongMenu(s)
            }
        }
    }
}

@Composable
private fun SongMenu(song: LocalSong) {
    val nav = LocalNav.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Image(Glyphs.more, "Plus d’options", Modifier.size(20.dp), colorFilter = ColorFilter.tint(TextSecondary)) }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
            MenuItem("Lire ensuite") { open = false; nav.scope.act("À lire ensuite") { LocalAudio.playNext(listOf(song.uri)) } }
            MenuItem("Ajouter à la file d’attente") { open = false; nav.scope.act("Ajouté à la file d’attente") { LocalAudio.addToQueue(listOf(song.uri)) } }
        }
    }
}
