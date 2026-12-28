package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL


/** Covers already decoded: scrolling and going back show them at once. */
internal val covers = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > 200
})


/** As the Android app does: Spotify also names covers by id, which no web request understands. */
internal fun coverUrl(url: String): String = when {
    url.startsWith("spotify:image:") -> "https://i.scdn.co/image/" + url.removePrefix("spotify:image:")
    url.startsWith("spotify:mosaic:") -> "https://mosaic.scdn.co/300/" + url.removePrefix("spotify:mosaic:").split(':').joinToString("")
    else -> url
}


/** The covers kept on disk, named by the hash of their address, so the next start shows them at once. */
internal class DiskCache(private val dir: File, private val maxBytes: Long) {
    private var writes = 0

    private fun file(url: String) = File(dir, java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) })

    fun read(url: String): ByteArray? = runCatching {
        file(url).takeIf { it.isFile }?.let { f -> f.setLastModified(System.currentTimeMillis()); f.readBytes() }
    }.getOrNull()

    fun write(url: String, bytes: ByteArray) {
        runCatching {
            dir.mkdirs()
            // Aside then moved: a half-written picture is never read.
            val part = File.createTempFile("cover", ".part", dir)
            part.writeBytes(bytes)
            java.nio.file.Files.move(part.toPath(), file(url).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        if (synchronized(this) { writes++ % 50 == 0 }) prune()
    }

    /** The covers unseen for longest go first, down to three quarters of the limit. */
    @Synchronized fun prune() {
        var size = size()
        if (size <= maxBytes) return
        for (f in dir.listFiles().orEmpty().sortedBy { it.lastModified() }) {
            if (size <= maxBytes * 3 / 4) return
            val length = f.length()
            if (f.delete()) size -= length
        }
    }

    fun size(): Long = dir.listFiles().orEmpty().sumOf { it.length() }
    fun clear() { dir.listFiles().orEmpty().forEach { it.delete() } }
}

internal val diskCovers = DiskCache(File(DesktopPaths.home, "covers"), 200L shl 20)

internal suspend fun loadCover(url: String): ImageBitmap? = covers[url] ?: withContext(Dispatchers.IO) {
    runCatching {
        val address = coverUrl(url)
        val kept = if (address.startsWith("http")) diskCovers.read(address) else null
        val bytes = kept ?: URL(address).openStream().use { it.readBytes() }
        val picture = org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
        // Kept only once decoded: an error page served in its place is not a cover.
        if (kept == null && address.startsWith("http")) diskCovers.write(address, bytes)
        picture
    }.getOrNull()?.also { covers[url] = it }
}


@Composable
internal fun CardImage(url: String?, modifier: Modifier = Modifier) {
    var bitmap by remember(url) { mutableStateOf(url?.let { covers[it] }) }
    LaunchedEffect(url) {
        if (url.isNullOrBlank() || bitmap != null) return@LaunchedEffect
        bitmap = loadCover(url)
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(bmp, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(Panel2))
    }
}

internal fun accentFrom(picture: ImageBitmap) = accentFrom(IntArray(picture.width * picture.height).also { picture.readPixels(it) })
