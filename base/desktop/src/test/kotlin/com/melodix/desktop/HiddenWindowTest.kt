package com.melodix.desktop

import app.myspoti.host.cdp.CdpBrowser
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/** Windows only: whether a window is minimised needs a real desktop. */
class HiddenWindowTest {
    @Test fun `signed in before, the player's window is born minimised`() = runBlocking {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        DesktopPaths.home.mkdirs()
        signedInMarker.createNewFile()
        val endpoint = launchBrowser()
        try {
            val pages = java.net.URL("$endpoint/json/list").readText()
            val tabs = Regex("\"id\":\\s*\"([^\"]+)\"[^}]*?\"type\":\\s*\"page\"").findAll(pages).map { it.groupValues[1] }.toList()
            assertEquals(1, tabs.size, "one tab, no window besides it: $pages")
            val window = CdpBrowser.call(endpoint, "Browser.getWindowForTarget", buildJsonObject { put("targetId", tabs.single()) })
            assertEquals("minimized", window["bounds"]!!.jsonObject["windowState"]!!.jsonPrimitive.content)
        } finally {
            signedInMarker.delete()
            runCatching { CdpBrowser.call(endpoint, "Browser.close") }
            awaitBrowserExit()
        }
    }
}
