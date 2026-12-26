package com.vayunmathur.findfamily.ui

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.findfamily.notifications.FindFamilyNotificationChannels
import com.vayunmathur.findfamily.platform.LocationServiceController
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
 * Core E2E journeys for `:findfamily`:
 * - `AddPersonDialog` Share mode (`Copy link`) and Receive mode (`findfamily://add/...` deep link).
 * - Seeded Saved Places rendering + occupancy wording (`Nobody here`, `<A> is here`, `<A>, <B> are here`).
 * - Global sharing pause/resume persistence (`LocationServiceController`) + per-person notification channels.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private val harness = FindFamilyE2eHarness()

    @Before
    fun setup() =
        runBlocking {
            harness.grantAllPermissions()
            cleanup()
            LocationServiceController.setGlobalSharingEnabled(harness.targetContext, true)
        }

    @After
    fun cleanup() =
        runBlocking {
            harness.deleteWaypointsNamed(SEEDED_PLACE)
            harness.deleteUsersNamed(OCCUPANT_A, OCCUPANT_B)
            LocationServiceController.setGlobalSharingEnabled(harness.targetContext, true)
        }

    @Test
    fun addPersonDialog_shareAndDeepLinkReceiveModes_doNotCreateUserWithoutConfirm() =
        runBlocking {
            val beforeCount = harness.repository.getAllUsers().size

            // 1. Share mode via FAB -> Person: shows Add Person + Copy link, no manual FFID field.
            harness.launch()
            harness.waitHome()
            harness.openAddMenuItem("Person")
            harness.waitText("Add Person")
            harness.waitText("Copy link")
            harness.clickText("Copy link")
            assertNull(
                "Add Person share dialog should dismiss after Copy link",
                harness.device.wait(Until.findObject(By.text("Copy link")), FindFamilyE2eHarness.SHORT_TIMEOUT_MS),
            )

            // 2. Receive mode via invite deep link: Request Location stays disabled until a contact is picked.
            harness.launchDeepLink("findfamily://add/ABCD?k=testfingerprint")
            harness.waitText("Add Person")
            harness.waitText("Contact's Name")
            val requestBtn = harness.waitText("Request Location")
            assertFalse(
                "Request Location must be disabled until a contact name is picked",
                harness.isControlEnabled(requestBtn),
            )
            harness.device.pressBack()

            assertEquals(
                "dismissed invite flows must not add a user",
                beforeCount,
                harness.repository.getAllUsers().size,
            )
            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    @Test
    fun savedPlaces_seededWaypointAndOccupancyStates_renderUnderSavedPlaces() =
        runBlocking {
            harness.seedWaypoint(name = SEEDED_PLACE, range = 120.0)
            harness.launch()
            harness.waitHome()
            harness.scrollToText(FindFamilyE2eHarness.SAVED_PLACES_HEADER)
            harness.waitText(SEEDED_PLACE)
            harness.waitText("Nobody here")

            // Seed one occupant inside the waypoint: "<A> is here".
            harness.seedUser(name = OCCUPANT_A, locationName = SEEDED_PLACE)
            harness.scrollToTextContains("$OCCUPANT_A is here")

            // Seed a second occupant inside the same waypoint: "<A>, <B> are here".
            harness.seedUser(name = OCCUPANT_B, locationName = SEEDED_PLACE)
            harness.scrollToTextContains("are here")

            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    @Test
    fun globalSharingToggleAndNotificationChannels_persistAndStayHealthy() =
        runBlocking {
            val ctx = harness.targetContext
            assertTrue(LocationServiceController.isGlobalSharingEnabled(ctx))

            // Pause global sharing (Quick Settings tile backing store), launch UI, and verify persistence.
            LocationServiceController.setGlobalSharingEnabled(ctx, false)
            assertFalse(LocationServiceController.isGlobalSharingEnabled(ctx))

            harness.launch()
            harness.waitHome()

            // Re-enable global sharing and verify DataStore round-trip.
            LocationServiceController.setGlobalSharingEnabled(ctx, true)
            assertTrue(LocationServiceController.isGlobalSharingEnabled(ctx))

            // Verify per-person arrival, departure, and no-show notification channels create cleanly.
            FindFamilyNotificationChannels.ensureEntryExitChannels(ctx, CHANNEL_TEST_USER_ID, "E2E Notify")
            FindFamilyNotificationChannels.ensureNoShowChannel(ctx, CHANNEL_TEST_USER_ID, "E2E Notify")
            val nm = ctx.getSystemService(NotificationManager::class.java)
            assertNotNull(
                nm.getNotificationChannel(
                    FindFamilyNotificationChannels.entryExitChannelId(CHANNEL_TEST_USER_ID, true),
                ),
            )
            assertNotNull(
                nm.getNotificationChannel(
                    FindFamilyNotificationChannels.entryExitChannelId(CHANNEL_TEST_USER_ID, false),
                ),
            )
            assertNotNull(
                nm.getNotificationChannel(FindFamilyNotificationChannels.noShowChannelId(CHANNEL_TEST_USER_ID)),
            )

            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    private companion object {
        const val SEEDED_PLACE = "E2E Home Place"
        const val OCCUPANT_A = "E2E Occupant Alpha"
        const val OCCUPANT_B = "E2E Occupant Beta"
        const val CHANNEL_TEST_USER_ID = 990_001L
    }
}
