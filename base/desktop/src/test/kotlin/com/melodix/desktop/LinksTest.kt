package com.melodix.desktop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LinksTest {
    @Test fun `a pasted Spotify link names its page, anything else is a search`() {
        assertEquals("spotify:track:4uLU6hMCjMI75M1A2tKUQC", pastedUri(" https://open.spotify.com/intl-fr/track/4uLU6hMCjMI75M1A2tKUQC?si=abc "))
        assertEquals("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M", pastedUri("open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals("spotify:album:1DFixLWuPkv3KT3TnV35m3", pastedUri("spotify:album:1DFixLWuPkv3KT3TnV35m3"))
        for (no in listOf("damso cosmos", "https://example.com/track/1", "https://open.spotify.com/search/damso", "https://open.spotify.com.evil.io/track/1")) assertNull(pastedUri(no), no)
    }
}
