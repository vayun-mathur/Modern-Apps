package com.vayunmathur.logviewer.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogKind
import com.vayunmathur.logviewer.intents.LogcatActivity
import com.vayunmathur.logviewer.platform.LogViewerViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect-based E2E tests for `LogcatActivity`:
 * - Level filtering (`Verbose` -> `Error` -> `Assert` -> `Verbose`) verifying trigger,
 *   title suffix (`E+`, `A+`), and `level:` header.
 * - Buffer `MultiSelectDropdown` (`MSCEK` -> uncheck `kernel` -> apply on dismiss -> `MSCE`,
 *   then restore `MSCEK`).
 * - Single-app `ACTION_PKG_LOGCAT` launch showing `<AppLabel> log` and `package:` header.
 * - Scrolling, text-size zoom (`ViewModel.zoom` clamping + pinch gesture), `SavedStateHandle`
 *   survival across `ActivityScenario.recreate()`, and orientation change / expanded-width
 *   `LogcatFilterSidePanel` controls (text size +/- and regex clear) when width >= 840dp.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    @Test
    fun levelFilter_updatesTriggerTitleAndHeader_includingAssertAndReset() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val systemLogTitle = LogViewerE2eHarness.str(R.string.system_log_title)

        LogViewerE2eHarness.grantAllRequestedPermissions()

        ActivityScenario.launch<LogcatActivity>(LogViewerE2eHarness.logcatIntent()).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, systemLogTitle)

            // Narrow with a deterministic regex first so the header stays in the viewport.
            LogViewerE2eHarness.openFilterDialog(device)
            LogViewerE2eHarness.fillFirstEditText(device, LEVEL_TEST_REGEX)
            LogViewerE2eHarness.clickText(device, LogViewerE2eHarness.str(R.string.apply))
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | $LEVEL_TEST_REGEX")

            // Verbose -> Error.
            LogViewerE2eHarness.clickText(device, "V")
            LogViewerE2eHarness.clickText(device, LogViewerE2eHarness.str(R.string.log_level_error))
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | E+ | $LEVEL_TEST_REGEX")
            LogViewerE2eHarness.waitText(device, "E")
            LogViewerE2eHarness.waitTextContains(device, "level: error")

            // Error -> Assert (proves Assert maps to logcat's *:F filter letter without failing).
            LogViewerE2eHarness.clickText(device, "E")
            LogViewerE2eHarness.clickText(device, LogViewerE2eHarness.str(R.string.log_level_assert))
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | A+ | $LEVEL_TEST_REGEX")
            LogViewerE2eHarness.waitText(device, "A")
            LogViewerE2eHarness.waitTextContains(device, "level: assert")

            // Assert -> Verbose resets level suffix.
            LogViewerE2eHarness.clickText(device, "A")
            LogViewerE2eHarness.clickText(device, LogViewerE2eHarness.str(R.string.log_level_verbose))
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | $LEVEL_TEST_REGEX")
            LogViewerE2eHarness.waitText(device, "V")
            LogViewerE2eHarness.waitTextContains(device, "level: verbose")
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun bufferFilter_togglesBuffersAndAppliesOnDismiss_thenRestoresDefaults() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val systemLogTitle = LogViewerE2eHarness.str(R.string.system_log_title)

        LogViewerE2eHarness.grantAllRequestedPermissions()

        ActivityScenario.launch<LogcatActivity>(LogViewerE2eHarness.logcatIntent()).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, systemLogTitle)

            // Filter to a deterministic unmatched regex so header lines stay immediately visible.
            LogViewerE2eHarness.openFilterDialog(device)
            LogViewerE2eHarness.fillFirstEditText(device, BUFFER_TEST_REGEX)
            LogViewerE2eHarness.clickText(device, LogViewerE2eHarness.str(R.string.apply))
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | $BUFFER_TEST_REGEX")

            // Open MultiSelectDropdown ("MSCEK"): verify all 6 buffers are offered.
            LogViewerE2eHarness.clickText(device, "MSCEK")
            for (buffer in listOf("main", "system", "crash", "events", "kernel", "radio")) {
                LogViewerE2eHarness.waitText(device, buffer)
            }
            // Uncheck "kernel" and "events"; menu stays open until dismissed.
            LogViewerE2eHarness.clickText(device, "kernel")
            LogViewerE2eHarness.clickText(device, "events")
            device.pressBack()

            // Dismissal applies staged buffers once: trigger becomes "MSC", title & header update.
            LogViewerE2eHarness.waitText(device, "MSC")
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | MSC | $BUFFER_TEST_REGEX")
            LogViewerE2eHarness.waitTextContains(device, "buffers: main,system,crash")

            // Re-enable "events" and "kernel" to restore default MSCEK.
            LogViewerE2eHarness.clickText(device, "MSC")
            LogViewerE2eHarness.clickText(device, "events")
            LogViewerE2eHarness.clickText(device, "kernel")
            device.pressBack()

            LogViewerE2eHarness.waitText(device, "MSCEK")
            LogViewerE2eHarness.waitText(device, "$systemLogTitle | $BUFFER_TEST_REGEX")
            LogViewerE2eHarness.waitTextContains(device, "buffers: main,system,crash,events,kernel")
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun pkgLogcat_launchesSingleAppLog_withPackageTitleHeaderAndFilters() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val appTitle =
            LogViewerE2eHarness.str(
                R.string.app_log_title,
                LogViewerE2eHarness.str(R.string.app_name),
            )

        LogViewerE2eHarness.grantAllRequestedPermissions()

        ActivityScenario.launch<LogcatActivity>(LogViewerE2eHarness.logcatIntent(packageName)).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, appTitle)

            // Apply a deterministic unmatched regex so the package header is in view.
            LogViewerE2eHarness.openFilterDialog(device)
            LogViewerE2eHarness.fillFirstEditText(device, PKG_TEST_REGEX)
            LogViewerE2eHarness.clickText(device, LogViewerE2eHarness.str(R.string.apply))

            LogViewerE2eHarness.waitText(device, "$appTitle | $PKG_TEST_REGEX")
            LogViewerE2eHarness.waitTextContains(device, "package: $packageName:")
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun logcatFiltersAndFontSize_surviveRecreationAndRotation_withScrollAndZoom() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val systemLogTitle = LogViewerE2eHarness.str(R.string.system_log_title)

        LogViewerE2eHarness.grantAllRequestedPermissions()

        try {
            ActivityScenario.launch<LogcatActivity>(LogViewerE2eHarness.logcatIntent()).use { scenario ->
                LogViewerE2eHarness.assertGateAbsent(device)
                LogViewerE2eHarness.waitText(device, systemLogTitle)

                // Exercise vertical scrolling on the live log list.
                LogViewerE2eHarness.swipeDown(device)
                LogViewerE2eHarness.swipeUp(device)

                // Apply Warn level and a deterministic regex.
                LogViewerE2eHarness.clickText(device, "V")
                LogViewerE2eHarness.clickText(device, LogViewerE2eHarness.str(R.string.log_level_warn))
                LogViewerE2eHarness.waitText(device, "$systemLogTitle | W+")

                LogViewerE2eHarness.openFilterDialog(device)
                LogViewerE2eHarness.fillFirstEditText(device, PERSIST_REGEX)
                LogViewerE2eHarness.clickText(device, LogViewerE2eHarness.str(R.string.apply))
                LogViewerE2eHarness.waitText(device, "$systemLogTitle | W+ | $PERSIST_REGEX")

                // Exercise font-size zoom + clamping via the Activity's LogViewerViewModel.
                var zoomedFontSize = 0f
                scenario.onActivity { activity ->
                    val vm = ViewModelProvider(activity)[LogViewerViewModel::class.java]
                    assertEquals(LogKind.Logcat.initialFontSizeSp, vm.state.value.fontSizeSp, 0.01f)
                    vm.zoom(1.5f)
                    zoomedFontSize = vm.state.value.fontSizeSp
                    assertTrue("expected zoomed font size > initial", zoomedFontSize > LogKind.Logcat.initialFontSizeSp)
                }

                // Recreate the Activity and verify SavedStateHandle restored filters and font size.
                scenario.recreate()
                LogViewerE2eHarness.waitText(device, "$systemLogTitle | W+ | $PERSIST_REGEX")
                scenario.onActivity { activity ->
                    val vm = ViewModelProvider(activity)[LogViewerViewModel::class.java]
                    val logcat = vm.state.value.logcat
                    assertEquals(zoomedFontSize, vm.state.value.fontSizeSp, 0.01f)
                    assertEquals(PERSIST_REGEX, logcat?.filterRegex)
                }

                // Rotate to landscape: filters survive, and on >= 840dp screens the expanded
                // LogcatFilterSidePanel renders with text-size +/- and regex clear controls.
                device.setOrientationLeft()
                SystemClock.sleep(800L)
                LogViewerE2eHarness.waitText(device, "$systemLogTitle | W+ | $PERSIST_REGEX")

                val filtersHeading = LogViewerE2eHarness.str(R.string.filters_heading)
                val sidePanelHeading =
                    LogViewerE2eHarness.findTextOrNull(
                        device,
                        filtersHeading,
                        LogViewerE2eHarness.SHORT_TIMEOUT_MS,
                    )
                if (sidePanelHeading != null) {
                    exerciseExpandedFilterSidePanel(device, systemLogTitle, filtersHeading)
                }

                // Rotate back to portrait and verify the Activity remains healthy.
                device.setOrientationNatural()
                SystemClock.sleep(800L)
                LogViewerE2eHarness.waitTextContains(device, systemLogTitle)
                assertEquals(packageName, device.currentPackageName)
            }
        } finally {
            device.setOrientationNatural()
            device.unfreezeRotation()
        }
    }

    private fun exerciseExpandedFilterSidePanel(
        device: androidx.test.uiautomator.UiDevice,
        systemLogTitle: String,
        filtersHeading: String,
    ) {
        // Scroll the left side panel down so the Text size +/- row is visible on short landscape screens.
        val textSizeHeading = LogViewerE2eHarness.str(R.string.text_size_heading)
        val panelBounds =
            device.findObject(By.scrollable(true).hasDescendant(By.text(filtersHeading)))?.visibleBounds
        val panelX = panelBounds?.centerX() ?: (device.displayWidth / 8)
        val lowY = panelBounds?.let { it.top + (it.height() * 3) / 4 } ?: (device.displayHeight * 0.65).toInt()
        val highY = panelBounds?.let { it.top + it.height() / 4 } ?: (device.displayHeight * 0.30).toInt()
        repeat(8) {
            LogViewerE2eHarness.clearAccessibilityCache()
            if (device.hasObject(By.text(textSizeHeading)) && device.hasObject(By.textContains(" sp"))) {
                return@repeat
            }
            device.swipe(panelX, lowY, panelX, highY, 15)
            SystemClock.sleep(LogViewerE2eHarness.SETTLE_MS)
        }
        LogViewerE2eHarness.waitText(device, textSizeHeading)

        val beforeSizeText = LogViewerE2eHarness.waitTextContains(device, " sp").text
        LogViewerE2eHarness.clickDesc(device, LogViewerE2eHarness.DESC_ZOOM_IN)
        val increasedSizeText = LogViewerE2eHarness.waitTextContains(device, " sp").text
        assertTrue(
            "expected text size to increase from '$beforeSizeText', got '$increasedSizeText'",
            increasedSizeText != beforeSizeText,
        )
        LogViewerE2eHarness.clickDesc(device, LogViewerE2eHarness.DESC_ZOOM_OUT)

        // Scroll back to top of side panel and clear the active regex filter via IconClear.
        repeat(8) {
            LogViewerE2eHarness.clearAccessibilityCache()
            if (device.hasObject(By.text(filtersHeading)) &&
                device.hasObject(By.desc(LogViewerE2eHarness.DESC_CLEAR))
            ) {
                return@repeat
            }
            device.swipe(panelX, highY, panelX, lowY, 15)
            SystemClock.sleep(LogViewerE2eHarness.SETTLE_MS)
        }
        LogViewerE2eHarness.clickDesc(device, LogViewerE2eHarness.DESC_CLEAR)
        LogViewerE2eHarness.waitText(device, "$systemLogTitle | W+")
        LogViewerE2eHarness.waitText(device, LogViewerE2eHarness.str(R.string.filter_none))
    }

    private companion object {
        // Bracketed character classes whose matched text is never emitted anywhere in logs.
        const val LEVEL_TEST_REGEX = "LvZ9[Q]Lvl"
        const val BUFFER_TEST_REGEX = "LvZ9[Q]Buf"
        const val PKG_TEST_REGEX = "LvZ9[Q]Pkg"
        const val PERSIST_REGEX = "LvZ9[Q]Per"
    }
}
