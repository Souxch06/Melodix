// Owns the desktop playback session: launches Chrome, connects the CDP host, builds the
// shared Spotify API (:api-spotify) and keeps the bridge injected after each page load.
// Everything here is desktop-only; no shared module changes.
package com.melodix.desktop

import app.myspoti.host.cdp.CdpBrowser
import app.myspoti.host.cdp.CdpHost
import app.myspoti.spotify.SpotifyApi
import app.myspoti.spotify.AccountPlan
import app.myspoti.spotify.bridge.AdBlock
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
import java.text.SimpleDateFormat
import java.util.Date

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

    private val logFile: File = File(DesktopPaths.home, "desktop.log")
    private val stamp = SimpleDateFormat("HH:mm:ss.SSS")

    private fun log(line: String) {
        runCatching {
            synchronized(this) {
                logFile.appendText("${stamp.format(Date())} $line\n")
            }
        }
    }

    fun start() {
        AdBlock.setActive(false)
        AccountPlan.set(null)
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
                    scope = scope,
                    language = spotifyLanguage.ifEmpty { java.util.Locale.getDefault().language },
                    deviceId = DesktopPaths.deviceId,
                )
                _api.value = spotify
                spotify.bridge.logger = { log("bridge: $it") }

                // Two keepers, both desktop-side only:
                // 1) re-inject the bridge promptly after every page load (sign-in redirects,
                //    reloads), as the Android host does from onPageFinished;
                // 2) a poll that re-injects anyway and decides "signed in" — a load event
                //    missed between two injections (no replay on the load flow), a sign-in
                //    that finished in another tab, or a bridge that came up anonymously on
                //    the landing page must never strand the UI on the waiting screen, nor
                //    open the app for an anonymous page. READY only when the page is ready
                //    AND its token belongs to a signed-in user (as MyspotiRuntime does).
                val loadLoop = scope.launch {
                    while (isActive) {
                        try {
                            cdp.awaitLoad()
                            runCatching { spotify.onPageLoaded() }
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
                            // Signed in: the Chrome window has done its part.
                            runCatching { cdp.minimizeWindow() }.onFailure { log("minimize failed: ${it.message}") }
                            break
                        }
                        if (_stage.value != SessionStage.WAITING_SIGN_IN) _stage.value = SessionStage.WAITING_SIGN_IN
                        // Keep the bridge in the current page; idempotent (a page that already
                        // has it only re-announces when the host is not ready).
                        withTimeoutOrNull(5_000) { runCatching { spotify.onPageLoaded() } }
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
                        if (waitedMs % 10_000L == 0L) {
                            log("poll ${waitedMs / 1000} s: ready=$readyNow signedHint=${spotify.signedInHint()} cookie=${cookieSignedIn()} targets=${targetUrls()}")
                        }
                        delay(POLL_MS)
                        waitedMs += POLL_MS
                    }
                }
                // Desktop runs the local Web Player. Match Android's account-plan gate:
                // unknown plans fail closed, and Premium accounts never activate ad filtering.
                val adBlockLoop = scope.launch {
                    var lastSignedIn = false
                    while (isActive) {
                        val signedIn = readyAndSignedIn(spotify)
                        if (!signedIn) {
                            if (lastSignedIn || AccountPlan.premium.value != null) {
                                AccountPlan.set(null)
                                AdBlock.setActive(false)
                                log("ad blocker off: account not signed in")
                            }
                            lastSignedIn = false
                        } else {
                            lastSignedIn = true
                            if (AccountPlan.premium.value == null) {
                                val plan = runCatching {
                                    AccountPlan.fromAnswer(
                                        spotify.raw.gql("accountAttributes", kotlinx.serialization.json.buildJsonObject { })
                                    )
                                }.getOrNull()
                                if (plan != null) {
                                    AccountPlan.set(plan)
                                    AdBlock.setActive(AdBlock.activeFor(
                                        elsewhere = false, activeId = null, chosenId = null,
                                        jamMember = false, premium = plan, mirroring = false,
                                    ))
                                    log("ad blocker ${if (plan) "off (Premium)" else "on (free account)"}")
                                } else {
                                    AdBlock.setActive(false)
                                    log("account plan unavailable; ad blocker remains off")
                                }
                            }
                        }
                        delay(PLAN_CHECK_MS)
                    }
                }
                loops = listOf(loadLoop, pollLoop, adBlockLoop)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("start failed: ${e.stackTraceToString()}")
                _error.value = e.message ?: e.javaClass.simpleName
                _stage.value = SessionStage.FAILED
            }
        }
    }

    private suspend fun readyAndSignedIn(spotify: SpotifyApi): Boolean =
        spotify.ready.value && withTimeoutOrNull(4_000) {
            runCatching { spotify.isSignedIn() }.getOrDefault(false)
        } == true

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
        runCatching { host?.clearCookies() }.onFailure { log("sign out failed: ${it.message}") }
        AdBlock.setActive(false)
        AccountPlan.set(null)
        forgetAccount()
    }

    private fun restart(before: suspend () -> Unit) {
        loops.forEach { it.cancel() }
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

    fun close() {
        loops.forEach { it.cancel() }
        // Chrome goes with Melodix: left open it keeps playing, and keeps its profile busy so the next start fails.
        kotlinx.coroutines.runBlocking { withTimeoutOrNull(3_000) { runCatching { host?.closeBrowser() } } }
        host?.close()
        scope.cancel()
    }

    private companion object {
        const val POLL_MS = 2_000L
        const val PLAN_CHECK_MS = 60_000L
    }
}
