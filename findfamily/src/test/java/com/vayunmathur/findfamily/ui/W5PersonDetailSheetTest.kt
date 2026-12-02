package com.vayunmathur.findfamily.ui

// FIXTURE RELATIVE-TIME EXCEPTION: timestamps are seeded relative to the wall clock the code under test reads internally, so the fresh/expired/relative-time branch under test keeps its meaning; a fixed past instant would silently change that branch.

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.platform.PersonActions
import com.vayunmathur.findfamily.platform.PersonUiState
import kotlin.time.Clock
import org.junit.Rule
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Robolectric Compose tests for [PersonDetailSheet]: no hide/sharing or
 * delete controls on the people page; no-show entry remains.
 */
@RunWith(AndroidJUnit4::class)
class W5PersonDetailSheetTest {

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

    @Test
    fun otherPersonHasNoHideOrDeleteControls() {
        // Networking.userid defaults to 0L and cannot be set from tests;
        // any nonzero user id is therefore "another person".
                rule.setContent {
            PersonDetailSheet(
                state = PersonUiState(user = user(1L)),
                actions = PersonActions.Noop,
            )
        }
        assertTrue(
            rule.onAllNodesWithText("Share your location with this person", substring = true)
                .fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            rule.onAllNodesWithText("Remove person", substring = true)
                .fetchSemanticsNodes().isEmpty(),
        )
        rule.onNodeWithText("Watch for no-show", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Change connected contact", substring = true).assertIsDisplayed()
    }

    @Test
    fun selfHasNoHideControls() {
        rule.setContent {
            PersonDetailSheet(
                state = PersonUiState(user = user(0L)),
                actions = PersonActions.Noop,
            )
        }
        rule.onNodeWithText("Change connected contact", substring = true).assertIsDisplayed()
        assertTrue(
            rule.onAllNodesWithText("Share your location with this person", substring = true)
                .fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun pausedNoteNotShown() {
                rule.setContent {
            PersonDetailSheet(
                state = PersonUiState(user = user(1L), sharingGloballyEnabled = false),
                actions = PersonActions.Noop,
            )
        }
        assertTrue(
            rule.onAllNodesWithText("Sharing is paused", substring = true)
                .fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun noShowButtonRequestsDialogRoute() {
        var requested = false
                rule.setContent {
            PersonDetailSheet(
                state = PersonUiState(user = user(1L)),
                actions = PersonActions.Noop,
                onShowNoShowAlert = { requested = true },
            )
        }
        rule.onNodeWithText("Watch for no-show", substring = true).performClick()
        // The dialog is a route: the sheet only requests it, the host pushes it.
        assertTrue(requested)
    }
}
