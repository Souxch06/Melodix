package com.melodix.desktop

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.FilterQuality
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
internal val covers: MutableMap<String, ImageBitmap> = java.util.Collections.synchronizedMap(CoverMemory(96L shl 20))

/** The covers least recently shown leave once the decoded pictures weigh more than [maxBytes]. */
internal class CoverMemory(private val maxBytes: Long) : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
    private var bytes = 0L
    private fun weight(b: ImageBitmap) = 4L * b.width * b.height

    override fun put(key: String, value: ImageBitmap): ImageBitmap? {
        val old = super.put(key, value)
        bytes += weight(value) - (old?.let(::weight) ?: 0)
        val eldest = entries.iterator()
        while (bytes > maxBytes && size > 1) { bytes -= weight(eldest.next().value); eldest.remove() }
        return old
    }

    override fun remove(key: String): ImageBitmap? = super.remove(key)?.also { bytes -= weight(it) }
    override fun clear() { super.clear(); bytes = 0 }
}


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

/** Off the drawing thread, on one pixel in [step] each way: the colour is the same and nothing freezes. */
internal suspend fun accentFrom(picture: ImageBitmap) = withContext(Dispatchers.Default) {
    val all = IntArray(picture.width * picture.height).also { picture.readPixels(it) }
    val step = maxOf(1, minOf(picture.width, picture.height) / 48)
    accentFrom(IntArray((picture.height / step) * (picture.width / step)) { i ->
        all[(i / (picture.width / step)) * step * picture.width + (i % (picture.width / step)) * step]
    })
}

/**
 * The cover's colours as a soft background: a 12-pixel copy of it stretched. A real blur of a whole
 * window is worked out again at every frame, and made the full player stutter (measured: 3 times slower).
 */
@Composable
internal fun CoverWash(url: String?, modifier: Modifier = Modifier) {
    var wash by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) { wash = url?.takeIf { it.isNotBlank() }?.let { loadCover(it) }?.let { withContext(Dispatchers.Default) { shrink(it, 12) } } }
    wash?.let { Image(it, null, modifier, contentScale = ContentScale.Crop, filterQuality = FilterQuality.High) }
}

/** [picture] averaged down to [side] by [side] pixels. */
internal fun shrink(picture: ImageBitmap, side: Int): ImageBitmap {
    val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(side, side)
    val image = org.jetbrains.skia.Image.makeFromBitmap(picture.asSkiaBitmap())
    surface.canvas.drawImageRect(image, org.jetbrains.skia.Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
        org.jetbrains.skia.Rect.makeWH(side.toFloat(), side.toFloat()),
        org.jetbrains.skia.FilterMipmap(org.jetbrains.skia.FilterMode.LINEAR, org.jetbrains.skia.MipmapMode.LINEAR), null, true)
    return surface.makeImageSnapshot().toComposeImageBitmap()
}
