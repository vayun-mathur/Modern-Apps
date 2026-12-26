package com.vayunmathur.findfamily.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.findfamily.BuildConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E journeys for `:findfamily`:
 * - Seeded `PersonSheet` actions + `PersonHistory` full screen and scrubber steps.
 * - Creating a waypoint through `Route.WaypointSheet`.
 * - `AddLinkDialog` empty-title gate and expiry timer dropdown options (`15 minutes` -> `1 hour`).
 * - Dev-only `AddTrackerDialog` gating.
 * - `MissingFeaturesDialog` honest check when auto-pushed on this device.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private val harness = FindFamilyE2eHarness()

    @Before
    fun setup() =
        runBlocking {
            harness.grantAllPermissions()
            cleanup()
        }

    @After
    fun cleanup() =
        runBlocking {
            harness.deleteUsersNamed(SEEDED_PERSON)
            harness.deleteWaypointsNamed(SEEDED_PLACE_UI)
        }

    private fun openSeededPersonSheet() {
        harness.waitHome(SEEDED_PERSON)
        harness.scrollToText(SEEDED_PERSON)
        harness.clickText(SEEDED_PERSON)
        harness.waitText(SEEDED_PERSON)
    }

    @Test
    fun personSheet_seededPerson_showsAllActionsAndHistoryFab() =
        runBlocking {
            harness.seedUser(name = SEEDED_PERSON)
            harness.launch()
            openSeededPersonSheet()

            harness.scrollToText("Watch for no-show")
            harness.scrollToText("Change connected contact")
            harness.scrollToText("Security Code")
            harness.scrollToText("Delete person")
            assertNotNull(
                "history FAB missing while a person is selected",
                harness.device.wait(
                    Until.findObject(By.desc("Show location history")),
                    FindFamilyE2eHarness.TIMEOUT_MS,
                ),
            )
            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    @Test
    fun waypointAdd_viaUi_rendersUnderSavedPlacesAndPersists() =
        runBlocking {
            harness.launch()
            harness.waitHome()

            harness.openAddMenuItem("Location")
            harness.waitText("Name")
            harness.fillField(0, SEEDED_PLACE_UI)
            harness.scrollToText("OK")
            harness.clickText("OK")

            harness.scrollToText(FindFamilyE2eHarness.SAVED_PLACES_HEADER)
            harness.waitText(SEEDED_PLACE_UI)
            assertTrue(
                "waypoint not persisted in Room",
                harness.waitForCondition {
                    runBlocking {
                        harness.repository.waypointStore
                            .getAll()
                            .any { it.name == SEEDED_PLACE_UI }
                    }
                },
            )
            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    @Test
    fun personHistory_fromPersonSheet_showsHistoryTitleStepsAndReturns() =
        runBlocking {
            val userId = harness.seedUser(name = SEEDED_PERSON, locationName = "E2E Park")
            harness.seedLocation(userId = userId)
            harness.launch()
            openSeededPersonSheet()

            harness.clickDesc("Show location history")
            harness.waitText("History: $SEEDED_PERSON")
            harness.waitText("-5m")
            harness.waitText("-1m")
            harness.waitText("+5m")
            harness.clickText("-5m")

            // Navigating back returns to PersonSheet on the live map.
            harness.clickDesc("Back")
            harness.waitText(SEEDED_PERSON)
            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    @Test
    fun addLinkDialog_emptyTitleGateAndExpiryTimerOptions() =
        runBlocking {
            val before =
                harness.repository.temporaryLinks
                    .first()
                    .size
            harness.launch()
            harness.waitHome()

            harness.openAddMenuItem("Link")
            harness.waitText("Share via link")
            harness.waitText("Title")

            // Empty title disables Create Temporary Link.
            val createBtn = harness.waitText("Create Temporary Link")
            assertFalse(
                "Create Temporary Link must be disabled for an empty title",
                harness.isControlEnabled(createBtn),
            )

            // Open expiry timer dropdown ("15 minutes" default) and select "1 hour".
            harness.clickText("15 minutes")
            harness.waitText("30 minutes")
            harness.waitText("1 hour")
            harness.clickText("1 hour")
            harness.waitText("1 hour")

            // Dismiss without creating a link.
            harness.device.pressBack()
            assertEquals(
                "dismissing link dialog must not create a link",
                before,
                harness.repository.temporaryLinks
                    .first()
                    .size,
            )
            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    @Test
    fun trackerDialog_devOnly_showsScanningOrIsAbsentFromMenu() {
        harness.launch()
        harness.waitHome()
        harness.openAddMenu()

        if (BuildConfig.DEV_BUILD) {
            harness.clickText("Tracker")
            harness.waitText("Add tracker")
            harness.waitAny("Scanning for trackers…", "Put tracker in pairing mode, then tap it.")
            harness.clickText("Cancel")
            assertNull(
                "tracker dialog did not dismiss on Cancel",
                harness.device.wait(Until.findObject(By.text("Add tracker")), FindFamilyE2eHarness.SHORT_TIMEOUT_MS),
            )
        } else {
            assertNull(
                "Tracker must not be offered outside DEV_BUILD",
                harness.device.wait(Until.findObject(By.text("Tracker")), FindFamilyE2eHarness.SHORT_TIMEOUT_MS),
            )
            harness.waitText("Person")
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun missingFeaturesDialog_whenReachable_showsRequiredFeaturesTextAndDismisses() {
        harness.launch(dismissAutoDialogs = false)
        val dialog =
            harness.device.wait(
                Until.findObject(By.text(FindFamilyE2eHarness.MISSING_FEATURES_TITLE)),
                8_000L,
            )
        if (dialog != null) {
            harness.waitText("Enable Network Location and Geocoder to continue.")
            harness.clickText("OK")
            assertNull(
                "missing-features dialog did not dismiss on OK",
                harness.device.wait(
                    Until.findObject(By.text(FindFamilyE2eHarness.MISSING_FEATURES_TITLE)),
                    FindFamilyE2eHarness.SHORT_TIMEOUT_MS,
                ),
            )
        }
        harness.waitHome()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        const val SEEDED_PERSON = "E2E Alice"
        const val SEEDED_PLACE_UI = "E2E UI Place"
    }
}
