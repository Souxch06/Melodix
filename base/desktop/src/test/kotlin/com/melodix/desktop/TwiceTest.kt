package com.melodix.desktop

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TwiceTest {
    @Test fun `a read that fails once is tried again and never passes for empty`() = runBlocking {
        var calls = 0
        assertEquals("ok", twice(pauseMs = 1) { if (++calls == 1) error("not ready") else "ok" })
        calls = 0
        assertNull(twice<String>(pauseMs = 1) { calls++; error("offline") })
        assertEquals(2, calls)
        assertNull(twice<String>(timeoutMs = 20, pauseMs = 1) { awaitCancellation() })
    }
}
