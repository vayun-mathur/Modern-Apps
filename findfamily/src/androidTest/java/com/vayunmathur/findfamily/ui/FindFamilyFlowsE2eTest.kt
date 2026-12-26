package com.vayunmathur.findfamily.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.findfamily.data.LocationSource
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.ui.dialogs.encodeBase26
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Expanded E2E journeys for `:findfamily`:
 * - Waypoint validation (`Name cannot be blank`, `Range must be a number`), Cancel, Create, Edit, and Delete via UI.
 * - Peer card states for LIVE + battery, `BATTERY_LOW`, `SHUTDOWN`, and `NETWORK_SIGHTING`.
 * - `PersonDetailSheet` dialogs: `SecurityCodeDialog`, `NoShowAlertDialog` (place + grace dropdowns + time picker),
 *   and `Delete person` removing the peer from UI and Room.
 * - Pending incoming `AwaitingRequestCard` -> `AddPersonDialog` (`Accept Location Request`).
 * - Seeded active & expired `TemporaryLinkCard` rendering, copy action, and delete removing from Room.
 */
@RunWith(AndroidJUnit4::class)
class FindFamilyFlowsE2eTest {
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
            harness.deleteWaypointsNamed(PLACE_INITIAL, PLACE_EDITED, PLACE_ALERT)
            harness.deleteUsersNamed(PEER_LIVE, PEER_LOW_BATT, PEER_SHUTDOWN, PEER_SIGHTING, PEER_DIALOGS)
            harness.deleteUsersById(PENDING_REQUEST_USER_ID)
            harness.deleteLinksNamed(LINK_ACTIVE, LINK_EXPIRED)
        }

    @Test
    fun waypoint_validationCancelCreateEditAndDelete_updatesRoom() =
        runBlocking {
            harness.launch()
            harness.waitHome()

            // 1. Open create waypoint sheet: blank name shows validation error and disables OK.
            harness.openAddMenuItem("Location")
            harness.waitText("Name cannot be blank")
            val disabledOk = harness.scrollToText("OK")
            assertFalse(
                "OK must be disabled when waypoint name is blank",
                harness.isControlEnabled(disabledOk),
            )

            // Invalid non-numeric radius shows range validation error.
            harness.fillField(0, PLACE_INITIAL)
            harness.fillField(1, "invalid")
            harness.waitText("Range must be a number")
            assertFalse(
                "OK must be disabled when radius is invalid",
                harness.isControlEnabled(harness.scrollToText("OK")),
            )

            // Cancel discards without persisting.
            harness.clickText("Cancel")
            assertTrue(
                "Cancel must not persist a waypoint",
                harness.repository.waypointStore
                    .getAll()
                    .none { it.name == PLACE_INITIAL },
            )

            // 2. Create valid waypoint.
            harness.openAddMenuItem("Location")
            harness.fillField(0, PLACE_INITIAL)
            harness.fillField(1, "150")
            harness.scrollToText("OK")
            harness.clickText("OK")

            harness.scrollToText(FindFamilyE2eHarness.SAVED_PLACES_HEADER)
            harness.waitText(PLACE_INITIAL)
            assertTrue(
                "created waypoint must persist in Room",
                harness.waitForCondition {
                    runBlocking {
                        harness.repository.waypointStore.getAll().any {
                            it.name == PLACE_INITIAL && it.range == 150.0
                        }
                    }
                },
            )

            // 3. Tap waypoint card to edit name and radius.
            harness.clickText(PLACE_INITIAL)
            harness.scrollToText("Delete saved place")
            harness.fillField(0, PLACE_EDITED)
            harness.fillField(1, "250")
            harness.scrollToText("OK")
            harness.clickText("OK")

            harness.scrollToText(PLACE_EDITED)
            assertTrue(
                "edited waypoint must persist in Room",
                harness.waitForCondition {
                    runBlocking {
                        harness.repository.waypointStore.getAll().any {
                            it.name == PLACE_EDITED && it.range == 250.0
                        }
                    }
                },
            )

            // 4. Tap edited waypoint and delete via "Delete saved place".
            harness.clickText(PLACE_EDITED)
            harness.scrollToText("Delete saved place")
            harness.clickText("Delete saved place")

            assertTrue(
                "deleted waypoint must be removed from Room",
                harness.waitForCondition {
                    runBlocking {
                        harness.repository.waypointStore
                            .getAll()
                            .none { it.name == PLACE_EDITED }
                    }
                },
            )
            assertNull(
                "deleted waypoint must vanish from Saved Places",
                harness.device.wait(Until.findObject(By.text(PLACE_EDITED)), FindFamilyE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    @Test
    fun peerCards_liveLowBatteryShutdownAndNetworkSighting_renderHonestStatuses() =
        runBlocking {
            val liveId = harness.seedUser(name = PEER_LIVE, locationName = "E2E Office")
            harness.seedLocation(userId = liveId, battery = 82f, source = LocationSource.LIVE)

            val lowBattId = harness.seedUser(name = PEER_LOW_BATT, locationName = "E2E Station")
            harness.seedLocation(userId = lowBattId, battery = 11f, source = LocationSource.BATTERY_LOW)

            val shutdownId = harness.seedUser(name = PEER_SHUTDOWN, locationName = "E2E Airport")
            harness.seedLocation(userId = shutdownId, battery = 4f, source = LocationSource.SHUTDOWN)

            val sightingId = harness.seedUser(name = PEER_SIGHTING, locationName = "E2E Market")
            harness.seedLocation(userId = sightingId, battery = 0f, source = LocationSource.NETWORK_SIGHTING)

            harness.launch()
            harness.waitHome(PEER_LIVE)

            harness.scrollToText(PEER_LIVE)
            harness.scrollToTextContains("At E2E Office")
            harness.scrollToText(PEER_LOW_BATT)
            harness.scrollToTextContains("Low battery report")
            harness.scrollToText(PEER_SHUTDOWN)
            harness.scrollToTextContains("Phone switched off")
            harness.scrollToText(PEER_SIGHTING)
            harness.scrollToTextContains("Seen by a passing phone")

            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    @Test
    fun personSheet_securityCodeNoShowAlertAndDeletePerson_workEndToEnd() =
        runBlocking {
            harness.seedWaypoint(name = PLACE_ALERT, range = 100.0)
            val userId = harness.seedUser(name = PEER_DIALOGS, locationName = PLACE_ALERT)
            harness.seedLocation(userId = userId)

            harness.launch()
            harness.waitHome(PEER_DIALOGS)
            harness.scrollToText(PEER_DIALOGS)
            harness.clickText(PEER_DIALOGS)

            // 1. Security Code dialog opens and dismisses via Done.
            harness.scrollToText("Security Code")
            harness.clickText("Security Code")
            harness.waitText("Security Code")
            harness.waitTextContains("key isn't available yet")
            harness.clickText("Done")
            assertNull(
                "Security Code dialog did not dismiss on Done",
                harness.device.wait(Until.findObject(By.text("Done")), FindFamilyE2eHarness.SHORT_TIMEOUT_MS),
            )

            // 2. No-Show Alert dialog: pick expected place, pick grace period, open time picker, verify Watch gate.
            harness.scrollToText("Watch for no-show")
            harness.clickText("Watch for no-show")
            harness.waitText("Watch for $PEER_DIALOGS not arriving")
            harness.waitText("Expected place")
            harness.waitText("Wait extra")

            // Watch button starts disabled before date + time are chosen.
            assertFalse(
                "Watch must be disabled without date and time",
                harness.isControlEnabled(harness.waitText("Watch")),
            )

            // Expected place dropdown lists Anywhere + seeded waypoint.
            harness.clickText("Anywhere")
            harness.waitText(PLACE_ALERT)
            harness.clickText(PLACE_ALERT)
            harness.waitText(PLACE_ALERT)

            // Grace period dropdown ("30 minutes" default) switches to "15 minutes".
            harness.clickText("30 minutes")
            harness.waitText("15 minutes")
            harness.clickText("15 minutes")
            harness.waitText("15 minutes")

            // Time picker opens and confirms with OK.
            harness.clickText("Pick time")
            harness.clickText("OK")
            harness.waitText("12:00")

            // Dismiss No-Show dialog back to PersonDetailSheet.
            harness.device.pressBack()
            harness.waitText("Delete person")

            // 3. Delete person removes the peer from UI and Room.
            harness.clickText("Delete person")
            assertTrue(
                "deleted person must be removed from Room",
                harness.waitForCondition {
                    runBlocking {
                        harness.repository.getAllUsers().none { it.name == PEER_DIALOGS }
                    }
                },
            )
            assertNull(
                "deleted person still shown in FamilyListSheet",
                harness.device.wait(Until.findObject(By.text(PEER_DIALOGS)), FindFamilyE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    @Test
    fun awaitingRequestAndTemporaryLinks_renderAndInteractCleanly() =
        runBlocking {
            // Seed an incoming pending request + one active and one expired temporary link.
            harness.seedUser(
                name = "",
                requestStatus = RequestStatus.AWAITING_REQUEST,
                id = PENDING_REQUEST_USER_ID,
            )
            harness.seedTemporaryLink(
                id = LINK_ACTIVE_ID,
                name = LINK_ACTIVE,
                deleteAt = FindFamilyE2eHarness.FUTURE_EXPIRY_INSTANT,
            )
            harness.seedTemporaryLink(
                id = LINK_EXPIRED_ID,
                name = LINK_EXPIRED,
                deleteAt = FindFamilyE2eHarness.PAST_EXPIRY_INSTANT,
            )
            val encodedSender = PENDING_REQUEST_USER_ID.encodeBase26()

            harness.launch()
            harness.waitHome()

            // 1. Incoming request card opens AddPersonDialog in Accept mode.
            harness.scrollToText("Location Sharing Requests")
            harness.waitText("Request from $encodedSender")
            harness.clickDesc("Accept location request from $encodedSender")
            harness.waitText("Add Person")
            harness.waitText("Contact's Name")
            val acceptBtn = harness.waitText("Accept Location Request")
            assertFalse(
                "Accept Location Request must be disabled before picking a contact",
                harness.isControlEnabled(acceptBtn),
            )
            harness.device.pressBack()

            // 2. Temporary Links section shows both active ("Expires ...") and expired ("Expired ...") cards.
            harness.scrollToText("Temporary Links")
            harness.waitText(LINK_ACTIVE)
            harness.waitTextContains("Expires ")
            harness.scrollToText(LINK_EXPIRED)
            harness.waitTextContains("Expired ")

            // Copy action on active link succeeds without crashing.
            harness.clickDesc("Copy $LINK_ACTIVE link")

            // Delete action removes the expired link from UI and Room.
            harness.clickDesc("Delete $LINK_EXPIRED link")
            assertTrue(
                "deleted temporary link must be removed from Room",
                harness.waitForCondition {
                    runBlocking {
                        harness.repository.temporaryLinks
                            .first()
                            .none { it.name == LINK_EXPIRED }
                    }
                },
            )
            assertNull(
                "deleted temporary link still rendered",
                harness.device.wait(Until.findObject(By.text(LINK_EXPIRED)), FindFamilyE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertEquals(harness.packageName, harness.device.currentPackageName)
            Unit
        }

    private companion object {
        const val PLACE_INITIAL = "E2E Meadow"
        const val PLACE_EDITED = "E2E Central Meadow"
        const val PLACE_ALERT = "E2E Alert Home"

        const val PEER_LIVE = "E2E LivePeer"
        const val PEER_LOW_BATT = "E2E LowBattPeer"
        const val PEER_SHUTDOWN = "E2E ShutdownPeer"
        const val PEER_SIGHTING = "E2E SightingPeer"
        const val PEER_DIALOGS = "E2E DialogPeer"

        const val PENDING_REQUEST_USER_ID = 42_197L
        const val LINK_ACTIVE_ID = 880_001L
        const val LINK_EXPIRED_ID = 880_002L
        const val LINK_ACTIVE = "E2E Active Trip"
        const val LINK_EXPIRED = "E2E Old Trip"
    }
}
