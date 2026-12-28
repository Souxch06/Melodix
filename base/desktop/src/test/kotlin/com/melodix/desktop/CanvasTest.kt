package com.melodix.desktop

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/** Windows only, where the app ships: JavaFX needs a display and system codecs elsewhere. */
class CanvasTest {
    @Test fun `a clip gives moving frames`() = runBlocking {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val clip = javaClass.getResource("/canvas.mp4")!!.toExternalForm()
        val trace = java.util.concurrent.CopyOnWriteArrayList<String>()
        val frames = withTimeoutOrNull(60_000) { canvasFrames(clip) { trace += it }.take(30).toList() }.orEmpty()
        assertTrue(frames.size == 30, "${frames.size} frames from $clip, player said $trace")
        val first = frames.first()
        assertTrue(first.height == 640 && first.width == 360, "${first.width}x${first.height}")
        val pixels = frames.map { f -> IntArray(f.width * f.height).also { f.readPixels(it) }.contentHashCode() }
        assertTrue(pixels.distinct().size > 1, "the picture moves: ${pixels.distinct().size} different frames of ${pixels.size}, $trace")
    }
}
