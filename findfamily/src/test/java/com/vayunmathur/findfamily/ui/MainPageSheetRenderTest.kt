package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.platform.FamilyListActions
import com.vayunmathur.findfamily.platform.FamilyListUiState
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.library.ui.DynamicTheme
import kotlin.test.Test
import kotlin.time.Instant
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The family-list bottom sheet must render at its peek on the real page. */
@RunWith(RobolectricTestRunner::class)
class MainPageSheetRenderTest {

    @get:Rule val rule = createComposeRule()

    @Test fun familyListSheetIsDisplayedAtPeek() {
        val now = Instant.parse("2026-02-13T17:41:09Z")
        val maya = User(
            name = "Maya Chen",
            photo = null,
            locationName = "Home",
            sendingEnabled = true,
            requestStatus = RequestStatus.MUTUAL_CONNECTION,
            lastLocationChangeTime = now,
            id = 1,
        )
        val location = LocationValue(
            userid = 1,
            coord = Coord(37.7749, -122.4194),
            speed = 0f,
            acc = 6f,
            timestamp = now,
            battery = 78f,
            id = 1,
        )
        rule.setContent {
            DynamicTheme(darkTheme = true) {
                MainPageContent(
                    state = MainPageUiState(
                        familyList = FamilyListUiState(
                            connectedUsers = listOf(maya),
                            locationByUser = mapOf(1L to location),
                        ),
                    ),
                    familyActions = FamilyListActions.Noop,
                    actions = MainPageActions.Noop,
                    map = { Box(Modifier.fillMaxSize().background(Color.LightGray)) },
                )
            }
        }
        rule.onNodeWithText("Maya Chen", substring = true).assertIsDisplayed()
    }
}
