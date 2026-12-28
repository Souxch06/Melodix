package com.melodix.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.myspoti.api.Track
import app.myspoti.api.Uri
import app.myspoti.host.cdp.CdpBrowser
import app.myspoti.host.cdp.CdpPageHost
import app.myspoti.ytmusic.Ytm
import app.myspoti.ytmusic.YtmAccount
import app.myspoti.ytmusic.YtmActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.io.File
import java.util.Locale

/**
 * YouTube Music's account: the official site in a second small window of Melodix's Chrome, beside
 * Spotify's, shown for the sign-in then minimised. The sign-in stays in the same Chrome profile.
 * [endpoint] and [openWindow] are Melodix's own Chrome; the tests give another.
 */
internal class YtmSession(
    private val endpoint: () -> String? = ::chromeEndpoint,
    private val openWindow: (url: String) -> Unit = ::openChromeWindow,
) {
    enum class Stage { OFF, OPENING, SIGN_IN, ON }

    var stage by mutableStateOf(Stage.OFF)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var account: YtmAccount? = null
        private set
    var player: YtmPlayer? = null
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient()
    private var job: Job? = null

    /** Opens the account: at once when it is signed in, else through the sign-in window if [ask]. */
    fun connect(ask: Boolean) {
        if (job?.isActive == true) return
        error = null
        job = scope.launch {
            try {
                val chrome = endpoint() ?: error("no browser")
                // Names only: a PC that never signed in gets no window until it asks for one.
                if (ask || "SAPISID" in CdpBrowser.cookieNames(chrome, "youtube.com")) run(chrome, ask)
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                if (ask) error = "La connexion à YouTube Music n’a pas abouti. Réessayez."
            }
        }
    }

    /** Gives up a sign-in under way. */
    fun cancel() { job?.cancel() }

    /** Forgets the Google account on this PC and closes its window. */
    suspend fun disconnect() {
        account?.signOut()
        job?.cancelAndJoin()
    }

    suspend fun liked(tracks: List<Track>): List<Boolean> = tracks.map { signedIn().actions.rating(it.uri) == YtmActions.Rating.LIKE }

    suspend fun like(uri: Uri, on: Boolean) = signedIn().actions.rate(uri, if (on) YtmActions.Rating.LIKE else YtmActions.Rating.INDIFFERENT)

    private fun signedIn() = checkNotNull(account) { "YouTube Music is closed" }

    private suspend fun run(chrome: String, ask: Boolean) {
        stage = Stage.OPENING
        val host = window(chrome)
        val live = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val id = host.send("Target.getTargetInfo", buildJsonObject {})["targetInfo"]!!.jsonObject["targetId"]!!.jsonPrimitive.content
            if (Ytm.signedIn(host.header(Ytm.ORIGIN))) minimize(host) else signIn(host, chrome, id)
            var opened = open(host, live)
            if (opened.page.signedIn != true) {
                // Google ended that session: its cookies are there but the site shows a visitor.
                if (!ask) return
                show(host)
                signIn(host, chrome, id)
                opened = open(host, live)
                check(opened.page.signedIn == true) { "still a visitor" }
            }
            opened.refreshSignIn()
            player = ytmPlayer(opened, live)
            account = opened
            stage = Stage.ON
            while (windowOpen(chrome, id)) delay(3_000)
        } finally {
            player?.lost()
            stage = Stage.OFF
            account = null
            player = null
            live.cancel()
            withContext(NonCancellable) { withTimeoutOrNull(2_000) { runCatching { host.send("Page.close", buildJsonObject {}) } } }
            host.close()
        }
    }

    /** Attaches to a new bare window, on a page of the site too plain to start or redirect anything. */
    private suspend fun window(chrome: String): CdpPageHost {
        if (!hasPage(chrome)) {
            withContext(Dispatchers.IO) { openWindow(START_URL) }
            withTimeoutOrNull(15_000) { while (!hasPage(chrome)) delay(200) }
        }
        return CdpPageHost.connect(Ytm.ORIGIN, START_URL, Ytm.SESSION_URLS, chrome)
    }

    /** Google's own form, filled by the user; over once it comes back to YouTube Music. */
    private suspend fun signIn(host: CdpPageHost, chrome: String, id: String) = coroutineScope {
        stage = Stage.SIGN_IN
        // Listening before the page moves: a load that comes first would be missed.
        val back = async(start = CoroutineStart.UNDISPATCHED) { host.loads.first(Ytm::signInDone) }
        host.navigate(Ytm.SIGN_IN_URL)
        while (!back.isCompleted) {
            check(windowOpen(chrome, id)) { "window closed" }
            delay(1_000)
        }
        stage = Stage.OPENING
        minimize(host)
    }

    private suspend fun open(host: CdpPageHost, live: CoroutineScope): YtmAccount {
        val account = YtmAccount(host, host, http, live, { "fr" }, { Locale.getDefault().country.takeIf { it.length == 2 } ?: "FR" })
        account.open()
        withTimeout(30_000) { account.bridge.ready.first { it } }
        return account
    }

    private suspend fun pages(chrome: String): List<JsonObject> = withContext(Dispatchers.IO) {
        val answer = java.net.URL("$chrome/json/list").openConnection().apply { connectTimeout = 5_000; readTimeout = 5_000 }
        Json.parseToJsonElement(answer.getInputStream().bufferedReader().use { it.readText() }).jsonArray.map { it.jsonObject }
    }

    private suspend fun hasPage(chrome: String) =
        pages(chrome).any { it["type"]?.jsonPrimitive?.content == "page" && it["url"]?.jsonPrimitive?.content.orEmpty().startsWith(Ytm.ORIGIN) }

    /** False once the user closed the window, or Chrome went with a Spotify sign-out. */
    private suspend fun windowOpen(chrome: String, id: String) =
        runCatching { pages(chrome).any { it["id"]?.jsonPrimitive?.content == id } }.getOrDefault(false)

    private suspend fun minimize(host: CdpPageHost) = place(host, "minimized")
    private suspend fun show(host: CdpPageHost) = place(host, "normal")
    private suspend fun place(host: CdpPageHost, state: String) {
        val window = host.send("Browser.getWindowForTarget", buildJsonObject {})["windowId"] ?: return
        host.send("Browser.setWindowBounds", buildJsonObject { put("windowId", window); putJsonObject("bounds") { put("windowState", state) } })
    }

    private companion object { const val START_URL = "${Ytm.ORIGIN}/robots.txt" }
}

internal fun Uri.isYtm() = startsWith("ytmusic:")

/** The player on [account]'s page. */
internal fun ytmPlayer(account: YtmAccount, scope: CoroutineScope) = YtmPlayer(
    account.page, { account.page.setAudible(true) },
    { account.host.evaluate("document.querySelectorAll('video,audio').forEach(m => { m.volume = $it })") },
    { account.actions.radio(it) }, scope,
)

/** Melodix's one YouTube Music account. */
internal val ytm = YtmSession()

private fun chromeEndpoint(): String? =
    runCatching { "http://127.0.0.1:" + File(DesktopPaths.home, "browser-port.txt").readText().trim().toInt() }.getOrNull()

/** The same program on the same profile hands the page to the Chrome already running, as a window without tabs. */
private fun openChromeWindow(url: String) {
    ProcessBuilder(findBrowser() ?: error("no browser"), "--user-data-dir=${DesktopPaths.chromeProfile.absolutePath}", "--window-size=520,760", "--app=$url")
        .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
}
