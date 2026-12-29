// Starts the system Chrome (or Edge/Chromium) with a Melodix-owned profile and a debug port,
// so the desktop app can drive the Web Player page through :host-cdp without the user
// learning any Chrome flags. The user signs in once inside that Chrome window; the session
// then lives in the profile folder and the app reuses it on later runs.
package com.melodix.desktop

import kotlinx.coroutines.runBlocking
import java.net.URL
import app.myspoti.host.cdp.CdpBrowser
import java.io.File
import java.net.ServerSocket

/**
 * Where Melodix keeps its desktop state: %LOCALAPPDATA%\MelodixData on Windows, ~/.local/share/Melodix
 * elsewhere. Never %LOCALAPPDATA%\Melodix: the installer puts the program there and empties that
 * folder at each update, the Spotify sign-in with it.
 */
object DesktopPaths {
    val home: File = run {
        val localAppData = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
        when {
            localAppData != null -> File(localAppData, "MelodixData")
            System.getProperty("os.name").lowercase().contains("win") -> File(System.getProperty("user.home"), "AppData/Local/MelodixData")
            else -> File(System.getProperty("user.home"), ".local/share/Melodix")
        }.apply { mkdirs() }
    }

    /** The Chrome profile that holds the Spotify sign-in for this install. */
    val chromeProfile: File = File(home, "chrome-profile").apply { mkdirs() }

    /** A stable per-install device id, so Spotify sees one device across launches. */
    val deviceId: String by lazy {
        val file = File(home, "device-id.txt")
        val existing = if (file.isFile) runCatching { file.readText().trim() }.getOrNull() else null
        existing?.takeIf { it.length >= 8 } ?: java.util.UUID.randomUUID().toString()
            .also { runCatching { file.writeText(it) } }
    }
}

private fun freePort(): Int =
    // Bind only to 127.0.0.1, never 0.0.0.0: a wildcard listen socket makes Windows
    // Firewall prompt the user on first launch. Loopback needs no firewall rule.
    ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }

/**
 * Finds a browser binary: Chrome first, then the Chromium flavours, then Edge.
 * Returns null when none is installed (the UI then tells the user what to install).
 */
fun findBrowser(): String? {
    val os = System.getProperty("os.name").lowercase()
    val candidates = when {
        os.contains("win") -> listOf(
            "C:/Program Files/Google/Chrome/Application/chrome.exe",
            "C:/Program Files (x86)/Google/Chrome/Application/chrome.exe",
            listOf(System.getenv("LOCALAPPDATA"), "Google", "Chrome", "Application", "chrome.exe").joinToString("/") { it.orEmpty() },
            "C:/Program Files/Microsoft/Edge/Application/msedge.exe",
            "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe",
        )
        os.contains("mac") -> listOf(
            "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
            "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
            "/Applications/Chromium.app/Contents/MacOS/Chromium",
        )
        else -> listOf(
            "/usr/bin/google-chrome", "/usr/bin/google-chrome-stable", "/usr/bin/chromium",
            "/usr/bin/chromium-browser", "/usr/bin/microsoft-edge", "/usr/bin/brave-browser",
        )
    }
    return candidates.firstOrNull { it.isNotBlank() && File(it).exists() }
}

private val portFile = File(DesktopPaths.home, "browser-port.txt")
/** Written once an account is connected: the next starts keep the sign-in window out of sight. */
internal val signedInMarker = File(DesktopPaths.home, "signed-in")
private var browserProcess: Process? = null

/** After it was asked to close: the profile is free again (or the browser is made to let go). */
internal fun awaitBrowserExit() {
    val port = runCatching { portFile.readText().trim().toInt() }.getOrNull()
    val deadline = System.currentTimeMillis() + 5_000
    // Taken over from an earlier Melodix, it is not our process: its port going quiet is the sign.
    while (System.currentTimeMillis() < deadline && (browserProcess?.isAlive == true || port != null && answers(port))) Thread.sleep(100)
    browserProcess?.destroy()
}

private fun answers(port: Int): Boolean = runCatching {
    val conn = URL("http://127.0.0.1:$port/json/version").openConnection() as java.net.HttpURLConnection
    conn.connectTimeout = 1_000
    conn.readTimeout = 1_000
    conn.responseCode == 200 && "webSocketDebuggerUrl" in conn.inputStream.bufferedReader().readText()
}.getOrDefault(false)

/** What the player's browser can do without; [hidden], nobody sees its page, so no pictures and no graphics process either. */
internal fun lightFlags(hidden: Boolean): List<String> =
    listOf("--disable-extensions", "--disable-sync", "--disable-default-apps", "--renderer-process-limit=2") +
        if (hidden) listOf("--blink-settings=imagesEnabled=false", "--disable-gpu") else emptyList()

/**
 * Starts the browser with [DesktopPaths.chromeProfile] and a free debug port, already on the
 * Web Player page. Returns the CDP endpoint (`http://127.0.0.1:<port>`).
 */
fun launchBrowser(): String {
    val browser = findBrowser()
        ?: error("Aucun Chrome ou Edge trouvé. Installez Google Chrome, puis relancez Melodix.")
    // Still open from a Melodix that was killed: a second one on the same profile would never answer.
    portFile.takeIf { it.isFile }?.let { runCatching { it.readText().trim().toInt() }.getOrNull() }?.let { if (answers(it)) return "http://127.0.0.1:$it" }
    val port = freePort()
    val hidden = signedInMarker.exists()
    val args = listOf(
        browser,
        "--user-data-dir=${DesktopPaths.chromeProfile.absolutePath}",
        "--remote-debugging-port=$port",
        "--remote-debugging-address=127.0.0.1",
        "--no-first-run",
        "--no-default-browser-check",
        // Newer Chrome refuses the debug port on the default profile dir; ours is dedicated,
        // but the flag is what keeps the endpoint reachable at all on current builds.
        "--remote-allow-origins=*",
        "--window-size=520,760",
        // Born off the screen when nobody has to see it: it showed for an instant before it was hidden.
        if (hidden) "--window-position=-32000,-32000" else "--window-position=120,80",
        // A bare window (no tabs, no address bar): it looks like part of Melodix and is only
        // used to sign in, then minimised. It keeps playing there, so no background throttling.
        "--disable-background-timer-throttling",
        "--disable-backgrounding-occluded-windows",
        "--disable-renderer-backgrounding",
        // Windows' own "this window is hidden" test, and the slowing of timers that follows it.
        "--disable-features=CalculateNativeWinOcclusion,IntensiveWakeUpThrottling",
        // Melodix's own sound starts in a page nobody clicks in.
        "--autoplay-policy=no-user-gesture-required",
        // The language of Spotify's own titles (greeting, shelves).
        "--lang=${spotifyLanguage.ifEmpty { java.util.Locale.getDefault().toLanguageTag() }}",
        // Signed in before: there is nothing to ask, so no window is born on screen (one is made minimised below).
        if (hidden) "--no-startup-window" else "--app=$PLAYER_URL",
    ) + lightFlags(hidden)
    browserProcess = ProcessBuilder(args).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    // Wait until the debugging endpoint answers, so CdpHost.connect finds its tab at once.
    val deadline = System.currentTimeMillis() + 30_000
    while (System.currentTimeMillis() < deadline) {
        if (answers(port)) {
            runCatching { portFile.writeText("$port") }
            val endpoint = "http://127.0.0.1:$port"
            if (hidden) { openHidden(endpoint); runBlocking { hidePlayerWindow(endpoint) } }
            return endpoint
        }
        Thread.sleep(250)
    }
    error("Chrome est ouvert mais ne répond pas. Fermez les fenêtres Chrome de Melodix et réessayez.")
}

private const val PLAYER_URL = "https://open.spotify.com/"

/** The player's window, minimised; waits until its tab is listed, so none is opened a second time. */
private fun openHidden(endpoint: String) {
    runBlocking { CdpBrowser.openMinimized(endpoint, PLAYER_URL) }
    val until = System.currentTimeMillis() + 5_000
    while (System.currentTimeMillis() < until && PLAYER_URL !in URL("$endpoint/json/list").readText()) Thread.sleep(100)
}
