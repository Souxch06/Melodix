package com.melodix.desktop

import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import app.myspoti.api.NowPlaying
import app.myspoti.api.Track
import app.myspoti.api.MyspotiApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What any row needs, wherever it is: the account, its likes, and how to open a page. */
internal class Nav(val api: MyspotiApi, val likes: Likes, val scope: CoroutineScope, val open: (DesktopRoute) -> Unit)

internal val LocalNav = staticCompositionLocalOf<Nav> { error("no Nav") }

/** The short message over the bars; AppRoot shows it and takes it away. */
internal var notice by mutableStateOf<String?>(null)

/** Runs a user's action; one that fails says so instead of doing nothing. */
internal fun CoroutineScope.act(done: String? = null, action: suspend () -> Unit) = launch {
    // The web player is slow to answer for a while after it starts: without a word it looks dead.
    val slow = launch { delay(2_500); notice = "Le lecteur Spotify démarre, patientez…" }
    try {
        action()
        slow.cancel()
        if (done != null) notice = done
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        appLog("action failed (${done ?: "no label"}): ${app.myspoti.spotify.bridge.LogMask.shown(e.toString()).take(300)}")
        notice = "L’action n’a pas abouti. Réessayez."
    } finally {
        slow.cancel()
    }
}

internal fun NowPlaying.asTrack() = Track(uri, name, durationMs, artists, album = album)
