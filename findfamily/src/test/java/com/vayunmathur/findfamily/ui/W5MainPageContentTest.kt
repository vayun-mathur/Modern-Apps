package com.vayunmathur.findfamily.ui

// FIXTURE RELATIVE-TIME EXCEPTION: timestamps are seeded relative to the wall clock the code under test reads internally, so the fresh/expired/relative-time branch under test keeps its meaning; a fixed past instant would silently change that branch.

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.platform.FamilyListActions
import com.vayunmathur.findfamily.platform.FamilyListUiState
import com.vayunmathur.findfamily.platform.MainPageUiState
import kotlin.time.Clock
import org.junit.Rule
import org.junit.runner.RunWith
import kotlin.test.Test

/**
 * Robolectric Compose tests for the in-page bottom panel
 * ([MainSheetContent]): `Route.PersonSheet` / `Route.WaypointSheet` are
 * OverlayPage routes whose content the navigation layer delivers into
 * this panel (explicit `overlayContent` here, without a nav graph), and
 * with no overlay the panel shows the family list.
 */
@RunWith(AndroidJUnit4::class)
class W5MainPageContentTest {

    @get:Rule
    val rule = createComposeRule()

    private fun user(id: Long) = User(
        name = "Alice",
        photo = null,
        locationName = "Home",
        sendingEnabled = true,
        requestStatus = RequestStatus.MUTUAL_CONNECTION,
        lastLocationChangeTime = Clock.System.now(),
        id = id,
    )

    private fun content(state: MainPageUiState, overlay: (@androidx.compose.runtime.Composable () -> Unit)? = null) {
        rule.setContent {
            MainSheetContent(
                state = state,
                familyActions = FamilyListActions.Noop,
                overlayContent = overlay,
            )
        }
    }

    @Test
    fun emptyFamilyShowsListWithoutCrash() {
        content(MainPageUiState())
        rule.waitForIdle()
    }

    @Test
    fun familyListRendersConnectedUser() {
        content(
            MainPageUiState(
                familyList = FamilyListUiState(connectedUsers = listOf(user(1L))),
            ),
        )
        rule.onNodeWithText("Alice").assertIsDisplayed()
    }

    @Test
    fun personOverlayDeliversPanelContent() {
        content(
            MainPageUiState(
                selectedUserId = 1L,
                familyList = FamilyListUiState(connectedUsers = listOf(user(1L))),
            ),
            overlay = { androidx.compose.material3.Text("PERSON-PANEL") },
        )
        rule.onNodeWithText("PERSON-PANEL").assertIsDisplayed()
        // The family list is replaced, not overlaid: its row is gone.
        kotlin.test.assertEquals(
            0,
            rule.onAllNodesWithText("Alice").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun waypointOverlayDeliversPanelContent() {
        content(
            MainPageUiState(
                selectedWaypointId = 5L,
                familyList = FamilyListUiState(connectedUsers = listOf(user(1L))),
            ),
            overlay = { androidx.compose.material3.Text("WAYPOINT-PANEL") },
        )
        rule.onNodeWithText("WAYPOINT-PANEL").assertIsDisplayed()
        kotlin.test.assertEquals(
            0,
            rule.onAllNodesWithText("Alice").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun selectedIdsAloneDoNotSwapPanelContent() {
        // Selection is a route, not panel state: carrying the ids as map
        // data without an overlay delivery leaves the family list in place.
        content(
            MainPageUiState(
                selectedUserId = 1L,
                familyList = FamilyListUiState(connectedUsers = listOf(user(1L))),
            ),
        )
        rule.onNodeWithText("Alice").assertIsDisplayed()
    }
}
