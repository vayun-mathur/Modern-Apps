package com.vayunmathur.camera.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CaptureFlashOverlayComposeTest {

    @get:Rule val rule = createComposeRule()

    @Test
    fun holdDurationIsAtLeast300MsAtOpaqueAlpha() {
        assertTrue(FLASH_HOLD_MS >= 300L, "Expected hold >= 300ms, got $FLASH_HOLD_MS")
        assertTrue(FLASH_ALPHA >= 0.9f, "Expected crisp black alpha >= 0.9, got $FLASH_ALPHA")
    }

    @Test
    fun overlayIsHiddenBeforeAnyCaptureEvent() {
        val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        rule.setContent {
            CaptureFlashOverlay(
                captureEvents = events,
                modifier = Modifier.size(100.dp).testTag(FLASH_TAG),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag(FLASH_TAG).assertDoesNotExist()
    }

    @Test
    fun overlayAppearsImmediatelyStaysVisibleAtLeast300MsAndClearsAfterFadeOut() {
        rule.mainClock.autoAdvance = false
        val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        rule.setContent {
            CaptureFlashOverlay(
                captureEvents = events,
                modifier = Modifier.size(100.dp).testTag(FLASH_TAG),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithTag(FLASH_TAG).assertDoesNotExist()

        assertTrue(events.tryEmit(Unit))
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithTag(FLASH_TAG).assertIsDisplayed()

        // Must remain visible across the full >= 300 ms shutter-blink hold.
        rule.mainClock.advanceTimeBy(300L)
        rule.onNodeWithTag(FLASH_TAG).assertIsDisplayed()

        // After the hold plus fade-out completes, the overlay must clear completely.
        rule.mainClock.advanceTimeBy(FLASH_HOLD_MS + FLASH_FADE_OUT_MS + 100L)
        rule.onNodeWithTag(FLASH_TAG).assertDoesNotExist()
    }

    @Test
    fun rapidSecondCaptureExtendsHoldWindow() {
        rule.mainClock.autoAdvance = false
        val events = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
        rule.setContent {
            CaptureFlashOverlay(
                captureEvents = events,
                modifier = Modifier.size(100.dp).testTag(FLASH_TAG),
            )
        }
        rule.mainClock.advanceTimeByFrame()

        assertTrue(events.tryEmit(Unit))
        rule.mainClock.advanceTimeBy(200L)
        rule.onNodeWithTag(FLASH_TAG).assertIsDisplayed()

        // Second shutter event resets the >= 300 ms hold window.
        assertTrue(events.tryEmit(Unit))
        rule.mainClock.advanceTimeBy(250L)
        rule.onNodeWithTag(FLASH_TAG).assertIsDisplayed()

        // Once the second hold + fade-out finishes, the overlay clears.
        rule.mainClock.advanceTimeBy(FLASH_HOLD_MS + FLASH_FADE_OUT_MS + 100L)
        rule.onNodeWithTag(FLASH_TAG).assertDoesNotExist()
    }

    private companion object {
        const val FLASH_TAG = "capture_flash_overlay"
    }
}
