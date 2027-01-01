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

    @Test fun newEpisodesAreTheUnheardOnesNewestFirst() {
        fun ep(n: String, date: String?, played: Boolean = false) = app.myspoti.api.Episode("spotify:episode:$n", n, null, 1, date, emptyList(), null, 0, played, false, true, null)
        assertEquals(listOf("b", "a"), newest(listOf(ep("a", "2026-01-01"), ep("b", "2026-02-01"), ep("c", "2026-03-01", played = true), ep("d", null))).map { it.name })
    }

    @Test fun adderIsFoundByRowThenBySong() {
        fun row(uid: String, track: String, user: String) = app.myspoti.api.RowAdder(uid, track, user)
        val names = adderNames(listOf(row("r1", "spotify:track:a", "u1"), row("", "spotify:track:b", "u2"), row("r3", "spotify:track:c", "gone")), mapOf("u1" to "Ana", "u2" to "Ben"))
        assertEquals(mapOf("r1" to "Ana", "spotify:track:a" to "Ana", "spotify:track:b" to "Ben"), names)
    }
}
