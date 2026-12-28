/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.api

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppUpdaterStatusTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private fun answer(status: Int, confirm: Intent? = null) = AppUpdater.StatusReceiver().onReceive(
        app, Intent().putExtra(PackageInstaller.EXTRA_STATUS, status).also { i -> confirm?.let { i.putExtra(Intent.EXTRA_INTENT, it) } },
    )

    @Test fun theConfirmationScreenCanBeOpenedAgainUntilAndroidAnswers() {
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION, Intent("test.CONFIRM"))
        assertEquals("test.CONFIRM", shadowOf(app).nextStartedActivity.action)
        // Closed without an answer: the button opens it again.
        assertTrue(AppUpdater.confirm(app))
        assertEquals("test.CONFIRM", shadowOf(app).nextStartedActivity.action)
        answer(PackageInstaller.STATUS_FAILURE_ABORTED)
        assertFalse(AppUpdater.confirm(app))
    }
}
