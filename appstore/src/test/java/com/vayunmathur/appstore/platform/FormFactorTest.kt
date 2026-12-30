package com.vayunmathur.appstore.platform

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/** Watch and TV runtime form-factor detection for the single merged APK. */
@RunWith(RobolectricTestRunner::class)
class FormFactorTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun configureTv(
        leanback: Boolean,
        touchscreen: Boolean,
        uiModeType: Int = Configuration.UI_MODE_TYPE_NORMAL,
    ) {
        val shadow = Shadows.shadowOf(context.packageManager)
        shadow.setSystemFeature(PackageManager.FEATURE_LEANBACK, leanback)
        shadow.setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, touchscreen)
        val config = context.resources.configuration
        config.uiMode = (config.uiMode and Configuration.UI_MODE_TYPE_MASK.inv()) or uiModeType
    }

    @Test
    fun watchFeatureMeansWatch() {
        assertTrue(FormFactor.isWatch(hasWatchSystemFeature = true))
    }

    @Test
    fun noWatchFeatureMeansPhone() {
        assertFalse(FormFactor.isWatch(hasWatchSystemFeature = false))
    }

    @Test
    fun `leanback without touchscreen is a tv`() {
        configureTv(leanback = true, touchscreen = false)
        assertTrue(FormFactor.isTv(context))
    }

    @Test
    fun `leanback with touchscreen is still a tv`() {
        configureTv(leanback = true, touchscreen = true)
        assertTrue(FormFactor.isTv(context))
    }

    @Test
    fun `television ui mode without leanback feature is a tv`() {
        configureTv(
            leanback = false,
            touchscreen = true,
            uiModeType = Configuration.UI_MODE_TYPE_TELEVISION,
        )
        assertTrue(FormFactor.isTv(context))
    }

    @Test
    fun `touchscreen without leanback or television ui mode is not a tv`() {
        configureTv(leanback = false, touchscreen = true)
        assertFalse(FormFactor.isTv(context))
    }
}
