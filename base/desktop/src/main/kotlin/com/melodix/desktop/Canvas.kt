package com.melodix.desktop

import javafx.scene.Scene
import javafx.scene.Group
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Uri
import javafx.animation.Animation
import javafx.animation.KeyFrame
import javafx.animation.Timeline
import javafx.application.Platform
import javafx.scene.image.PixelFormat
import javafx.scene.media.Media
import javafx.scene.media.MediaPlayer
import javafx.scene.media.MediaView
import javafx.util.Duration
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal var canvasEnabled by pref("canvas.enabled", true)

/** JavaFX is only here to decode the clips; started on the first one. */
private val fx: Unit by lazy {
    Platform.startup {}
    Platform.setImplicitExit(false)
}

/**
 * The muted, looping frames of a clip. Frames are copied into Compose instead of embedding JavaFX's
 * own view, which would paint over our menus. A clip that cannot be read just emits nothing.
 */
internal fun canvasFrames(url: String, trace: (String) -> Unit = {}): Flow<ImageBitmap> = callbackFlow {
    var player: MediaPlayer? = null
    var ticker: Timeline? = null
    runCatching {
        fx
        // Windows' decoder sometimes refuses a good clip on a first try: it gets two more.
        fun start(attempt: Int) {
            runCatching {
                val clip = MediaPlayer(Media(url)).apply { isMute = true; cycleCount = MediaPlayer.INDEFINITE; play() }
                player = clip
                clip.statusProperty().addListener { _, _, now -> trace("status $now") }
                clip.onError = Runnable {
                    trace("try $attempt, error: ${clip.error}")
                    ticker?.stop()
                    clip.dispose()
                    if (attempt < 3) Platform.runLater { start(attempt + 1) } else close()
                }
                val view = MediaView(clip).apply { fitHeight = 640.0; isPreserveRatio = true }
                // Never shown, but a view outside any scene keeps its first picture for good.
                Scene(Group(view))
                ticker = Timeline(KeyFrame(Duration.millis(66.0), {
                    if (clip.media.width > 0 && clip.currentTime.greaterThan(Duration.ZERO)) {
                        val shot = view.snapshot(null, null)
                        val w = shot.width.toInt()
                        val h = shot.height.toInt()
                        val bytes = ByteArray(w * h * 4)
                        shot.pixelReader.getPixels(0, 0, w, h, PixelFormat.getByteBgraPreInstance(), bytes, 0, w * 4)
                        val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
                        trySend(org.jetbrains.skia.Image.makeRaster(info, bytes, w * 4).toComposeImageBitmap())
                    }
                })).apply { cycleCount = Animation.INDEFINITE; play() }
            }.onFailure { trace("try $attempt failed: $it"); close() }
        }
        Platform.runLater { start(1) }
    }.onFailure { trace("toolkit failed: $it"); close() }
    awaitClose { runCatching { Platform.runLater { ticker?.stop(); player?.dispose() } } }
}.conflate()

/** The current frame of the song's Canvas; null when there is none, or it is switched off. */
@Composable
internal fun canvasFrame(api: MyspotiApi, uri: Uri): ImageBitmap? {
    val on = canvasEnabled && !reduceMotion && uri.startsWith("spotify:track:")
    var frame by remember(uri, on) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri, on) {
        if (!on) return@LaunchedEffect
        val url = runCatching { api.extras.canvas(uri)?.videoUrl }.getOrNull()?.takeIf { it.startsWith("https://") } ?: return@LaunchedEffect
        canvasFrames(url).collect { frame = it }
    }
    return frame
}
