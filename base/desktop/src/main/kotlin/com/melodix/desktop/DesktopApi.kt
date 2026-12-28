package com.melodix.desktop

import app.myspoti.api.MyspotiApi
import app.myspoti.api.NowPlaying
import app.myspoti.api.Player
import app.myspoti.api.PlayerState
import app.myspoti.api.Queue
import app.myspoti.api.Repeat
import app.myspoti.api.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

/** The account's API, with a player that also carries what Melodix plays itself. */
internal class DesktopApi(spotify: MyspotiApi, scope: CoroutineScope) : MyspotiApi by spotify {
    override val player = DesktopPlayer(spotify.player, scope)
}

/**
 * The one player the whole app talks to: Spotify's, or another ([take]: local files, radio) while
 * it holds the playback. Playing anything from Spotify gives it back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DesktopPlayer(val spotify: Player, scope: CoroutineScope) : Player by spotify {
    private val other = MutableStateFlow<Player?>(null)
    val holder: StateFlow<Player?> = other
    private val now: Player get() = other.value ?: spotify

    override val state: StateFlow<PlayerState?> = other.flatMapLatest { (it ?: spotify).state }.stateIn(scope, SharingStarted.Eagerly, null)
    override val queue: StateFlow<Queue?> = other.flatMapLatest { (it ?: spotify).queue }.stateIn(scope, SharingStarted.Eagerly, null)

    /** [player] plays from now on; the one before it is paused. */
    suspend fun take(player: Player) {
        if (other.value === player) return
        if (now.state.value?.isPaused == false) runCatching { now.pause() }
        other.value = player
    }

    /** Back to Spotify's player, paused as it was left. */
    suspend fun release() {
        other.value?.let { runCatching { it.pause() } }
        other.value = null
    }

    override suspend fun play(contextUri: Uri, trackUri: Uri?, index: Int?, positionMs: Long?, order: List<Uri>?) {
        release()
        spotify.play(contextUri, trackUri, index, positionMs, order)
    }

    override suspend fun pause() = now.pause()
    override suspend fun pauseSlowly(fadeMs: Long) = now.pauseSlowly(fadeMs)
    override suspend fun resume() = now.resume()
    override suspend fun seek(positionMs: Long) = now.seek(positionMs)
    override suspend fun next() = now.next()
    override suspend fun previous() = now.previous()
    override suspend fun setShuffle(on: Boolean) = now.setShuffle(on)
    override suspend fun setRepeat(mode: Repeat) = now.setRepeat(mode)
    override suspend fun skipTo(item: NowPlaying) = now.skipTo(item)
    override suspend fun removeFromQueue(items: List<NowPlaying>) = now.removeFromQueue(items)
    override suspend fun clearQueue() = now.clearQueue()
    override suspend fun moveInQueue(item: NowPlaying, target: NowPlaying, after: Boolean) = now.moveInQueue(item, target, after)
    override suspend fun volume(): Double = now.volume()
    override suspend fun setVolume(level: Double) = now.setVolume(level)
    override suspend fun setSpeed(speed: Double) = now.setSpeed(speed)
}
