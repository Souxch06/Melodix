package com.music.spotui.data.api

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import com.music.spotui.data.api.SupportReminder.Accent
import com.music.spotui.data.api.SupportReminder.IconStyle
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppIconTest {
    private val context get() = RuntimeEnvironment.getApplication()

    /** Every model and colour has its alias in the manifest, and picking it leaves it the only launcher entry. */
    @Test fun everyIconIsTheOnlyLauncherEntry() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        for (s in IconStyle.entries) for (a in Accent.entries) {
            SupportReminder.setAppIcon(context, a, s)
            val alias = SupportReminder.aliasOf(a, s)
            context.packageManager.getActivityInfo(ComponentName(context, alias), PackageManager.MATCH_DISABLED_COMPONENTS)
            assertEquals(listOf(alias), context.packageManager.queryIntentActivities(launcher, 0).map { it.activityInfo.name })
        }
        SupportReminder.setAppIcon(context, Accent.GREEN, IconStyle.BLACK)
    }
}
