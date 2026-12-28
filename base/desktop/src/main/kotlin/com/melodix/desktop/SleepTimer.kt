package com.melodix.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.myspoti.api.Player
import app.myspoti.api.PlayerState
import app.myspoti.api.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Stops the music later. It lives with the app, not with the player's window. */
internal object SleepTimer {
    const val SONG_END = -1L
    private const val FADE_MS = 15_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    /** When the music stops (epoch ms), [SONG_END], or null when off. */
    var endsAt by mutableStateOf<Long?>(null)
        private set

    /** The last seconds fade out, and the song is paused at the end of them. */
    fun start(player: Player, minutes: Int) = run(System.currentTimeMillis() + minutes * 60_000L) {
        delay(minutes * 60_000L - FADE_MS)
        if (player.state.value?.isPaused == false) player.pauseSlowly(FADE_MS)
    }

    fun atSongEnd(player: Player) = run(SONG_END) {
        val uri = player.state.value?.item?.uri ?: return@run
        while (!songOver(player.state.value, uri, System.currentTimeMillis())) delay(200)
        player.pause()
    }

    fun stop() {
        job?.cancel()
        endsAt = null
    }

    private fun run(until: Long, action: suspend () -> Unit) {
        stop()
        endsAt = until
        job = scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = "Le minuteur de veille n’a pas pu arrêter la musique."
            }
            endsAt = null
        }
    }
}

/** [uri] is about to end, or something else plays already (the margin is the time a pause takes). */
internal fun songOver(state: PlayerState?, uri: Uri, nowMs: Long): Boolean {
    val item = state?.item ?: return false
    if (item.uri != uri) return true
    return !state.isPaused && item.durationMs > 0 && state.positionAt(nowMs) >= item.durationMs - 600
}

/** The moon button of the player, with what is left of the timer. */
@Composable
internal fun SleepButton(player: Player, button: @Composable (label: String, active: Boolean, onClick: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val ends = SleepTimer.endsAt
    val left by produceState("", ends) {
        while (ends != null && ends != SleepTimer.SONG_END) { value = "encore ${(ends - System.currentTimeMillis()).coerceAtLeast(0) / 60_000 + 1} min"; delay(5_000) }
        value = if (ends == null) "" else "à la fin du titre"
    }
    Box {
        button(if (ends == null) "Minuteur de veille" else "Minuteur de veille : $left", ends != null) { open = true }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
            if (ends != null) MenuItem("Désactiver le minuteur ($left)") { SleepTimer.stop(); open = false }
            for (m in listOf(15, 30, 45)) MenuItem("$m minutes") { SleepTimer.start(player, m); open = false }
            MenuItem("1 heure") { SleepTimer.start(player, 60); open = false }
            if (player.state.value?.item != null) MenuItem("Fin du titre") { SleepTimer.atSongEnd(player); open = false }
        }
    }
}
