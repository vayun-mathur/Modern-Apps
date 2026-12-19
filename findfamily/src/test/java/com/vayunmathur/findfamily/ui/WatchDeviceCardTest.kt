package com.vayunmathur.findfamily.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.platform.FamilyListActions
import com.vayunmathur.findfamily.platform.FamilyListUiState
import com.vayunmathur.findfamily.platform.WatchActions
import com.vayunmathur.findfamily.platform.WatchUiState
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WatchDeviceCardTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun watchCardLooksLikeUserCardWithSpeedBatteryBarAndOpensDetail() {
        var clicks = 0
        rule.setContent {
            WatchDeviceCard(
                watchLocation = WearWatchLocation(
                    latE7 = 377_749_000,
                    lonE7 = -1_224_194_000,
                    accuracyMeters = 10,
                    updatedAtMillis = 1_700_000_000_000L,
                    batteryPercent = 80,
                    speedMps = 2.5f,
                ),
                placeName = "Home",
                onClick = { clicks++ },
            )
        }
        rule.onNodeWithText("Your watch").assertIsDisplayed()
        rule.onNodeWithText("80%").assertIsDisplayed()
        rule.onNodeWithText("At Home", substring = true).assertIsDisplayed()
        // Ring / Find actions moved onto WatchDetailSheet, not inline on the card.
        assertEquals(0, rule.onAllNodesWithText("Ring watch").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Find watch").fetchSemanticsNodes().size)
        rule.onNodeWithText("Your watch").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun noLocationStillShowsDeviceRowWithoutPersonWording() {
        rule.setContent {
            WatchDeviceCard(watchLocation = null, onClick = null)
        }
        rule.onNodeWithText("Your watch").assertIsDisplayed()
        rule.onNodeWithText("No location yet").assertIsDisplayed()
    }

    @Test
    fun watchDetailSheetExposesFindRingAndStopRingingActions() {
        var rings = 0
        var stops = 0
        var finds = 0
        rule.setContent {
            WatchDetailSheet(
                state = WatchUiState(
                    watchLocation = WearWatchLocation(
                        latE7 = 377_749_000,
                        lonE7 = -1_224_194_000,
                        accuracyMeters = 8,
                        updatedAtMillis = 1_700_000_000_000L,
                        batteryPercent = 65,
                        speedMps = 1.2f,
                    ),
                    placeName = "Home",
                    distanceMeters = 15.0,
                    isRinging = true,
                ),
                actions = object : WatchActions {
                    override fun ringWatch() { rings++ }
                    override fun stopRinging() { stops++ }
                    override fun findWatch() { finds++ }
                },
            )
        }
        rule.onNodeWithText("Your watch").assertIsDisplayed()
        rule.onNodeWithText("65%").assertIsDisplayed()
        rule.onNodeWithText("15 m from phone").assertIsDisplayed()
        rule.onNodeWithText("Accuracy ±8 m").assertIsDisplayed()
        rule.onNodeWithText("Find watch").assertIsDisplayed().performClick()
        rule.onNodeWithText("Ring watch").assertIsDisplayed().performClick()
        rule.onNodeWithText("Stop ringing").assertIsDisplayed().performClick()
        assertEquals(1, finds)
        assertEquals(1, rings)
        assertEquals(1, stops)
    }

    @Test
    fun watchPictureCircleMarkerIsClickable() {
        var clicked = false
        rule.setContent {
            WatchPicture(70.dp, contentDescription = "Your watch", onClick = { clicked = true })
        }
        rule.onNodeWithContentDescription("Your watch").assertIsDisplayed().performClick()
        assertTrue(clicked)
    }

    @Test
    fun familyListSheetShowsWatchCardWhenRingingOrCompanionPresentAndSelectsWatch() {
        var selected = 0
        rule.setContent {
            FamilyListSheet(
                state = FamilyListUiState(
                    watchLocation = null,
                    isRinging = true,
                    companionPresent = false,
                ),
                actions = object : FamilyListActions {
                    override fun selectWatch() {
                        selected++
                    }
                },
            )
        }
        rule.onNodeWithText("Your watch").assertIsDisplayed().performClick()
        assertEquals(1, selected)
    }

    @Test
    fun familyListSheetShowsWatchCardWhenCompanionPresentEvenBeforeFirstWatchFix() {
        var selected = 0
        rule.setContent {
            FamilyListSheet(
                state = FamilyListUiState(
                    watchLocation = null,
                    isRinging = false,
                    companionPresent = true,
                ),
                actions = object : FamilyListActions {
                    override fun selectWatch() {
                        selected++
                    }
                },
            )
        }
        rule.onNodeWithText("Your watch").assertIsDisplayed().performClick()
        assertEquals(1, selected)
    }
}
