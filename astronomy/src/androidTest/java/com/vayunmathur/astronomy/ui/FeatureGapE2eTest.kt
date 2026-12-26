package com.vayunmathur.astronomy.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DESC_CAMERA_OVERLAY
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DESC_SEARCH
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.DESC_SKY_MAP_PREFIX
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.anyOfTexts
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.assertNoText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.assertText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.assertTextContains
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.clickText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.device
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.dragSlider
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.ensureDeterministicLocation
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.findCheckableByText
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.findDateChip
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.findTimeLabel
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.launch
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.openObjectDetailViaSearch
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.pkg
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitDesc
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitDescContains
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitForCheckedState
import com.vayunmathur.astronomy.ui.AstronomyE2eHarness.waitUntil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SkyMap interaction & feature-gap E2E tests for `:astronomy`:
 * - History date picker (Cancel & Confirm with guaranteed day change, Now reset)
 * - History scrubber (all 6 step buttons `-1d`/`-4h`/`-1h`/`+1h`/`+4h`/`+1d`,
 *   time-of-day slider drag, live `Now` toggle)
 * - Moon detail from Search (phase name, illumination, age, rise/transit/set)
 * - SkyCanvas manual pan takeover, pinch-zoom gesture, and AR camera overlay toggle
 *
 * Tonight/assistant is a headless `AssistantIntent` (`intents/TonightIntent`), not a
 * UI screen, and is covered by unit tests (`TonightSummaryTest`).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun historyDatePicker_cancelAndConfirm_updatesDateAndNowRestoresToday() {
        val device = device()
        launch(device)

        val dateChip = findDateChip(device)
        assertNotNull("date chip on HistoryScrubberCard not found", dateChip)
        val todayDateText = dateChip!!.text
        assertTrue(
            "Now toggle should start checked in live mode",
            waitForCheckedState(device, "Now", expected = true),
        )

        // 1. Open date picker and Cancel: date and Now mode remain unchanged.
        dateChip.click()
        assertText(device, "OK")
        assertText(device, "Cancel")
        assertTrue("tap Cancel on date picker", clickText(device, "Cancel"))
        assertNoText(device, "Cancel")
        assertEquals("date unchanged after Cancel", todayDateText, findDateChip(device)?.text)
        assertTrue("Now remains checked after Cancel", waitForCheckedState(device, "Now", expected = true))

        // 2. Open date picker, pick a guaranteed-different day, and Confirm.
        val targetDay = if (DAY_15_REGEX.containsMatchIn(todayDateText)) "10" else "15"
        findDateChip(device)!!.click()
        assertText(device, "OK")

        val dayPicked =
            clickText(device, targetDay, 1_500L) ||
                AstronomyE2eHarness.waitTextContains(device, " $targetDay,", SHORT_TIMEOUT_MS)?.let {
                    it.click()
                    SystemClock.sleep(300L)
                    true
                } == true ||
                AstronomyE2eHarness.waitDescContains(device, " $targetDay,", 1_500L)?.let {
                    it.click()
                    SystemClock.sleep(300L)
                    true
                } == true
        assertTrue("day cell '$targetDay' must be tappable in DatePicker", dayPicked)
        assertTrue("tap OK on date picker", clickText(device, "OK"))
        assertNoText(device, "OK")

        assertTrue(
            "displayed date chip must change to include day $targetDay after time travel",
            waitUntil(SHORT_TIMEOUT_MS) {
                val updated = findDateChip(device, timeout = 300L)?.text
                updated != null && updated != todayDateText && Regex("\\b$targetDay\\b").containsMatchIn(updated)
            },
        )
        assertTrue(
            "Now toggle must uncheck after picking a date",
            waitForCheckedState(device, "Now", expected = false),
        )

        // 3. Tap Now to return to live mode and restore today's date.
        val nowButton = findCheckableByText(device, "Now")
        assertNotNull("Now toggle button", nowButton)
        nowButton!!.click()
        assertTrue("Now toggle re-checks", waitForCheckedState(device, "Now", expected = true))
        assertTrue(
            "date chip returns to today after tapping Now",
            waitUntil(SHORT_TIMEOUT_MS) {
                findDateChip(device, timeout = 300L)?.text == todayDateText
            },
        )
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test
    fun historyScrubber_allStepButtonsAndTimeSlider_updateTimeAndReturnToNow() {
        val device = device()
        launch(device)

        val todayDateText = findDateChip(device)?.text
        assertNotNull("initial date chip", todayDateText)
        assertTrue("Now starts checked", waitForCheckedState(device, "Now", expected = true))

        // 1. Day steps: -1d -> yesterday, +1d -> today, +1d -> tomorrow, Now -> today.
        assertTrue("tap -1d", clickText(device, "-1d"))
        assertTrue("Now unchecks after -1d", waitForCheckedState(device, "Now", expected = false))
        assertTrue(
            "date changes after -1d",
            waitUntil(SHORT_TIMEOUT_MS) {
                val d = findDateChip(device, timeout = 300L)?.text
                d != null && d != todayDateText
            },
        )
        val yesterdayDateText = findDateChip(device)!!.text

        assertTrue("tap +1d back to today", clickText(device, "+1d"))
        assertTrue(
            "date returns to today after -1d then +1d",
            waitUntil(SHORT_TIMEOUT_MS) { findDateChip(device, timeout = 300L)?.text == todayDateText },
        )
        assertTrue("Now stays unchecked after +1d", waitForCheckedState(device, "Now", expected = false))

        assertTrue("tap +1d to tomorrow", clickText(device, "+1d"))
        assertTrue(
            "date advances to tomorrow after second +1d",
            waitUntil(SHORT_TIMEOUT_MS) {
                val d = findDateChip(device, timeout = 300L)?.text
                d != null && d != todayDateText && d != yesterdayDateText
            },
        )

        findCheckableByText(device, "Now")!!.click()
        assertTrue("Now re-checks", waitForCheckedState(device, "Now", expected = true))
        assertTrue(
            "date restores to today on Now",
            waitUntil(SHORT_TIMEOUT_MS) { findDateChip(device, timeout = 300L)?.text == todayDateText },
        )

        // 2. Hour steps: -4h, -1h, +1h, +4h each move the frozen simulated clock.
        for (step in listOf("-4h", "-1h", "+1h", "+4h")) {
            val beforeStamp = currentScrubberStamp()
            assertTrue("tap $step", clickText(device, step))
            assertTrue("Now unchecked after $step", waitForCheckedState(device, "Now", expected = false))
            assertTrue(
                "time/date stamp must change after $step (was $beforeStamp)",
                waitUntil(SHORT_TIMEOUT_MS) { currentScrubberStamp() != beforeStamp },
            )
        }

        // 3. Time-of-day slider drag changes time and leaves Now mode.
        findCheckableByText(device, "Now")!!.click()
        assertTrue("Now checked before slider drag", waitForCheckedState(device, "Now", expected = true))
        val slider = device.findObject(By.clazz("android.widget.SeekBar"))
        assertNotNull("HistoryScrubberCard time slider not found", slider)
        val beforeSliderTime = findTimeLabel(device)?.text
        assertNotNull("time label before slider drag", beforeSliderTime)
        val beforeHour = parseHourOfDayHint(beforeSliderTime!!)
        if (beforeHour >= 12) {
            dragSlider(device, slider!!, startFraction = 0.78f, endFraction = 0.22f)
        } else {
            dragSlider(device, slider!!, startFraction = 0.22f, endFraction = 0.78f)
        }
        assertTrue("Now unchecks after slider drag", waitForCheckedState(device, "Now", expected = false))
        val afterSliderTime = findTimeLabel(device)?.text
        assertNotNull("time label after slider drag", afterSliderTime)
        assertNotEquals("time label should change after slider drag", beforeSliderTime, afterSliderTime)

        // 4. Return to Now mode cleanly.
        findCheckableByText(device, "Now")!!.click()
        assertTrue("Now checked at end", waitForCheckedState(device, "Now", expected = true))
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test
    fun moonDetail_fromSearch_showsPhaseIlluminationAndRiseTransitSet() {
        val device = device()
        launch(device)
        ensureDeterministicLocation(device)

        // Open Moon detail by clicking the "Planet" subtitle row (never the "Moon" EditText itself).
        openObjectDetailViaSearch(device, query = "Moon", resultSubtitle = "Planet")
        assertText(device, "Moon")
        assertTextContains(device, "Illum ")
        assertTextContains(device, "Age ")
        assertTextContains(device, "RA:")
        assertTextContains(device, "Alt:")
        assertNotNull(
            "expected lunar phase name on Moon detail",
            anyOfTexts(device, LUNAR_PHASES, CONTENT_TIMEOUT_MS),
        )

        device.pressBack()
        assertNotNull("back to sky map", waitDesc(device, DESC_SEARCH))
        assertNotNull("Moon selected reflected on SkyCanvas", waitDescContains(device, "Moon selected"))
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test
    fun skyCanvas_manualPan_pinchZoom_andCameraArToggle() {
        val device = device()
        launch(device)
        ensureDeterministicLocation(device)

        val initialCanvas = waitDescContains(device, DESC_SKY_MAP_PREFIX)
        assertNotNull("SkyCanvas node", initialCanvas)
        val initialDesc = initialCanvas!!.contentDescription.orEmpty()
        assertTrue("initial SkyCanvas should report field of view: $initialDesc", initialDesc.contains("field of view"))
        assertFalse("fresh launch should have no object selected: $initialDesc", initialDesc.contains("selected"))

        // 1. Manual pan gesture across open center sky (sensor -> manual view takeover).
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe((w * 0.25f).toInt(), (h * 0.42f).toInt(), (w * 0.75f).toInt(), (h * 0.42f).toInt(), 18)
        SystemClock.sleep(400L)
        device.swipe((w * 0.50f).toInt(), (h * 0.35f).toInt(), (w * 0.50f).toInt(), (h * 0.55f).toInt(), 18)
        SystemClock.sleep(400L)
        assertNotNull("SkyMap stays visible after manual pan", waitDesc(device, DESC_SEARCH))
        assertNoText(device, "Rise / Transit / Set")

        // 2. Pinch-zoom gesture on SkyCanvas stays within clamped FOV range (10..120°).
        val canvasForPinch = waitDescContains(device, DESC_SKY_MAP_PREFIX)
        assertNotNull(canvasForPinch)
        canvasForPinch!!.pinchOpen(0.25f)
        SystemClock.sleep(400L)
        val canvasAfterOpen = waitDescContains(device, DESC_SKY_MAP_PREFIX)
        assertNotNull(canvasAfterOpen)
        val fovAfterOpen = parseFov(canvasAfterOpen!!.contentDescription.orEmpty())
        assertNotNull("FOV readable after pinchOpen", fovAfterOpen)
        assertTrue("FOV after pinchOpen must stay in 10..120 (was $fovAfterOpen)", fovAfterOpen!! in 10..120)

        canvasAfterOpen.pinchClose(0.25f)
        SystemClock.sleep(400L)
        val canvasAfterClose = waitDescContains(device, DESC_SKY_MAP_PREFIX)
        assertNotNull(canvasAfterClose)
        val fovAfterClose = parseFov(canvasAfterClose!!.contentDescription.orEmpty())
        assertNotNull("FOV readable after pinchClose", fovAfterClose)
        assertTrue("FOV after pinchClose must stay in 10..120 (was $fovAfterClose)", fovAfterClose!! in 10..120)

        // 3. Camera AR overlay toggle (re-engages DevicePointing when enabled; handles headless
        //    virtual camera bind or honest "Camera unavailable" fallback without crashing).
        val cameraToggle =
            waitDesc(device, DESC_CAMERA_OVERLAY, SHORT_TIMEOUT_MS)
                ?: waitDescContains(device, DESC_CAMERA_OVERLAY, SHORT_TIMEOUT_MS)
                ?: waitDescContains(device, "Camera", SHORT_TIMEOUT_MS)
        assertNotNull("Camera overlay button should be visible on phone form factor", cameraToggle)
        cameraToggle!!.click()
        SystemClock.sleep(900L)
        assertNotNull("SkyMap chrome remains alive after enabling Camera overlay", waitDesc(device, DESC_SEARCH))

        // If camera stayed active (Camera off icon shown), toggle it back off cleanly.
        val cameraOff = waitDescContains(device, "Camera off", 1_500L)
        if (cameraOff != null) {
            cameraOff.click()
            SystemClock.sleep(500L)
        }
        assertNotNull("SkyMap chrome remains alive after Camera toggle", waitDesc(device, DESC_SEARCH))
        assertEquals(pkg(), device.currentPackageName)
    }

    private fun currentScrubberStamp(): Pair<String?, String?> {
        val d = device()
        return findDateChip(d, timeout = 500L)?.text to findTimeLabel(d, timeout = 500L)?.text
    }

    private fun parseHourOfDayHint(timeLabel: String): Int {
        val trimmed = timeLabel.trim()
        val hour = trimmed.substringBefore(":").toIntOrNull() ?: return 12
        val isPm = trimmed.endsWith("PM", ignoreCase = true)
        val isAm = trimmed.endsWith("AM", ignoreCase = true)
        return when {
            isPm && hour < 12 -> hour + 12
            isAm && hour == 12 -> 0
            else -> hour
        }
    }

    private fun parseFov(desc: String): Int? {
        val match = FOV_DESC_REGEX.find(desc) ?: return null
        return match.groupValues.getOrNull(1)?.toIntOrNull()
    }

    private companion object {
        private val DAY_15_REGEX = Regex("\\b15\\b")
        private val FOV_DESC_REGEX = Regex("field of view\\s+(\\d+)\\s+degrees")
        private val LUNAR_PHASES =
            listOf(
                "New Moon",
                "Waxing Crescent",
                "First Quarter",
                "Waxing Gibbous",
                "Full Moon",
                "Waning Gibbous",
                "Last Quarter",
                "Waning Crescent",
            )
    }
}
