package com.vayunmathur.findfamily.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WatchDeviceCardTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun showsYourWatchAsDeviceAndRingsWatch() {
        var rings = 0
        rule.setContent {
            WatchDeviceCard(
                watchLocation = WearWatchLocation(377_749_000, -1_224_194_000, 10, 1_700_000_000_000L, 80),
                ringing = false,
                onRingWatch = { rings++ },
                onStopRinging = {},
            )
        }
        rule.onNodeWithText("Your watch").assertIsDisplayed()
        rule.onNodeWithText("Ring watch").assertIsDisplayed()
        rule.onNodeWithText("Ring watch").performClick()
        assertTrue(rings == 1)
    }

    @Test
    fun noLocationStillShowsDeviceRowWithoutPersonWording() {
        rule.setContent {
            WatchDeviceCard(watchLocation = null, ringing = false, onRingWatch = {}, onStopRinging = {})
        }
        rule.onNodeWithText("Your watch").assertIsDisplayed()
        rule.onNodeWithText("Watch location not yet received").assertIsDisplayed()
    }

    @Test
    fun familyListSheetShowsWatchCardWhenRingingOrCompanionPresentWithoutWatchLocation() {
        var stopped = 0
        rule.setContent {
            FamilyListSheet(
                state = com.vayunmathur.findfamily.platform.FamilyListUiState(
                    watchLocation = null,
                    isRinging = true,
                    companionPresent = false,
                ),
                actions = object : com.vayunmathur.findfamily.platform.FamilyListActions {
                    override fun stopRinging() {
                        stopped++
                    }
                },
            )
        }
        rule.onNodeWithText("Your watch").assertIsDisplayed()
        rule.onNodeWithText("Stop ringing").assertIsDisplayed()
        rule.onNodeWithText("Stop ringing").performClick()
        assertTrue(stopped == 1)
    }

    @Test
    fun familyListSheetShowsWatchCardWhenCompanionPresentEvenBeforeFirstWatchFix() {
        rule.setContent {
            FamilyListSheet(
                state = com.vayunmathur.findfamily.platform.FamilyListUiState(
                    watchLocation = null,
                    isRinging = false,
                    companionPresent = true,
                ),
                actions = com.vayunmathur.findfamily.platform.FamilyListActions.Noop,
            )
        }
        rule.onNodeWithText("Your watch").assertIsDisplayed()
        rule.onNodeWithText("Ring watch").assertIsDisplayed()
    }
}
