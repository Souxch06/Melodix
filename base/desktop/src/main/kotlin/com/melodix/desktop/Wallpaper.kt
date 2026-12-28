package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.File

/** The picture's file name in Melodix's folder; empty: none. */
internal var wallpaper by pref("wallpaper", "")

/** How much of the page's colour covers it, in percent. */
internal var wallpaperDim by pref("wallpaper.dim", 55)

/** Copies [from] into Melodix's folder, brought down to a screen's size; it fails when it is not a picture. */
internal suspend fun setWallpaper(from: File) = withContext(Dispatchers.IO) {
    require(from.length() <= 50L shl 20)
    val picture = SkiaImage.makeFromEncoded(from.readBytes())
    val scale = minOf(1f, 2560f / maxOf(picture.width, picture.height))
    val w = (picture.width * scale).toInt().coerceAtLeast(1)
    val h = (picture.height * scale).toInt().coerceAtLeast(1)
    val surface = Surface.makeRasterN32Premul(w, h)
    surface.canvas.drawImageRect(picture, Rect.makeWH(picture.width.toFloat(), picture.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.LINEAR, null, true)
    val old = wallpaper
    // Another name each time: the page sees the change.
    val name = "wallpaper-${System.currentTimeMillis()}.jpg"
    File(DesktopPaths.home, name).writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG, 90)!!.bytes)
    wallpaper = name
    dropFile(old)
}

internal fun removeWallpaper() { val old = wallpaper; wallpaper = ""; dropFile(old) }

/** Only a wallpaper's own file, whatever a restored backup says. */
private val wallpaperName = Regex("""wallpaper-\d+\.jpg""")
private fun dropFile(name: String) { if (wallpaperName.matches(name)) File(DesktopPaths.home, name).delete() }

@Composable
internal fun WallpaperLayer() {
    val name = wallpaper
    if (!wallpaperName.matches(name)) return
    val picture by produceState<ImageBitmap?>(null, name) {
        value = withContext(Dispatchers.IO) { runCatching { SkiaImage.makeFromEncoded(File(DesktopPaths.home, name).readBytes()).toComposeImageBitmap() }.getOrNull() }
    }
    picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    if (picture != null) Box(Modifier.fillMaxSize().background(Bg.copy(alpha = wallpaperDim.coerceIn(0, 90) / 100f)))
}
