package com.melodix.desktop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class LyricsImageTest {
    @Test fun `four lines from the one sung, drawn as a picture`() {
        val lines = listOf("un", "", "deux", "trois", "quatre", "cinq", "six")
        assertEquals(listOf("deux", "trois", "quatre", "cinq"), quoted(lines, 1))
        assertEquals("un", quoted(lines, -1).first())
        val png = lyricsImage(quoted(lines, 0), "Titre", "Artiste")
        File("build/screens").apply { mkdirs() }.resolve("lyrics-share.png").writeBytes(png)
        assertTrue(png.size > 5_000)
    }
}
