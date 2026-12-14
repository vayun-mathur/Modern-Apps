package com.vayunmathur.screentime.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.vayunmathur.screentime.data.WindDownSchedule
import com.vayunmathur.screentime.platform.LimitApp
import com.vayunmathur.screentime.platform.LimitsUiState
import com.vayunmathur.screentime.platform.ScreenTimeUiState
import com.vayunmathur.screentime.platform.UsagePeriod
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

/** MAOS-only Limits tab gating, the limits picker, and custom wind-down controls. */
@RunWith(RobolectricTestRunner::class)
class LimitsAndWindDownCustomTest {
    @get:Rule val rule = createComposeRule()

    @Test fun dashboard_limitsTabOnlyWhenAvailable() {
        val state =
            ScreenTimeUiState(loading = false, hasUsageAccess = true, installedLoaded = true)
        rule.setContent {
            DashboardScreen(
                state,
                DashboardActions(
                    onSetPeriod = {},
                    onSetAnchor = {},
                    onOpenApp = {},
                    limitsAvailable = true,
                    onOpenLimits = {},
                ),
            )
        }
        rule.onNodeWithText("Limits").assertIsDisplayed()
    }

    @Test fun dashboard_noLimitsTabWhenUnavailable() {
        val state =
            ScreenTimeUiState(loading = false, hasUsageAccess = true, installedLoaded = true)
        rule.setContent {
            DashboardScreen(
                state,
                DashboardActions(onSetPeriod = {}, onSetAnchor = {}, onOpenApp = {}),
            )
        }
        rule.onNodeWithText("Limits").assertDoesNotExist()
    }

    @Test fun limitsScreen_pickSetsTimer() {
        var picked: Pair<String, Int?>? = null
        val state =
            LimitsUiState(
                apps =
                    listOf(
                        LimitApp("com.a.app", "Alpha App", 1_800_000L, null),
                        LimitApp("com.b.app", "Beta App", 600_000L, 30),
                    ),
                loading = false,
            )
        rule.setContent {
            LimitsScreen(
                state = state,
                period = UsagePeriod.Week,
                onSetPeriod = {},
                onSetTimer = { pkg, minutes -> picked = pkg to minutes },
            )
        }
        rule.onNodeWithText("Alpha App").performClick()
        rule.onNodeWithText("1 h").performClick()
        assertEquals("com.a.app" to 60, picked)
    }

    @Test fun windDown_customManualAndGrayscaleGate() {
        var manual: Int? = null
        var manualCalled = false
        val state =
            ScreenTimeUiState(
                loading = false,
                grayscaleSupported = false,
                windDown = WindDownSchedule(enabled = true, grayscale = true, doNotDisturb = true),
            )
        rule.setContent {
            WindDownScreen(
                state = state,
                onEnabledChange = {},
                onStartChange = { _, _ -> },
                onEndChange = { _, _ -> },
                onToggleDay = {},
                onGrayscaleChange = {},
                onDndChange = {},
                onManualWindDown = {
                    manualCalled = true
                    manual = it
                },
            )
        }
        rule
            .onNodeWithText("System grayscale needs MAOS wellbeing access.", substring = true)
            .assertExists()
        rule.onRoot().performTouchInput {
            down(center)
            moveBy(
                androidx.compose.ui.geometry
                    .Offset(0f, -700f),
            )
            up()
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Wind down for 1 h").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Wind down for 1 h").performClick()
        assertEquals(true, manualCalled)
        assertEquals(60, manual)
    }
}
