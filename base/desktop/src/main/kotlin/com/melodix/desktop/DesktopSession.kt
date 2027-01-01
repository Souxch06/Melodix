// Owns the desktop playback session: launches Chrome, connects the CDP host, builds the
// shared Spotify API (:api-spotify) and keeps the bridge injected after each page load.
// Everything here is desktop-only; no shared module changes.
package com.melodix.desktop

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.myspoti.spotify.bridge.LogMask
import app.myspoti.host.cdp.CdpBrowser
import app.myspoti.host.cdp.CdpHost
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** The language of what Spotify writes (shelves, greeting); empty: Windows' own. */
internal var spotifyLanguage by pref("spotify.language", "")

enum class SessionStage { STARTING_CHROME, WAITING_SIGN_IN, CONNECTING, READY, FAILED }

class DesktopSession(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val _stage = MutableStateFlow(SessionStage.STARTING_CHROME)
    val stage: StateFlow<SessionStage> = _stage

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _api = MutableStateFlow<SpotifyApi?>(null)
    val api: StateFlow<SpotifyApi?> = _api

    private var host: CdpHost? = null
    private var endpoint: String? = null
    private var loops: List<Job> = emptyList()
    private var lastReopen = 0L
    /** What the current player runs on its own (its watchers and polls); dies with it. */
    private var playerJob: Job? = null


    private fun log(line: String) = appLog(line)

    fun start() {
        scope.launch {
            try {
                _stage.value = SessionStage.STARTING_CHROME
                val ep = withContext(Dispatchers.IO) { launchBrowser() }
                endpoint = ep
                LocalAudio.browser = ep
                log("chrome up at $ep")

                _stage.value = SessionStage.CONNECTING
                val cdp = CdpHost.connect(ep)
                host = cdp
                val spotify = SpotifyApi(
                    host = cdp,
                    scope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]).also { playerJob = it }),
                    language = spotifyLanguage.ifEmpty { java.util.Locale.getDefault().language },
                    deviceId = DesktopPaths.deviceId,
                )
                _api.value = spotify
                // A volume drag sends hundreds of calls; only their failures are worth a line.
                spotify.bridge.logger = { if ("volume.set" !in it || "FAILED" in it) log("bridge: $it") }

                // Two keepers, both desktop-side only:
                // 1) re-inject the bridge promptly after every page load (sign-in redirects,
                //    reloads), as the Android host does from onPageFinished;
                // 2) a poll that re-injects anyway and decides "signed in" — a load event
                //    missed between two injections (no replay on the load flow), a sign-in
                //    that finished in another tab, or a bridge that came up anonymously on
                //    the landing page must never strand the UI on the waiting screen, nor
                //    open the app for an anonymous page. READY only when the page is ready
                //    AND its token belongs to a signed-in user (as MyspotiRuntime does).
                val hidden = signedInMarker.exists()
                val loadLoop = scope.launch {
                    while (isActive) {
                        try {
                            cdp.awaitLoad()
                            if (onPlayer(cdp.url())) runCatching { spotify.onPageLoaded() }
                                .onFailure { log("load inject failed: ${it.message}") }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            log("load loop: ${e.message}")
                            delay(500)
                        }
                    }
                }
                val pollLoop = scope.launch {
                    var waitedMs = 0L
                    var askedToSignIn = false
                    var reloadedAtMs = 0L
                    var shown = !hidden
                    while (isActive && _stage.value != SessionStage.READY) {
                        val readyNow = spotify.ready.value
                        var signed = false
                        if (readyNow) {
                            signed = withTimeoutOrNull(4_000) {
                                runCatching { spotify.isSignedIn() }.getOrDefault(false)
                            } ?: false
                        }
                        if (readyNow && signed) {
                            log("page ready and signed in after ${waitedMs / 1000} s")
                            _stage.value = SessionStage.READY
                            runCatching { signedInMarker.createNewFile() }
                            // Signed in: the Chrome window has done its part.
                            runCatching { cdp.minimizeWindow() }.onFailure { log("minimize failed: ${it.message}") }
                            log("player's windows hidden: ${hidePlayerWindow(ep)}")
                            break
                        }
                        // Signed in before, this is only the player starting: nothing is asked of the user.
                        if (!signedInMarker.exists() && _stage.value != SessionStage.WAITING_SIGN_IN) _stage.value = SessionStage.WAITING_SIGN_IN
                        // The account is gone after all (signed out elsewhere, or expired): the form must be seen.
                        if (!shown && waitedMs >= 6_000 && !cookieSignedIn()) {
                            shown = true
                            signedInMarker.delete()
                            log("no account after all: starting again with the sign-in window")
                            retry()
                        }
                        // Keep the bridge in the current page; idempotent (a page that already
                        // has it only re-announces when the host is not ready).
                        if (onPlayer(cdp.url())) withTimeoutOrNull(5_000) { runCatching { spotify.onPageLoaded() } }
                        // Not signed in: straight to Spotify's sign-in form, once.
                        if (readyNow && !signed && !askedToSignIn && !cookieSignedIn()) {
                            askedToSignIn = true
                            runCatching { cdp.evaluate("location.href = 'https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F';") }
                        }
                        // Signed in (the sp_dc cookie is in the profile) but our page is not
                        // the player yet (still on the sign-in page, or sign-in finished in
                        // another tab): send this page to the player; the load loop and the
                        // next injects then bring the bridge up there.
                        if (!readyNow && cookieSignedIn()) {
                            runCatching {
                                cdp.evaluate("if (location.href.startsWith('https://accounts.spotify.com')) location.href = 'https://open.spotify.com/';")
                            }
                        }
                        // The account is connected (its cookie is there) but our page still says nobody is: it was
                        // loaded before the sign-in, or the sign-in went through another window. It never
                        // learns by itself: load the player again.
                        val cookie = !signed && cookieSignedIn()
                        if (mustReload(readyNow, signed, cookie, waitedMs - reloadedAtMs)) {
                            reloadedAtMs = waitedMs
                            log("signed in but the page is not: loading the player again")
                            runCatching {
                                spotify.forgetAccount()
                                spotify.onPageStarting()
                                cdp.navigate("https://open.spotify.com/")
                            }.onFailure { log("reload failed: ${it.message}") }
                        }
                        if (waitedMs % 10_000L == 0L) {
                            log("poll ${waitedMs / 1000} s: ready=$readyNow signedHint=${spotify.signedInHint()} cookie=${cookieSignedIn()} targets=${targetUrls()}")
                        }
                        delay(POLL_MS)
                        waitedMs += POLL_MS
                    }
                }
                // The window closed (by the user, or Chrome ended): without it nothing plays, so it is opened again.
                val watch = scope.launch {
                    cdp.gone.await()
                    val now = System.currentTimeMillis()
                    if (signedInMarker.exists() && mayReopen(lastReopen, now)) {
                        lastReopen = now
                        log("the Chrome window is gone: starting it again")
                        delay(1_000)
                        retry()
                    } else {
                        log("the Chrome window is gone: not opened again by itself")
                        loops.forEach { it.cancel() }
        playerJob?.cancel()
                        _api.value = null
                        _error.value = "La fenêtre Spotify a été fermée. Elle joue la musique : réduisez-la au lieu de la fermer, puis cliquez sur Réessayer."
                        _stage.value = SessionStage.FAILED
                    }
                }
                // What the page complains about, and how playback moves: enough to tell why nothing plays.
                val console = scope.launch {
                    var lines = 0
                    cdp.console.collect { if (lines++ < 300) log("console ${LogMask.shown(it)}") }
                }
                val playback = scope.launch {
                    spotify.player.state
                        .map { s -> s?.let { "paused=${it.isPaused} buffering=${it.isBuffering} ${it.item?.uri}" } ?: "nothing loaded" }
                        .distinctUntilChanged()
                        .collect { log("state: $it") }
                }
                // Signed in before, the window has no business on screen: whatever brings it back while
                // the player starts, it is minimised again (and noted, to find what does it).
                val keeper = scope.launch {
                    if (!hidden) return@launch
                    repeat(90) {
                        // A window Chrome shows again (a redirect, a popup) leaves the taskbar too.
                        if (signedInMarker.exists() && hidePlayerWindow(ep) > 0) log("the player's window came back after $it s: hidden")
                        val state = cdp.windowState()
                        if (state != null && state != "minimized" && signedInMarker.exists()) {
                            log("the player's window is $state after $it s: minimising it")
                            runCatching { cdp.minimizeWindow() }.onFailure { e -> log("minimize failed: ${e.message}") }
                        }
                        delay(1_000)
                    }
                }
                loops = listOf(loadLoop, pollLoop, watch, console, playback, keeper)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("start failed: ${e.stackTraceToString()}")
                _error.value = e.message ?: e.javaClass.simpleName
                _stage.value = SessionStage.FAILED
            }
        }
    }

    /** True when the Melodix Chrome profile holds Spotify's session cookie (names only, see [CdpBrowser]). */
    private suspend fun cookieSignedIn(): Boolean {
        val ep = endpoint ?: return false
        return runCatching { CdpBrowser.cookieNames(ep, "spotify.com") }.getOrNull()?.contains("sp_dc") == true
    }

    /** The open tabs' URLs, for the log line: shows which page the browser is actually on. */
    private suspend fun targetUrls(): String = withContext(Dispatchers.IO) {
        val ep = endpoint ?: return@withContext "?"
        runCatching {
            val text = java.net.URL("$ep/json/list").readText()
            Regex("\"url\":\\s*\"([^\"]+)\"").findAll(text).map { it.groupValues[1] }.distinct().joinToString(", ")
        }.getOrDefault("?")
    }

    /** Re-runs the whole start sequence (used by the error screen's Retry button). */
    fun retry() = restart {}

    /** The language of Spotify's titles goes with the page and every request: both start again with it. */
    fun changeLanguage() = restart { homeFeeds.clear() }

    /** Forgets the Spotify sign-in of this PC and starts again at the sign-in window. */
    fun signOut() = restart {
        signedInMarker.delete()
        runCatching { host?.clearCookies() }.onFailure { log("sign out failed: ${it.message}") }
        forgetAccount()
    }

    private fun restart(before: suspend () -> Unit) {
        loops.forEach { it.cancel() }
        playerJob?.cancel()
        loops = emptyList()
        _error.value = null
        _stage.value = SessionStage.STARTING_CHROME
        scope.launch {
            before()
            withTimeoutOrNull(3_000) { runCatching { host?.closeBrowser() } }
            withContext(Dispatchers.IO) { awaitBrowserExit() }
            host?.close()
            host = null
            endpoint = null
            _api.value = null
            start()
        }
    }

    private val closed = java.util.concurrent.atomic.AtomicBoolean()

    fun close() {
        if (closed.getAndSet(true)) return
        loops.forEach { it.cancel() }
        playerJob?.cancel()
        // Chrome goes with Melodix: left open it keeps playing, and keeps its profile busy so the next start fails.
        kotlinx.coroutines.runBlocking { withTimeoutOrNull(3_000) { runCatching { host?.closeBrowser() } } }
        host?.close()
        scope.cancel()
    }

    internal companion object {
        /** A window the user closes is reopened by itself once; again within two minutes, they mean it. */
        fun mayReopen(last: Long, now: Long) = now - last > 120_000

        /** True where the Web Player lives (an unknown address counts: the page may be mid-load). */
        fun onPlayer(url: String?) = url == null || url == "about:blank" || url.startsWith("https://open.spotify.com")

        /** A ready but anonymous page of a signed-in profile is loaded again, at most every [RELOAD_GAP_MS]. */
        fun mustReload(ready: Boolean, signed: Boolean, cookie: Boolean, sinceLastMs: Long) =
            ready && !signed && cookie && sinceLastMs >= RELOAD_GAP_MS

        private const val RELOAD_GAP_MS = 12_000L
        const val POLL_MS = 2_000L
    }
}

private val logStamp = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.ROOT)
private val logLock = Any()

/** One line in desktop.log, the file the diagnostic report reads. */
internal fun appLog(line: String) {
    runCatching {
        synchronized(logLock) {
            val file = File(DesktopPaths.home, "desktop.log")
            // Kept to its newer half past 2 MB: it is sent by hand with a report.
            if (file.length() > 2_000_000) file.writeText(file.readText().takeLast(1_000_000).substringAfter('\n'))
            file.appendText("${logStamp.format(java.util.Date())} $line\n")
        }
    }
}
