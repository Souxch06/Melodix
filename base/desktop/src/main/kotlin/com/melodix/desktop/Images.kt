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


internal suspend fun loadCover(url: String): ImageBitmap? = covers[url] ?: withContext(Dispatchers.IO) {
    runCatching {
        val bytes = URL(coverUrl(url)).openStream().use { it.readBytes() }
        org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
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
