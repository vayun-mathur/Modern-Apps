package com.vayunmathur.camera.data

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.camera.platform.CameraViewModel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CameraPalmGestureSettingsTest {
    private fun vm() = CameraViewModel(ApplicationProvider.getApplicationContext())

    private fun awaitStored(
        viewModel: CameraViewModel,
        key: String,
        expected: String?,
    ) {
        val deadline = System.currentTimeMillis() + 5_000
        while (viewModel.ds.getString(key) != expected) {
            assertTrue(System.currentTimeMillis() < deadline, "stored $key never became $expected")
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertEquals(expected, viewModel.ds.getString(key))
    }

    @Test
    fun palmGestureDefaultsOffAndPersistsAcrossSessions() {
        val first = vm()
        try {
            assertFalse(first.palmGestureEnabled.value, "palm gesture must default off")

            first.setPalmGestureEnabled(true)
            assertTrue(first.palmGestureEnabled.value)
            awaitStored(first, KEY_PALM_GESTURE, "true")
            assertTrue(vm().palmGestureEnabled.value)

            first.togglePalmGesture()
            assertFalse(first.palmGestureEnabled.value)
            awaitStored(first, KEY_PALM_GESTURE, "false")
            assertFalse(vm().palmGestureEnabled.value)
        } finally {
            first.setPalmGestureEnabled(false)
            awaitStored(first, KEY_PALM_GESTURE, "false")
        }
    }

    @Test
    fun parsePalmGestureSettingHandlesMissingAndMalformedValues() {
        assertFalse(parsePalmGestureSetting(null))
        assertFalse(parsePalmGestureSetting(""))
        assertFalse(parsePalmGestureSetting("bogus"))
        assertFalse(parsePalmGestureSetting("false"))
        assertTrue(parsePalmGestureSetting("true"))
    }
}
