package com.vayunmathur.library.util

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.R
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Verifies [R.style.Theme_General_Base] sets `adjustNothing` so Android's `ViewRootImpl`
 * never auto-resolves `adjustUnspecified` to `adjustPan` on pure-Compose windows while
 * Compose simultaneously animates `WindowInsets.ime`.
 */
@RunWith(RobolectricTestRunner::class)
class ThemeSoftInputModeTest {
    private val appContext: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun resolvedSoftInputMode(): Int {
        val themed = ContextThemeWrapper(appContext, R.style.Theme_General_Base)
        val attrs = themed.obtainStyledAttributes(intArrayOf(android.R.attr.windowSoftInputMode))
        return try {
            attrs.getInt(0, 0)
        } finally {
            attrs.recycle()
        }
    }

    @Test
    fun lightThemeSetsStateUnchangedAndAdjustNothing() {
        val mode = resolvedSoftInputMode()
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED,
            mode and WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE,
        )
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,
            mode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST,
        )
    }

    @Test
    @Config(qualifiers = "night")
    fun nightThemeSetsStateUnchangedAndAdjustNothing() {
        val mode = resolvedSoftInputMode()
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED,
            mode and WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE,
        )
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,
            mode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST,
        )
    }
}
