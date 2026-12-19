package com.vayunmathur.appstore.data.accrescent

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

/**
 * The TV verdict: leanback present or television UI mode is a TV, including
 * TV devices and emulators that also report a touchscreen.
 */
@RunWith(RobolectricTestRunner::class)
class DeviceAttributesTvTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun provider(
        leanback: Boolean,
        touchscreen: Boolean,
        uiModeType: Int = Configuration.UI_MODE_TYPE_NORMAL,
    ): DeviceAttributesProvider {
        val shadow = Shadows.shadowOf(context.packageManager)
        shadow.setSystemFeature(PackageManager.FEATURE_LEANBACK, leanback)
        shadow.setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, touchscreen)
        val config = context.resources.configuration
        config.uiMode = (config.uiMode and Configuration.UI_MODE_TYPE_MASK.inv()) or uiModeType
        return DeviceAttributesProvider(context)
    }

    @Test
    fun `leanback without touchscreen is a tv`() {
        assertTrue(provider(leanback = true, touchscreen = false).isTv())
    }

    @Test
    fun `leanback with touchscreen is still a tv`() {
        assertTrue(provider(leanback = true, touchscreen = true).isTv())
    }

    @Test
    fun `television ui mode without leanback feature is a tv`() {
        assertTrue(
            provider(
                leanback = false,
                touchscreen = true,
                uiModeType = Configuration.UI_MODE_TYPE_TELEVISION,
            ).isTv(),
        )
    }

    @Test
    fun `touchscreen without leanback or television ui mode is not a tv`() {
        assertFalse(provider(leanback = false, touchscreen = true).isTv())
    }
}
