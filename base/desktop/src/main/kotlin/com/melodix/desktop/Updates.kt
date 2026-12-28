package com.melodix.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The installed version, null when run from the sources. */
internal val appVersion: String? = System.getProperty("jpackage.app-version")

internal const val PROJECT_URL = "https://github.com/Souxch06/Melodix"

/** A Windows installer on GitHub. [sha256]: as GitHub gives it, empty when it does not. */
internal data class WindowsRelease(val version: String, val notes: String, val url: String, val fileName: String, val size: Long, val sha256: String)

/** "1.0.10" is newer than "1.0.9"; what is not a number counts 0. */
internal fun isNewer(candidate: String, current: String): Boolean {
    fun parts(v: String) = v.removePrefix("v").substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(candidate)
    val b = parts(current)
    return (0 until maxOf(a.size, b.size)).map { a.getOrElse(it) { 0 }.compareTo(b.getOrElse(it) { 0 }) }.firstOrNull { it != 0 }?.let { it > 0 } ?: false
}

private val versionIn = Regex("""\d+(\.\d+)+""")

/** The newest release with a Windows installer in GitHub's list; null when none has one (the repository also holds the phone's). */
internal fun newestWindows(json: String): WindowsRelease? = Json.parseToJsonElement(json).jsonArray.mapNotNull { r ->
    val o = r.jsonObject
    fun JsonElement?.text() = this?.jsonPrimitive?.content.orEmpty()
    if (o["draft"].text() == "true" || o["prerelease"].text() == "true") return@mapNotNull null
    val files = o["assets"]?.jsonArray.orEmpty().map { it.jsonObject }
    val file = listOf(".msi", ".exe").firstNotNullOfOrNull { end -> files.firstOrNull { it["name"].text().endsWith(end, ignoreCase = true) } } ?: return@mapNotNull null
    val name = file["name"].text()
    val url = file["browser_download_url"].text().takeIf { it.startsWith("$PROJECT_URL/releases/download/") } ?: return@mapNotNull null
    // The installer's own number (the build's) is what the installed version is compared with; the tag is the phone's.
    val version = versionIn.find(name)?.value ?: o["tag_name"].text().removePrefix("v")
    WindowsRelease(version, o["body"].text(), url, name, file["size"]?.jsonPrimitive?.long ?: 0, file["digest"].text().takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:").orEmpty())
}.reduceOrNull { best, next -> if (isNewer(next.version, best.version)) next else best }

/** The newer version the last check found. */
internal var knownUpdate by mutableStateOf<WindowsRelease?>(null)

internal suspend fun checkUpdate(): WindowsRelease? = latestWindows()?.takeIf { isNewer(it.version, appVersion ?: "0") }.also { knownUpdate = it }

private fun open(address: String) = (URL(address).openConnection() as HttpURLConnection).apply {
    connectTimeout = 10_000
    readTimeout = 20_000
    if (responseCode != 200) error("HTTP $responseCode")
}

internal suspend fun latestWindows(): WindowsRelease? = withContext(Dispatchers.IO) {
    newestWindows(open("https://api.github.com/repos/Souxch06/Melodix/releases?per_page=30").inputStream.use { it.readBytes().decodeToString() })
}

/** Downloads the installer into Melodix's folder and checks it is the file GitHub announced. */
internal suspend fun downloadInstaller(r: WindowsRelease, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
    val dir = File(DesktopPaths.home, "updates").apply { deleteRecursively(); mkdirs() }
    val file = File(dir, File(r.fileName).name)
    val sha = MessageDigest.getInstance("SHA-256")
    var done = 0L
    open(r.url).inputStream.use { from ->
        file.outputStream().use { to ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                ensureActive()
                val n = from.read(buffer)
                if (n < 0) break
                to.write(buffer, 0, n); sha.update(buffer, 0, n)
                done += n
                if (r.size > 0) onProgress(done.toFloat() / r.size)
            }
        }
    }
    val hash = sha.digest().joinToString("") { "%02x".format(it) }
    if ((r.size > 0 && done != r.size) || (r.sha256.isNotEmpty() && !hash.equals(r.sha256, true))) { file.delete(); error("fichier incomplet") }
    file
}
