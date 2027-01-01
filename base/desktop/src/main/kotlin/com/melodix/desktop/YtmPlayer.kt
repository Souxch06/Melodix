package com.melodix.desktop

import app.myspoti.api.ArtistRef
import app.myspoti.api.ItemKind
import app.myspoti.api.NowPlaying
import app.myspoti.api.Player
import app.myspoti.api.PlayerRestrictions
import app.myspoti.api.PlayerState
import app.myspoti.api.Queue
import app.myspoti.api.Repeat
import app.myspoti.api.Track
import app.myspoti.api.Uri
import app.myspoti.api.best
import app.myspoti.web.PageState
import app.myspoti.web.SyncPagePlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/**
 * Plays YouTube Music on its hidden page, as the phone does: the queue is Melodix's own, the page
 * only ever knows the song it is asked for. [radio] gives what follows the end of the queue.
 */
internal class YtmPlayer(
    private val page: SyncPagePlayer,
    private val audible: suspend () -> Unit,
    private val level: suspend (Double) -> Unit,
    private val radio: suspend (Uri) -> List<Track>,
    parent: CoroutineScope,
) : Player {
    private class Entry(val track: Track, val now: NowPlaying) { var manual = false }

    // Everything below is read and changed on this one thread.
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val scope = parent + thread

    override val state = MutableStateFlow<PlayerState?>(null)
    override val queue = MutableStateFlow<Queue?>(null)

    private var list = emptyList<Entry>()
    private var index = 0
    private var uids = 0
    private var contextUri: Uri? = null
    private var contextName: String? = null
    private var shuffle = false
    private var repeat = Repeat.OFF
    private var volume = 1.0
    private var load: Job? = null
    private var more: Job? = null
    /** The page has the current song and started it: its states are ours from then on. */
    private var onPage = false

    init {
        scope.launch { page.state.collect { if (onPage && it != null) follow(it) } }
        // The page came back (it reloads itself now and then): the song goes on where it was.
        scope.launch { page.ready.collect { ready ->
            if (!ready) onPage = false
            else if (list.isNotEmpty() && load?.isActive != true) if (state.value?.isPaused == false) go(index, position()) else page.release()
        } }
    }

    private suspend fun <T> own(action: suspend () -> T): T = withContext(thread) { action() }

    private fun entry(t: Track) = Entry(t, NowPlaying(
        // No artist uri: the player would open it as a Spotify page (the song's menu opens the right one).
        ItemKind.TRACK, t.uri, "ytm${uids++}", t.name, t.artists.map { ArtistRef("", it.name) }, t.album,
        t.album?.images?.best(600)?.url, t.durationMs, t.explicit,
    ))

    /** The song playing now as YouTube Music gave it, with its links; null for any other. */
    fun trackOf(uri: Uri): Track? = list.getOrNull(index)?.track?.takeIf { it.uri == uri }

    /** Plays [tracks] from [at]; [shuffled] keeps that one first (a random one when null) and mixes the rest. */
    suspend fun start(tracks: List<Track>, at: Int?, context: Uri?, name: String?, shuffled: Boolean? = null) = own {
        if (tracks.isEmpty()) return@own
        shuffle = shuffled ?: shuffle
        val all = tracks.map(::entry)
        val first = at ?: if (shuffle) all.indices.random() else 0
        list = if (shuffle) listOf(all[first]) + (all - all[first]).shuffled() else all
        contextUri = context
        contextName = name
        go(if (shuffle) 0 else first)
    }

    private fun go(at: Int, fromMs: Long = 0) {
        check(scope.isActive) { "YouTube Music is closed" }
        index = at
        val current = list[at]
        onPage = false
        load?.cancel()
        emit(fromMs, paused = false, buffering = true)
        extend()
        load = scope.launch {
            try {
                audible()
                page.play(current.track.uri.substringAfterLast(':')) { fromMs }
                level(volume)
            } catch (e: Exception) {
                // A time-out is a cancellation too: only our own cancelling is silent.
                coroutineContext.ensureActive()
                emit(fromMs, paused = true, buffering = false)
                notice = "YouTube Music n’a pas pu lire ce titre."
                runCatching { page.release() }
                return@launch
            }
            onPage = true
            page.state.value?.let(::follow)
        }
    }

    private fun follow(s: PageState) {
        val current = list.getOrNull(index) ?: return
        when {
            s.ad -> emit(position(), paused = false, buffering = true)
            s.trackId != current.track.uri.substringAfterLast(':') -> return
            s.ended -> { onPage = false; scope.launch { if (repeat == Repeat.TRACK) go(index) else forward() } }
            else -> emit(s.positionMs, s.paused, s.buffering, s.timestampMs, s.durationMs)
        }
    }

    private suspend fun forward() {
        if (index == list.lastIndex && repeat != Repeat.CONTEXT) {
            extend()
            more?.join()
        }
        when {
            index < list.lastIndex -> go(index + 1)
            repeat == Repeat.CONTEXT -> go(0)
            else -> halt(position())
        }
    }

    /** On the queue's last song, what YouTube Music would play next is added, as on the phone. */
    private fun extend() {
        if (index != list.lastIndex || repeat != Repeat.OFF || more?.isActive == true) return
        val from = list
        more = scope.launch {
            val fresh = runCatching { radio(from.last().track.uri) }.getOrDefault(emptyList())
            if (list !== from) return@launch
            val known = from.map { it.track.uri }.toSet()
            list = from + fresh.filter { it.uri !in known }.map(::entry)
            emitQueue()
        }
    }

    private fun position() = state.value?.positionAt(System.currentTimeMillis()) ?: 0

    private fun emit(positionMs: Long, paused: Boolean, buffering: Boolean, at: Long = System.currentTimeMillis(), durationMs: Long = 0) {
        val item = list.getOrNull(index)?.now ?: return
        val length = durationMs.takeIf { it > 0 } ?: item.durationMs
        state.value = PlayerState(
            item.copy(durationMs = length), contextUri, contextName, list.getOrNull(index - 1)?.now, list.getOrNull(index + 1)?.now,
            paused, buffering, positionMs, at, if (buffering) 0.0 else 1.0, shuffle, repeat, PlayerRestrictions(),
        )
        emitQueue()
    }

    private fun emitQueue() {
        val (manual, rest) = list.drop(index + 1).partition { it.manual }
        queue.value = Queue(list.getOrNull(index)?.now, manual.map { it.now }, rest.map { it.now })
    }

    /** The options or the queue changed, not the playback. */
    private fun again() {
        state.value = state.value?.copy(shuffle = shuffle, repeat = repeat, next = list.getOrNull(index + 1)?.now)
        extend()
        emitQueue()
    }

    private suspend fun halt(at: Long) {
        load?.cancel()
        onPage = false
        emit(at, paused = true, buffering = false)
        page.release()
    }

    /** The page is gone: nothing plays any more. */
    fun lost() { state.value = state.value?.copy(isPaused = true, isBuffering = false) }

    override suspend fun pause() = own { if (onPage) page.pause() else halt(position()) }
    override suspend fun resume() = own { if (onPage) page.resume() else if (list.isNotEmpty()) go(index, position()) }
    override suspend fun seek(positionMs: Long) = own {
        if (onPage) page.seek(positionMs) else if (state.value?.isPaused == false) go(index, positionMs) else emit(positionMs, paused = true, buffering = false)
    }
    override suspend fun next() = own { if (list.isNotEmpty()) forward() }
    override suspend fun previous() = own { if (list.isEmpty()) Unit else if (position() > 3_000 || index == 0) seek(0) else go(index - 1) }

    override suspend fun setShuffle(on: Boolean) = own {
        shuffle = on
        val (manual, rest) = list.drop(index + 1).partition { it.manual }
        // The uids count up in the order the songs came: that is their own order.
        list = list.take(index + 1) + manual + if (on) rest.shuffled() else rest.sortedBy { it.now.uid!!.drop(3).toInt() }
        again()
    }

    override suspend fun setRepeat(mode: Repeat) = own { repeat = mode; again() }
    override suspend fun volume() = volume
    override suspend fun setVolume(level: Double) = own { volume = level.coerceIn(0.0, 1.0); level(volume) }

    /** Puts [tracks] right after this song ([next]) or after those already queued. */
    suspend fun enqueue(tracks: List<Track>, next: Boolean) = own {
        val at = if (next) index + 1 else maxOf(index, list.indexOfLast { it.manual }) + 1
        list = list.take(at) + tracks.map { t -> entry(t).also { it.manual = true } } + list.drop(at)
        again()
    }

    private fun find(item: NowPlaying) = list.indexOfFirst { it.now.uid == item.uid }

    override suspend fun skipTo(item: NowPlaying) = own { val at = find(item); if (at >= 0) go(at) }
    override suspend fun removeFromQueue(items: List<NowPlaying>) = own {
        val gone = items.map { it.uid }
        list = list.filterIndexed { i, e -> i <= index || e.now.uid !in gone }
        again()
    }
    override suspend fun clearQueue() = own { list = list.filterIndexed { i, e -> i <= index || !e.manual }; again() }
    override suspend fun moveInQueue(item: NowPlaying, target: NowPlaying, after: Boolean) = own {
        val moved = list.getOrNull(find(item))
        if (moved == null || find(item) <= index || find(target) <= index || item.uid == target.uid) return@own
        list = list - moved
        val at = find(target) + if (after) 1 else 0
        list = list.take(at) + moved + list.drop(at)
        again()
    }

    // DesktopPlayer sends these to Spotify whoever plays; YouTube Music's own songs come through start and enqueue.
    private fun no(): Nothing = throw UnsupportedOperationException("Spotify only")
    override suspend fun play(contextUri: Uri, trackUri: Uri?, index: Int?, positionMs: Long?, order: List<Uri>?) = no()
    override suspend fun addToQueue(uris: List<Uri>) = no()
    override suspend fun playNext(uris: List<Uri>) = no()
    override suspend fun insertInQueue(uris: List<Uri>, before: NowPlaying) = no()
    override suspend fun setSpeed(speed: Double) = no()
}
