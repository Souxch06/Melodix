package com.melodix.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.myspoti.api.AlbumRef
import app.myspoti.api.ArtistRef
import app.myspoti.api.ItemKind
import app.myspoti.api.NowPlaying
import app.myspoti.api.Player
import app.myspoti.api.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer
import kotlin.math.abs

internal class LocalSong(val id: String, val file: File, private val modified: Long, val tags: Tags) {
    val uri get() = "melodix:local:$id"
    val cover get() = if (tags.hasCover) AudioServer.cover(id) else null
    fun sameAs(file: File) = file.lastModified() == modified

    /** [uri]: the playlist row it plays for, when it is not played as itself. */
    fun entry(uri: String = this.uri, uid: String = java.util.UUID.randomUUID().toString()) = Entry(
        NowPlaying(ItemKind.TRACK, uri, uid, tags.title, listOf(ArtistRef("", tags.artist)).filter { it.name.isNotEmpty() },
            AlbumRef("", tags.album).takeIf { it.name.isNotEmpty() }, cover, tags.durationMs, provider = "context"),
        file = id,
    )
}

/** The music of the folders the user chose, read from the disk. */
internal object LocalLibrary {
    private var saved by pref("local.folders", "")
    val folders: List<File> get() = saved.lines().filter { it.isNotBlank() }.map(::File)

    /** Null until the folders were read once. */
    var songs by mutableStateOf<List<LocalSong>?>(null)
        private set
    @Volatile private var known = emptyMap<String, LocalSong>()
    private val reading = Mutex()

    fun byId(id: String): LocalSong? = known[id]

    fun add(more: List<File>) { saved = (folders + more).distinct().joinToString("\n") { it.path } }
    fun remove(folder: File) { saved = (folders - folder).joinToString("\n") { it.path } }

    /** Reads the folders again; a file that did not change keeps what was read of it. */
    // shortcut: every start reads all the tags again (a few ms a file); keep them in a file if a huge library is slow.
    suspend fun scan() = reading.withLock {
        withContext(Dispatchers.IO) {
            val found = folders.flatMap { root -> root.walkTopDown().onFail { _, _ -> }.filter { it.extension.lowercase() in AUDIO_TYPES && it.isFile } }
                .distinctBy { it.path }.map { file ->
                    val id = AudioServer.idOf(file.path)
                    known[id]?.takeIf { it.sameAs(file) } ?: LocalSong(id, file, file.lastModified(), readTags(file))
                }
            known = found.associateBy { it.id }
            songs = found
        }
    }
}

internal enum class LocalSort(val label: String) { TITLE("Titre"), ARTIST("Artiste"), ALBUM("Album"), RECENT("Plus récents") }

/** The songs [find] is in, in the order of [sort]. */
internal fun List<LocalSong>.shown(find: String, sort: LocalSort): List<LocalSong> {
    val wanted = plain(find).split(' ').filter { it.isNotEmpty() }
    val kept = filter { s -> plain("${s.tags.title} ${s.tags.artist} ${s.tags.album}").let { text -> wanted.all { it in text } } }
    fun by(key: (LocalSong) -> String) = kept.sortedWith(compareBy<LocalSong> { key(it).isEmpty() }.thenBy { key(it) }.thenBy { it.file.name.lowercase() })
    return when (sort) {
        LocalSort.TITLE -> by { plain(it.tags.title) }
        LocalSort.ARTIST -> by { plain(it.tags.artist) }
        // The file's name, which starts with its number, keeps an album in order.
        LocalSort.ALBUM -> by { plain(it.tags.album) }
        LocalSort.RECENT -> kept.sortedByDescending { it.file.lastModified() }
    }
}

/** [text] as it is compared: no case, accent nor punctuation. */
internal fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).lowercase()
    .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

/** A title without what editions add to it: "(feat. X)", "[Live]", "- Remastered 2011". */
private fun bare(title: String) = plain(title.replace(Regex("""[(\[].*?[)\]]"""), " ").replace(Regex("""\s[-–]\s.*$"""), "")).ifEmpty { plain(title) }

/** The song that is [track]: same title, an artist in common and nearly the same length (what one side does not say is not held against it). */
internal fun List<LocalSong>.matching(track: Track): LocalSong? {
    val title = bare(track.name)
    if (title.isEmpty()) return null
    val artists = track.artists.map { plain(it.name) }.filter { it.isNotEmpty() }
    fun off(s: LocalSong) = if (track.durationMs > 0 && s.tags.durationMs > 0) abs(track.durationMs - s.tags.durationMs) else 0L
    return filter { s ->
        val artist = plain(s.tags.artist)
        bare(s.tags.title) == title && off(s) <= 5_000 && (artists.isEmpty() || artist.isEmpty() || artists.any { it in artist || artist in it })
    }.minWithOrNull(compareBy({ plain(it.tags.title) != plain(track.name) }, ::off))
}

/** Plays the user's own file of a playlist's `spotify:local:` row (or of any song); false when there is none in their folders. */
internal suspend fun Player.playLocalMatch(track: Track): Boolean {
    if (LocalLibrary.songs == null) LocalLibrary.scan()
    val song = LocalLibrary.songs?.matching(track) ?: return false
    LocalAudio.start(this, listOf(song.entry(uri = track.uri)))
    return true
}
