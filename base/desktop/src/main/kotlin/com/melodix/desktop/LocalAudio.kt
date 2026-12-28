package com.melodix.desktop

import androidx.compose.runtime.snapshotFlow
import app.myspoti.api.NowPlaying
import app.myspoti.api.Player
import app.myspoti.api.PlayerRestrictions
import app.myspoti.api.PlayerState
import app.myspoti.api.Queue
import app.myspoti.api.Repeat
import app.myspoti.api.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/** Plays the user's own files and the radio, in a hidden page of Melodix's Chrome ([AudioPage]). One for the whole app. */
internal object LocalAudio : Player {
    /** Where Melodix's Chrome answers now; DesktopSession sets it, at each start of Chrome. */
    @Volatile var browser: String? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** One change at a time: the user's actions and what the page tells. */
    private val lock = Mutex()
    private val events = Channel<JsonObject>(Channel.UNLIMITED)

    private var page: AudioPage? = null
    private var pageBrowser: String? = null
    private var queueNow = LocalQueue()
    /** What the page holds; null when it must be given again (new page, radio stopped). */
    private var loaded: Entry? = null
    private var paused = true
    private var buffering = false
    private var positionMs = 0L
    private var positionAt = 0L
    private var durationMs = 0L
    private var rate = 1.0
    private var level = 1.0
    private var failures = 0

    override val state = MutableStateFlow<PlayerState?>(null)
    override val queue = MutableStateFlow<Queue?>(null)

    init {
        scope.launch { for (e in events) lock.withLock { quietly { on(e) } } }
        scope.launch { snapshotFlow { effectsScript() }.drop(1).collect { script -> lock.withLock { quietly { page?.run(script) } } } }
    }

    /** Plays [entries] from [index] in place of what [player] (the app's) was playing. */
    suspend fun start(player: Player, entries: List<Entry>, index: Int = 0, shuffle: Boolean = false) {
        lock.withLock { page() }
        // Outside the lock: the player it takes over from may be this one's own queue.
        if (player is DesktopPlayer && player.holder.value !== this) {
            withTimeoutOrNull(1_500) { runCatching { player.spotify.volume() }.getOrNull() }?.let { level = it }
            player.take(this)
        }
        lock.withLock {
            queueNow = LocalQueue.of(entries, index, shuffle, queueNow.repeat)
            failures = 0
            load()
        }
    }

    // ── The page ──

    private suspend fun page(): AudioPage {
        val chrome = checkNotNull(browser) { "Chrome is not started" }
        page?.takeIf { it.alive && pageBrowser == chrome }?.let { return it }
        page?.close()
        page = null
        loaded = null
        return AudioPage.open(chrome, { events.trySend(it) }, { events.trySend(buildJsonObject { put("t", "gone") }) }).also {
            page = it
            pageBrowser = chrome
            it.run(effectsScript())
            it.run("volume($level, 0)")
        }
    }

    /** Gives the page the current entry, from [fromMs]. */
    private suspend fun load(fromMs: Long = 0, fade: Boolean = false) {
        val entry = queueNow.current ?: return
        val page = page()
        paused = false
        buffering = true
        durationMs = entry.item.durationMs
        at(fromMs)
        publish()
        page.run("load(" + buildJsonObject {
            put("url", entry.file?.let(AudioServer::file) ?: AudioServer.stream(entry.stream!!))
            put("uid", entry.uid); put("live", entry.stream != null); put("pos", fromMs / 1000.0); put("fade", fade)
            put("title", entry.item.name); put("artist", entry.item.artists.joinToString(", ") { it.name })
        } + ")")
        loaded = entry
    }

    private suspend fun on(e: JsonObject) {
        fun number(key: String) = (e[key] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        fun flag(key: String) = (e[key] as? JsonPrimitive)?.booleanOrNull == true
        val type = (e["t"] as JsonPrimitive).content
        if (type == "gone") {
            if (page?.alive == true) return // Already another one.
            at(positionNow())
            page = null; loaded = null; paused = true; buffering = false
            return publish()
        }
        val entry = queueNow.current ?: return
        if ((e["uid"] as? JsonPrimitive)?.contentOrNull != entry.uid) return // Told by a song already left.
        when (type) {
            "state" -> {
                paused = flag("paused")
                buffering = flag("waiting")
                rate = number("rate")
                if (number("dur") > 0) durationMs = (number("dur") * 1000).toLong()
                at((number("pos") * 1000).toLong())
                if (!paused && !buffering) failures = 0
                publish()
            }
            // The next song comes in over the end of this one.
            "near" -> if (queueNow.repeat != Repeat.TRACK) queueNow.next()?.let { queueNow = it; load(fade = true) }
            "ended" -> if (entry.stream != null) again(entry) else if (queueNow.repeat == Repeat.TRACK) load() else advance()
            "error" -> if (entry.stream != null) again(entry) else {
                notice = "Impossible de lire « ${entry.item.name} »."
                if (++failures < 5) advance() else halt()
            }
            "next" -> goNext()
            "previous" -> goPrevious()
        }
    }

    /** A radio that stopped: asked again a few times before giving up. */
    private suspend fun again(entry: Entry) {
        if (++failures > 3) { notice = "La station « ${entry.item.name} » ne répond pas."; return halt() }
        buffering = true
        publish()
        scope.launch {
            delay(1_500)
            lock.withLock { if (queueNow.current === entry && !paused) quietly { load() } }
        }
    }

    private suspend fun advance() {
        queueNow = queueNow.next() ?: return halt()
        load()
    }

    private suspend fun halt() {
        page?.run("stop()")
        loaded = null
        paused = true
        buffering = false
        at(0)
        publish()
    }

    private suspend fun goNext() {
        val next = queueNow.next() ?: return
        queueNow = next
        load()
    }

    private suspend fun goPrevious() {
        if (positionNow() <= 3_000) queueNow.previous()?.let { queueNow = it }
        load()
    }

    // ── The app's player ──

    /** Never asked: [DesktopPlayer] gives what has a Spotify address to Spotify, the rest comes through [start]. */
    override suspend fun play(contextUri: Uri, trackUri: Uri?, index: Int?, positionMs: Long?, order: List<Uri>?) = throw UnsupportedOperationException()

    override suspend fun pause() = lock.withLock {
        paused = true
        at(positionNow())
        // A radio goes on without us: it is left, and taken again where it will be.
        if (queueNow.current?.stream != null) { page?.run("stop()"); loaded = null; buffering = false } else page?.run("pause()")
        publish()
    }

    override suspend fun pauseSlowly(fadeMs: Long) {
        page?.run("volume(0, ${fadeMs / 1000.0})")
        try {
            delay(fadeMs)
            pause()
        } finally { withContext(NonCancellable) { quietly { page?.run("volume($level, 0.05)") } } }
    }

    override suspend fun resume() = lock.withLock {
        val entry = queueNow.current ?: return@withLock
        val page = page()
        if (loaded !== entry) return@withLock load(if (entry.stream != null) 0 else positionMs)
        paused = false
        page.run("play()")
        publish()
    }

    override suspend fun seek(positionMs: Long) = lock.withLock {
        if (queueNow.current?.stream != null) return@withLock
        at(positionMs.coerceIn(0, maxOf(0, durationMs)))
        if (loaded === queueNow.current) page?.run("seek(${positionMs / 1000.0})")
        publish()
    }

    override suspend fun next() = lock.withLock { goNext() }
    override suspend fun previous() = lock.withLock { if (queueNow.current != null) goPrevious() }
    override suspend fun setShuffle(on: Boolean) = change { it.shuffled(on) }
    override suspend fun setRepeat(mode: Repeat) = change { it.copy(repeat = mode) }
    override suspend fun addToQueue(uris: List<Uri>) = change { it.copy(queued = it.queued + entries(uris)) }
    override suspend fun playNext(uris: List<Uri>) = change { it.copy(queued = entries(uris) + it.queued) }
    override suspend fun insertInQueue(uris: List<Uri>, before: NowPlaying) = change { it.inserted(entries(uris), before.uid.orEmpty()) }
    override suspend fun removeFromQueue(items: List<NowPlaying>) = change { q -> q.without(items.mapNotNull { it.uid }.toSet()) }
    override suspend fun clearQueue() = change { it.copy(queued = emptyList()) }
    override suspend fun moveInQueue(item: NowPlaying, target: NowPlaying, after: Boolean) = change { it.moved(item.uid.orEmpty(), target.uid.orEmpty(), after) }
    override suspend fun skipTo(item: NowPlaying) = lock.withLock {
        queueNow = queueNow.jump(item.uid.orEmpty()) ?: return@withLock
        load()
    }

    override suspend fun volume() = level
    override suspend fun setVolume(level: Double) {
        this.level = level.coerceIn(0.0, 1.0)
        page?.run("volume(${this.level})")
    }

    override suspend fun setSpeed(speed: Double) { effectSpeed = speed.toFloat().coerceIn(0.5f, 2f) }

    private fun entries(uris: List<Uri>) = uris.mapNotNull { LocalLibrary.byId(it.substringAfterLast(':'))?.entry() }

    private suspend fun change(how: (LocalQueue) -> LocalQueue) = lock.withLock { queueNow = how(queueNow); publish() }

    // ── What the app sees ──

    private fun at(ms: Long) { positionMs = ms; positionAt = System.currentTimeMillis() }
    private fun positionNow() = state.value?.positionAt(System.currentTimeMillis()) ?: 0

    private fun publish() {
        val q = queueNow
        val entry = q.current ?: return
        val live = entry.stream != null
        val item = entry.item.copy(durationMs = durationMs)
        state.value = PlayerState(
            item, contextUri = if (live) "melodix:radio" else "melodix:local", contextName = if (live) "Radio en direct" else "Fichiers locaux",
            previous = q.played.lastOrNull()?.item, next = (q.queued + q.upcoming).firstOrNull()?.item,
            // While it loads the clock waits too.
            isPaused = paused, isBuffering = buffering, positionMs = positionMs, timestampMs = positionAt, speed = if (buffering) 0.0 else rate,
            shuffle = q.shuffle, repeat = q.repeat, restrictions = PlayerRestrictions(canSeek = !live, canSkipNext = q.next() != null, canSkipPrevious = !live),
        )
        queue.value = Queue(item, q.queued.map { it.item }, q.upcoming.map { it.item })
    }

    /** For what no user action waits on: a failure leaves things as they are. */
    private suspend fun quietly(action: suspend () -> Unit) {
        try { action() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
    }
}
