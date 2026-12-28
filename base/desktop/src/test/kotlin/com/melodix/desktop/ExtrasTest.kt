package com.melodix.desktop

import app.myspoti.api.MediaCard
import app.myspoti.api.MediaKind
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExtrasTest {
    @Test fun `a hidden song is remembered and can be shown again`() {
        val song = Hidden("spotify:track:x", "Un\ttitre\nétrange", "Artiste")
        setHidden(song, true)
        assertTrue(isHidden("spotify:track:x"))
        assertEquals("Un titre étrange", hiddenSongs().first { it.uri == song.uri }.name)
        setHidden(song, false)
        assertFalse(isHidden("spotify:track:x"))
    }

    @Test fun `the A-B loop jumps back only past B, on its own song`() {
        AbLoop.start("a", 10_000)
        assertFalse(AbLoop.end(10_500), "too short")
        assertTrue(AbLoop.end(20_000))
        assertNull(AbLoop.jump("a", 19_000))
        assertEquals(10_000L, AbLoop.jump("a", 20_100))
        assertNull(AbLoop.jump("b", 25_000))
        AbLoop.stop()
    }

    @Test fun `only the very song is taken from a Genius search`() {
        val search = Json.parseToJsonElement("""{"response":{"sections":[{"hits":[
            {"result":{"id":1,"title":"Autre chose","artist_names":"Damso"}},
            {"result":{"id":2,"title":"Macarena","artist_names":"Los del Rio"}},
            {"result":{"id":3,"title":"Macarena","artist_names":"Damso"}}]}]}}""")
        assertEquals("3", geniusHit(search, "Macarena - Remastered", "Damso, Autre"))
        assertNull(geniusHit(search, "Inconnu", "Damso"))
    }

    @Test fun `what Home hides stays hidden, the rest stays`() {
        fun card(kind: MediaKind, title: String) = MediaCard("spotify:x:1", kind, title, null, emptyList())
        hidePodcasts = true; hideDj = true
        assertTrue(leftOut(card(MediaKind.SHOW, "Un podcast")))
        assertTrue(leftOut(card(MediaKind.PLAYLIST, "DJ")))
        assertFalse(leftOut(card(MediaKind.PLAYLIST, "DJ set 2024")))
        assertFalse(leftOut(card(MediaKind.ALBUM, "Album")))
        hidePodcasts = false; hideDj = false
    }
}
