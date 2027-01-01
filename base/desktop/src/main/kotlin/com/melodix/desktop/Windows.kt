package com.melodix.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.rememberTrayState
import app.myspoti.api.MyspotiApi
import app.myspoti.api.PlayerState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.math.roundToInt

internal val onWindows = System.getProperty("os.name").lowercase().startsWith("windows")

internal var closeToTray by pref("tray.close", false)
internal var notifySongs by pref("tray.notify", false)
internal var resumeOnStart by pref("start.resume", false)
internal var keepVolume by pref("volume.keep", true)
private var savedVolume by pref("volume.level", -1f)

/** The player of the signed-in window, for what lives outside it (tray, history). */
internal var currentPlayer by mutableStateOf<DesktopPlayer?>(null)

// ── Single instance ──

/** One Melodix per data folder: two of them would share one Chrome profile, which Chrome refuses. */
internal class SingleInstance(private val dir: File) {
    private var lock: Any? = null
    private var server: ServerSocket? = null

    /** True: this is the one. False: another runs, and was asked to show its window. */
    fun claim(waitMs: Long = 15_000, onSecond: () -> Unit): Boolean {
        val portFile = File(dir, "instance-port.txt")
        val file = RandomAccessFile(File(dir, "instance.lock"), "rw").channel
        val deadline = System.currentTimeMillis() + waitMs
        // The other one may be starting (no port yet) or closing (no port any more): asked again until one of the two is settled.
        while (true) {
            // A disk that cannot lock (some network folders) must not keep Melodix from starting.
            lock = try { file.tryLock() } catch (e: java.nio.channels.OverlappingFileLockException) { null } catch (e: java.io.IOException) { Unit }
            if (lock != null) break
            if (runCatching { Socket(InetAddress.getLoopbackAddress(), portFile.readText().trim().toInt()).close() }.isSuccess) { file.close(); return false }
            if (System.currentTimeMillis() > deadline) { file.close(); return false }
            Thread.sleep(200)
        }
        // Loopback only: no question from the Windows firewall, and nobody else on the network can call.
        val s = ServerSocket(0, 5, InetAddress.getLoopbackAddress()).also { server = it }
        portFile.writeText("${s.localPort}")
        thread(isDaemon = true, name = "second-launch") { while (!s.isClosed) runCatching { s.accept().close(); onSecond() } }
        return true
    }

    /** From here on a new launch waits for this one to end instead of being sent to it. The lock itself goes with the process. */
    fun closing() { runCatching { server?.close() } }
}

// ── Start with Windows ──

private const val RUN_KEY = """HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Run"""

/** The installed program; null when Melodix runs from its sources, which Windows could not start. */
private val installedExe: String? = System.getProperty("jpackage.app-path")?.takeIf { onWindows }
internal val canStartWithWindows: Boolean get() = installedExe != null

private fun reg(vararg args: String): Boolean = runCatching {
    val p = ProcessBuilder("reg.exe", *args).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    p.waitFor() == 0
}.getOrDefault(false)

/** Read from Windows itself: its own settings can turn it off too. */
internal fun startsWithWindows(): Boolean = reg("query", RUN_KEY, "/v", "Melodix")

/** The Run entry as a .reg file: quotes around the path (a user's name may have a space) do not survive a command line. */
internal fun runEntry(exe: String): String =
    "Windows Registry Editor Version 5.00\r\n\r\n[$RUN_KEY]\r\n\"Melodix\"=\"\\\"${exe.replace("\\", "\\\\")}\\\"\"\r\n"

internal fun setStartsWithWindows(on: Boolean) {
    val done = if (on) {
        val file = File(DesktopPaths.home, "autostart.reg")
        file.writeBytes(("\uFEFF" + runEntry(installedExe!!)).toByteArray(Charsets.UTF_16LE))
        reg("import", file.absolutePath).also { file.delete() }
    } else reg("delete", RUN_KEY, "/v", "Melodix", "/f")
    check(done) { "reg.exe" }
}

// ── Files ──

/** Windows' own file window; null when it is closed without a choice. */
internal fun pickFile(title: String, saveAs: String? = null): File? {
    val d = FileDialog(null as Frame?, title, if (saveAs == null) FileDialog.LOAD else FileDialog.SAVE)
    saveAs?.let { d.file = it }
    d.isVisible = true
    return d.file?.let { File(d.directory, it) }
}

internal fun showInExplorer(file: File) {
    if (onWindows) ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start() else java.awt.Desktop.getDesktop().open(file.parentFile)
}

/** What the log may hold of the account: addresses' parameters, e-mail addresses, long keys. */
internal fun scrub(line: String): String = line
    .replace(Regex("""(https?://[^\s?#,"]+)[?#][^\s,"]*"""), "$1?…")
    .replace(Regex("""[\w.+-]+@[\w-]+\.[\w.-]+"""), "[adresse]")
    .replace(Regex("""(?i)(bearer|basic) [^\s,;"']+"""), "$1 [masqué]")
    .replace(Regex("""(?i)(token|cookie|sp_dc|password|authorization)(["']?\s*[:= ]\s*["']?)[^\s,;"']+"""), "$1$2[masqué]")
    .replace(Regex("""[A-Za-z0-9_\-.%]{40,}"""), "[masqué]")

/** What Melodix's memory is made of: Java's own objects, Java's machinery, and the pictures and videos held outside both. */
internal fun memoryLine(): String {
    val bean = java.lang.management.ManagementFactory.getMemoryMXBean()
    fun mb(bytes: Long) = bytes shr 20
    val buffers = java.lang.management.ManagementFactory.getPlatformMXBeans(java.lang.management.BufferPoolMXBean::class.java).sumOf { it.memoryUsed }
    val pictures = synchronized(covers) { covers.values.sumOf { 4L * it.width * it.height } }
    return "mémoire : tas ${mb(bean.heapMemoryUsage.used)}/${mb(bean.heapMemoryUsage.committed)} Mo (max ${mb(bean.heapMemoryUsage.max)}), " +
        "hors tas ${mb(bean.nonHeapMemoryUsage.committed)} Mo, tampons ${mb(buffers)} Mo, pochettes ${mb(pictures)} Mo, Canvas ${if (canvasEnabled) "activé" else "désactivé"}"
}

internal fun writeReport(dir: File = DesktopPaths.home): File {
    val log = File(dir, "desktop.log").takeIf { it.isFile }?.readLines().orEmpty()
    return File(dir, "rapport-melodix.txt").apply {
        writeText(buildString {
            appendLine("Melodix ${appVersion ?: "(développement)"}")
            for (p in listOf("os.name", "os.version", "os.arch", "java.version")) appendLine("$p : ${System.getProperty(p)}")
            appendLine("navigateur : ${findBrowser()?.substringAfterLast('/') ?: "aucun"}")
            appendLine(memoryLine())
            appendLine("\nDernières lignes du journal :")
            log.takeLast(400).forEach { appendLine(scrub(it)) }
        })
    }
}

// ── Icon ──

/** The phone's icon models (AppIconPicker), in its five colours. */
internal enum class IconStyle(val label: String) { ORIGINAL("D’origine"), BLACK("Noir"), NIGHT("Nuit"), COLOR("Couleur"), WHITE("Blanc") }

private var iconStyleName by pref("icon.style", IconStyle.ORIGINAL.name)
internal var iconColor by pref("icon.color", 0)
internal var iconStyle: IconStyle
    get() = IconStyle.entries.firstOrNull { it.name == iconStyleName } ?: IconStyle.ORIGINAL
    set(value) { iconStyleName = value.name }

private fun resource(name: String): ImageBitmap =
    org.jetbrains.skia.Image.makeFromEncoded(IconPainter::class.java.getResourceAsStream("/$name")!!.use { it.readBytes() }).toComposeImageBitmap()
private val glyphPicture by lazy { halves(resource("glyph.png")) }
private val originalIcon by lazy { halves(resource("icon.png")) }

/** The picture and its halves down to 16 px: drawn at a tray icon's size in one step, its thin lines broke up. */
private fun halves(picture: ImageBitmap): List<ImageBitmap> = generateSequence(picture) { p ->
    if (p.width <= 16) null else ImageBitmap(p.width / 2, p.height / 2).also { half ->
        androidx.compose.ui.graphics.Canvas(half).drawImageRect(p, dstSize = IntSize(half.width, half.height), paint = Paint().apply { filterQuality = FilterQuality.Low })
    }
}.toList()

private fun DrawScope.drawIcon(sizes: List<ImageBitmap>, at: Float, side: Float, tint: Color?) {
    val px = side.roundToInt()
    drawImage(sizes.lastOrNull { it.width >= px } ?: sizes.first(), dstOffset = IntOffset(at.roundToInt(), at.roundToInt()), dstSize = IntSize(px, px),
        colorFilter = tint?.let { ColorFilter.tint(it) }, filterQuality = FilterQuality.Low)
}

internal class IconPainter(private val style: IconStyle, private val color: Color) : Painter() {
    override val intrinsicSize = Size(256f, 256f)
    override fun DrawScope.onDraw() {
        if (style == IconStyle.ORIGINAL) { drawIcon(originalIcon, 0f, size.width, null); return }
        val back = when (style) {
            IconStyle.COLOR -> SolidColor(color)
            IconStyle.WHITE -> SolidColor(Color.White)
            IconStyle.NIGHT -> Brush.linearGradient(listOf(lerp(Color.Black, color, 0.28f), lerp(Color.Black, color, 0.06f)))
            else -> SolidColor(Color.Black)
        }
        drawRoundRect(back, Offset.Zero, size, CornerRadius(size.width * 0.22f))
        drawIcon(glyphPicture, size.width * 0.1f, size.width * 0.8f, if (style == IconStyle.COLOR) Color.Black else color)
    }
}

@Composable
internal fun appIcon(): Painter = remember(iconStyle, iconColor) { IconPainter(iconStyle, Accents.getOrElse(iconColor) { Accents[0] }) }

// ── Tray, history: everything that goes on with the window hidden ──

@Composable
internal fun ApplicationScope.Background(onShow: () -> Unit, onQuit: () -> Unit) {
    val player = currentPlayer
    val scope = rememberCoroutineScope()
    val tray = rememberTrayState()
    val state by produceState<PlayerState?>(null, player) { value = null; player?.state?.collect { value = it } }
    LaunchedEffect(player) {
        player?.state?.map { it?.item }?.distinctUntilChangedBy { it?.uri }?.collect { item ->
            if (item != null && notifySongs && player.state.value?.isPaused == false) tray.sendNotification(Notification(item.name, item.artists.joinToString(", ") { it.name }))
        }
    }
    LaunchedEffect(player) {
        try {
            player?.state?.collect { listenCounter.on(it, System.currentTimeMillis()) }
        } finally { listenCounter.on(null, System.currentTimeMillis()) }
    }
    if (!androidx.compose.ui.window.isTraySupported) return
    val item = state?.item
    Tray(
        icon = appIcon(), state = tray, onAction = onShow,
        // Windows cuts a tooltip at 127 characters.
        tooltip = (item?.let { "${it.name} – ${it.artists.joinToString(", ") { a -> a.name }}" } ?: "Melodix").take(120),
    ) {
        if (item != null) Item(item.name.take(60), enabled = false) {}
        Item(if (state?.isPaused == false) "Pause" else "Lecture", enabled = player != null) { player?.let { p -> scope.act { if (p.state.value?.isPaused == false) p.pause() else p.resume() } } }
        Item("Précédent", enabled = item != null) { player?.let { p -> scope.act { p.previous() } } }
        Item("Suivant", enabled = item != null) { player?.let { p -> scope.act { p.next() } } }
        Separator()
        Item("Mini-lecteur", enabled = player != null) { miniOpen = true }
        Item("Ouvrir", onClick = onShow)
        Item("Quitter", onClick = onQuit)
    }
}

internal val listenCounter = ListenCounter { if (!pauseHistory) listenHistory.add(it) }

/** Once signed in: the volume Melodix was left at, then the song it was left on. Not while another device holds the playback: both would act there. */
internal suspend fun restorePlayback(api: MyspotiApi, player: DesktopPlayer) {
    runCatching { api.devices.refresh() }
    playsHere = { api.devices.devices.value.none { it.active && !it.local } }
    volumeRestored = false
    val since = System.currentTimeMillis()
    // The player takes a volume only once it holds something: before that it answers "No such device".
    val last = player.spotify.state.filter { it?.item != null }.first()
    if (keepVolume && savedVolume >= 0f && playsHere()) runCatching { player.spotify.setVolume(savedVolume.toDouble()) }
    volumeRestored = true
    // Not long after the start: music that began minutes later would be a surprise.
    if (resumeOnStart && System.currentTimeMillis() - since < 30_000 && last?.isPaused == true && playsHere()) runCatching { player.spotify.resume() }
    // Read at each song and pause: a PC switched off keeps it nearly right.
    player.spotify.state.map { it?.item?.uri to it?.isPaused }.distinctUntilChanged().collect { saveVolume(player) }
}

private var playsHere: () -> Boolean = { true }
private var volumeRestored = false

internal suspend fun saveVolume(player: DesktopPlayer) {
    // Never before the kept volume is back: the player's own would overwrite it.
    if (keepVolume && volumeRestored && playsHere()) withTimeoutOrNull(2_000) { runCatching { savedVolume = player.spotify.volume().toFloat() } }
}
