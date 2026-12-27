package com.music.spotui.di

import android.app.Application
import android.app.NotificationManager
import android.support.v4.media.session.PlaybackStateCompat
import app.myspoti.host.android.NotificationButton
import app.myspoti.host.android.NotificationButton.LIKE
import app.myspoti.host.android.NotificationButton.NEXT
import app.myspoti.host.android.NotificationButton.PREVIOUS
import app.myspoti.host.android.NotificationButton.REPEAT
import app.myspoti.host.android.NowPlayingInfo
import app.myspoti.host.android.PlaybackControls
import app.myspoti.host.android.PlaybackService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The service itself: what it publishes for a chosen layout, and what each button then does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationButtonsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val pressed = mutableListOf<String>()

    @After fun clean() { PlaybackService.controls = null }

    @Test fun theChosenButtonsArePublishedAndWork() {
        PlaybackService.controls = object : PlaybackControls {
            override fun play() {}
            override fun pause() {}
            override fun next() { pressed += "next" }
            override fun previous() { pressed += "previous" }
            override fun seekTo(ms: Long) {}
            override fun setLiked(liked: Boolean) { pressed += "like" }
            override fun playFromMediaId(mediaId: String) {}
            override fun playFromSearch(query: String) {}
            override fun setRemoteVolume(volume: Int) {}
            override fun cycleRepeat() { pressed += "repeat" }
        }
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        val service = controller.get()
        PlaybackService.update(context, NowPlayingInfo("spotify:track:x", "t", "a", "al", null, 200_000L, 0L, playing = true))
        val manager = context.getSystemService(NotificationManager::class.java)
        fun notification() = shadowOf(manager).allNotifications.last()

        PlaybackService.setNotificationButtons(context, listOf(PREVIOUS, REPEAT, NEXT, LIKE))

        assertEquals(listOf("Previous", "Repeat", "Pause", "Next", "Like"), notification().actions.map { it.title.toString() })
        // Robolectric's framework session keeps no state: read the one the compat session holds.
        val session = service.javaClass.getDeclaredField("session").apply { isAccessible = true }.get(service)
        val impl = session.javaClass.getDeclaredField("mImpl").apply { isAccessible = true }.get(session)!!
        val state = impl.javaClass.getMethod("getPlaybackState").apply { isAccessible = true }.invoke(impl) as PlaybackStateCompat
        // Repeat takes the place left of play, so the standard previous is not advertised; next stays.
        assertEquals(listOf("repeat", "previous", "like"), state.customActions.map { it.action })
        assertEquals(0L, state.actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS)
        assertTrue(state.actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT != 0L)

        for (action in notification().actions.filter { it.title.toString() != "Pause" }) {
            service.onStartCommand(shadowOf(action.actionIntent).savedIntent, 0, 1)
        }
        assertEquals(listOf("previous", "repeat", "next", "like"), pressed)

        PlaybackService.setNotificationButtons(context, app.myspoti.host.android.NotificationLayout.DEFAULT)
        controller.destroy()
    }
}
