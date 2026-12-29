package com.melodix.desktop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.Rectangle
import java.io.File

class DesktopFeaturesTest {
    @Test fun dropKeepsFoldersAndAudioOnly() {
        val dir = File(System.getProperty("java.io.tmpdir"))
        val song = File(dir, "un titre.MP3")
        val text = File(dir, "notes.txt")
        assertEquals(listOf(dir, song), droppedAudio(listOf(dir.toURI().toString().removeSuffix("/"), song.toURI().toString(), text.toURI().toString(), "http://x/a.mp3")))
    }

    @Test fun windowPlaceOnAScreenThatIsGoneIsForgotten() {
        val screens = listOf(Rectangle(0, 0, 1920, 1080))
        assertTrue(keptPlace(200, 100, screens))
        assertFalse(keptPlace(2500, 100, screens))
        assertFalse(keptPlace(Int.MIN_VALUE, Int.MIN_VALUE, screens))
    }
}
