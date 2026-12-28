/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MembershipTest {
    private var clock = 0L
    private val cache = SpotifySync.membership { clock }

    @Test fun editsMadeHereShowAtOnce() {
        cache.put("p", listOf("a"))
        cache.added("p", "b"); cache.removed("p", "a")
        assertEquals(setOf("b"), cache.get("p"))
        cache.drop("p")
        assertNull(cache.get("p"))
    }

    @Test fun whatWasReadAWhileAgoIsReadAgain() {
        cache.put("p", listOf("a"))
        clock = 5 * 60_000L
        assertNull("a song removed on another device must be addable again", cache.get("p"))
    }
}
