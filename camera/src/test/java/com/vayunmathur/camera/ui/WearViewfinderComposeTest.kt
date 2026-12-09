package com.vayunmathur.camera.ui

import android.os.Looper
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.camera.data.WearCameraStore
import com.vayunmathur.library.wearlink.camera.PreviewFrame
import com.vayunmathur.library.wearlink.camera.WearCameraState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.w3c.dom.Element
import java.io.File
import java.time.Duration
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Watch UI, keepScreenOn lifecycle, and Wear manifest compatibility regression tests.
 */
@RunWith(AndroidJUnit4::class)
class WearViewfinderComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun viewfinderSetsKeepScreenOnAndRestoresOnDispose() {
        val store = WearCameraStore { 1_000L }
        var showViewfinder by mutableStateOf(true)
        var capturedView: View? = null

        rule.setContent {
            MaterialTheme {
                capturedView = LocalView.current
                if (showViewfinder) {
                    WearViewfinderScreen(store = store)
                }
            }
        }
        rule.waitForIdle()
        val view = assertNotNull(capturedView)
        assertTrue(view.keepScreenOn, "WearViewfinderScreen must set keepScreenOn = true while active")

        showViewfinder = false
        rule.waitForIdle()
        assertFalse(view.keepScreenOn, "WearViewfinderScreen must restore keepScreenOn on dispose")
    }

    @Test
    fun openOnPhoneAndViewfinderContentRenderAcrossAllThemes() {
        var openClicks = 0
        var captureClicks = 0
        var state by mutableStateOf(WearCameraState(mode = "PHOTO", phoneOpen = true))

        rule.setContent {
            MaterialTheme {
                if (!state.phoneOpen) {
                    WearOpenOnPhoneContent(onOpenOnPhone = { openClicks++ })
                } else {
                    WearViewfinderContent(
                        state = state,
                        bitmap = null,
                        rotation = 0,
                        onCapture = { captureClicks++ },
                    )
                }
            }
        }
        // Photo, Portrait, Video, Recording all render without error.
        for (next in listOf(
            WearCameraState(mode = "PHOTO", phoneOpen = true),
            WearCameraState(mode = "PORTRAIT", phoneOpen = true),
            WearCameraState(mode = "VIDEO", phoneOpen = true),
            WearCameraState(mode = "SLOW_MO", phoneOpen = true),
            WearCameraState(mode = "VIDEO", phoneOpen = true, recording = true),
        )) {
            state = next
            rule.waitForIdle()
        }

        state = WearCameraState(phoneOpen = false)
        rule.waitForIdle()
        rule.onNodeWithText("Open in phone").assertIsDisplayed().performClick()
        assertEquals(1, openClicks)
        assertEquals(0, captureClicks)
    }

    @Test
    fun manifestDeclaresOptionalHardwareFeaturesForWearCompatibility() {
        val manifestFile =
            listOf(
                File("src/main/AndroidManifest.xml"),
                File("camera/src/main/AndroidManifest.xml"),
            ).firstOrNull { it.exists() }
        assertNotNull(manifestFile, "AndroidManifest.xml must be readable from test working dir")

        val doc =
            DocumentBuilderFactory
                .newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(manifestFile)
        val nodes = doc.getElementsByTagName("uses-feature")
        val features =
            buildMap<String, String> {
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as Element
                    val name = el.getAttributeNS("http://schemas.android.com/apk/res/android", "name")
                    val required = el.getAttributeNS("http://schemas.android.com/apk/res/android", "required")
                    if (name.isNotEmpty()) put(name, required)
                }
            }

        val requiredFalseFeatures =
            listOf(
                "android.hardware.camera",
                "android.hardware.camera.autofocus",
                "android.hardware.screen.portrait",
                "android.hardware.touchscreen",
                "android.hardware.microphone",
                "android.hardware.location",
                "android.hardware.location.gps",
                "android.hardware.wifi",
            )
        for (feature in requiredFalseFeatures) {
            assertEquals(
                "false",
                features[feature],
                "Manifest must declare <uses-feature android:name=\"$feature\" android:required=\"false\" />",
            )
        }
        assertFalse(
            "android.hardware.type.watch" in features,
            "Merged phone+watch APK must not declare android.hardware.type.watch",
        )
    }

    @Test
    fun backFromWearViewfinderFinishesActivityInsteadOfStrandingOnOpenOnPhone() {
        val store = WearCameraStore.get()
        val controller =
            Robolectric
                .buildActivity(WearMainActivity::class.java)
                .create()
                .start()
                .resume()
                .visible()
        try {
            val activity = controller.get()
            store.setLinkConnected(true)
            store.applyState(WearCameraState(phoneOpen = true, mode = "PHOTO", previewStreaming = true))
            store.applyPreviewFrame(PreviewFrame.encode(1L, 100L, 320, 240, 0, byteArrayOf(1)))
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            activity.onBackPressedDispatcher.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(activity.isFinishing, "Back from WearViewfinderScreen must finish WearMainActivity")
        } finally {
            store.setLinkConnected(false)
            store.applyState(WearCameraState(phoneOpen = false))
            controller.pause().stop().destroy()
        }
    }
}
