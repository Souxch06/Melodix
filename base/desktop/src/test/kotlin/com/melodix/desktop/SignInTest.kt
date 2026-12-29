package com.melodix.desktop

import com.melodix.desktop.DesktopSession.Companion.mustReload
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SignInTest {
    @Test fun `an anonymous page of a signed-in profile is loaded again, not in a loop`() {
        assertTrue(mustReload(ready = true, signed = false, cookie = true, sinceLastMs = 20_000))
        assertFalse(mustReload(ready = true, signed = false, cookie = true, sinceLastMs = 2_000), "it gets time to load")
        assertFalse(mustReload(ready = true, signed = false, cookie = false, sinceLastMs = 20_000), "nobody signed in yet: the form stays")
        assertFalse(mustReload(ready = true, signed = true, cookie = true, sinceLastMs = 20_000))
    }

    @Test fun `the player's script stays out of the sign-in form`() {
        assertTrue(DesktopSession.onPlayer("https://open.spotify.com/intl-fr/"))
        assertTrue(DesktopSession.onPlayer(null))
        assertFalse(DesktopSession.onPlayer("https://accounts.spotify.com/fr/login?continue=x"))
        assertFalse(DesktopSession.onPlayer("https://accounts.google.com/signin"))
    }

    @Test fun `a closed window is reopened once, not for ever`() {
        assertTrue(DesktopSession.mayReopen(0, 500_000))
        assertFalse(DesktopSession.mayReopen(500_000, 530_000))
    }
}
