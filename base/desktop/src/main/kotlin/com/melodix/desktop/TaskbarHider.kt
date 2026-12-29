package com.melodix.desktop

import app.myspoti.host.cdp.CdpBrowser
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The player's window taken off the screen and off the taskbar (a minimised one keeps its button
 * there). It goes on playing. Only the windows of Melodix's own browser, found by its process id:
 * the user's Chrome is another process. Returns how many were hidden; 0 outside Windows.
 */
internal suspend fun hidePlayerWindow(endpoint: String): Int = runCatching {
    if (!onWindows) return 0
    val pid = CdpBrowser.call(endpoint, "SystemInfo.getProcessInfo")["processInfo"]!!.jsonArray
        .map { it.jsonObject }.first { it["type"]!!.jsonPrimitive.content == "browser" }["id"]!!.jsonPrimitive.content.toInt()
    var hidden = 0
    User32.INSTANCE.EnumWindows({ window, _ ->
        val owner = IntByReference()
        User32.INSTANCE.GetWindowThreadProcessId(window, owner)
        if (owner.value == pid && User32.INSTANCE.IsWindowVisible(window)) {
            User32.INSTANCE.ShowWindow(window, WinUser.SW_HIDE)
            hidden++
        }
        true
    }, null)
    hidden
}.getOrElse { appLog("the player's window was not hidden: ${it.message}"); 0 }
