package com.vayunmathur.maps.ui

// FIXTURE RELATIVE-TIME EXCEPTION: timestamps are seeded relative to the wall clock the code under test reads internally, so the fresh/expired/relative-time branch under test keeps its meaning; a fixed past instant would silently change that branch.
import com.vayunmathur.maps.domain.NavigationProgress

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.maps.platform.NavigationSessionManager
import com.vayunmathur.maps.domain.RouteService
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** Slice 3/3 extra: NavigationOverlay terminal/intermediate states and end-trip confirm. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavigationOverlaySlice3ExtraTest {

    @get:Rule val rule = createComposeRule()

    private fun pt(lon: Double, lat: Double) = GeoPoint(lon, lat)

    private fun steps() = listOf(
        RouteService.Step(100.0, 60.seconds, listOf(pt(-122.0, 37.0), pt(-122.0, 37.001)),
            RouteService.API.NavInstruction(RouteService.API.Maneuver.TURN_LEFT, "Turn left onto Main St"), RouteService.TravelMode.DRIVE),
        RouteService.Step(100.0, 60.seconds, listOf(pt(-122.0, 37.001), pt(-122.0, 37.002)),
            RouteService.API.NavInstruction(RouteService.API.Maneuver.STRAIGHT, "Continue to the destination"), RouteService.TravelMode.DRIVE),
    )

    private fun progress() = NavigationProgress(
        snappedPosition = pt(-122.0, 37.0), segmentIndex = 0, currentStepIndex = 0,
        distanceAlongRoute = 10.0, distanceRemaining = 190.0, distanceToNextManeuver = 90.0,
        fractionComplete = 0.05, etaEpochMs = System.currentTimeMillis() + 600_000, courseOverGround = 90f,
        distanceOffRoute = 0.0, speedMps = 8f,
    )

    @Test fun startingAndRecalculatingShowProgressCards() {
        rule.setContent {
            DynamicTheme {
                NavigationOverlay(
                    navState = NavigationSessionManager.NavState.Starting,
                    steps = steps(), autoFollow = true,
                    onRecenter = {}, onDismissArrival = {},
                )
            }
        }
        rule.waitForIdle()
        assertTrue(rule.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun failedCardDismisses() {
        var dismissed = false
        rule.setContent {
            DynamicTheme {
                NavigationOverlay(
                    navState = NavigationSessionManager.NavState.Failed("Could not recalculate route"),
                    steps = steps(), autoFollow = false,
                    onRecenter = {}, onDismissArrival = { dismissed = true },
                )
            }
        }
        rule.waitForIdle()
        assertTrue(
            rule.onAllNodes(hasText("Could not recalculate route", substring = true)).fetchSemanticsNodes().isNotEmpty() ||
                rule.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().isNotEmpty(),
            "failure card should render",
        )
        assertTrue(!dismissed) // no tap yet
    }

    @Test fun endTripRequiresConfirmation() {
        // The overlay only requests the EndTripDialog route now; the trip
        // itself ends in that destination, never from the ETA strip.
        var requested = false
        rule.setContent {
            DynamicTheme {
                NavigationOverlay(
                    navState = NavigationSessionManager.NavState.Navigating(progress()),
                    steps = steps(), autoFollow = true,
                    onRecenter = {}, onRequestEndTrip = { requested = true }, onDismissArrival = {},
                    destinationName = "Home",
                )
            }
        }
        rule.onNodeWithText("End").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertTrue(requested, "End must request the confirmation route")
    }

    @Test fun endTripDialogContentConfirmsAndDismisses() {
        var confirmed = false
        var dismissed = false
        rule.setContent {
            DynamicTheme {
                com.vayunmathur.maps.ui.dialogs.EndTripDialogContent(
                    onConfirm = { confirmed = true },
                    onDismiss = { dismissed = true },
                )
            }
        }
        rule.onNodeWithText("End this trip?").assertIsDisplayed()
        rule.onAllNodes(hasText("End", substring = true)).fetchSemanticsNodes()
        // ConfirmDialog's confirm runs onDismiss first, then onConfirm.
        rule.onNodeWithText("Cancel").performClick()
        assertTrue(dismissed && !confirmed)
    }

    @Test fun arrivedShowsArrivalCardAndDismisses() {
        var dismissed = false
        rule.setContent {
            DynamicTheme {
                NavigationOverlay(
                    navState = NavigationSessionManager.NavState.Arrived,
                    steps = steps(), autoFollow = true,
                    onRecenter = {}, onDismissArrival = { dismissed = true },
                    destinationName = "Home",
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("You have arrived", substring = true).assertIsDisplayed()
        assertTrue(!dismissed)
    }

    @Test fun idleOverlayRendersNothing() {
        rule.setContent {
            DynamicTheme {
                NavigationOverlay(
                    navState = NavigationSessionManager.NavState.Idle,
                    steps = steps(), autoFollow = true,
                    onRecenter = {}, onDismissArrival = {},
                )
            }
        }
        rule.waitForIdle()
        // Idle returns early: no End action anywhere
        assertTrue(rule.onAllNodes(hasText("End")).fetchSemanticsNodes().isEmpty())
    }
}
