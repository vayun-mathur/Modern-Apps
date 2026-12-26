package com.vayunmathur.emergency.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.emergency.data.EmergencyContact
import com.vayunmathur.emergency.data.EmergencyInfo
import com.vayunmathur.emergency.data.ORGAN_DONOR_NO
import com.vayunmathur.emergency.data.ORGAN_DONOR_YES
import com.vayunmathur.emergency.platform.EmergencyActions
import com.vayunmathur.emergency.platform.EmergencyUiState
import com.vayunmathur.emergency.platform.HealthConnectMedicalState
import com.vayunmathur.emergency.platform.OwnerPickCandidates
import com.vayunmathur.emergency.platform.sampleContact
import com.vayunmathur.emergency.platform.sampleHealthConnect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Interactive on-device E2E coverage for `:emergency` dialogs, inline error rows, populated
 * medical/contacts/Health Connect views, and editor permission/loading/removal states.
 *
 * Renders screens inside the manifest-declared `ComponentActivity` driven by UiAutomator so every
 * click, scroll, dialog dismissal, and accessibility label runs on the real Android framework
 * without Espresso's hidden-API crash.
 */
@RunWith(AndroidJUnit4::class)
class EmergencyFlowsAndDialogsE2eTest {
    @Before
    fun setUp() {
        EmergencyE2eHarness.resetEmergencyState()
    }

    @After
    fun tearDown() {
        EmergencyE2eHarness.resetEmergencyState()
    }

    // --- Dialogs: OwnerAddressDialog (Cancel & Confirm) ---

    @Test
    fun ownerAddressDialog_cancelPreservesStateWithoutMutation() {
        var uiState by mutableStateOf(
            EmergencyUiState(
                loading = false,
                hasContactsAccess = true,
                ownerCandidates =
                    OwnerPickCandidates(
                        name = CANDIDATE_NAME,
                        addresses = listOf(ADDR_PRIMARY, ADDR_SECONDARY),
                    ),
            ),
        )
        val confirmed = mutableListOf<String>()
        val dismissCount = AtomicInteger(0)

        val actions =
            object : EmergencyActions {
                override fun confirmOwnerAddress(address: String) {
                    confirmed += address
                    val name = uiState.ownerCandidates?.name.orEmpty()
                    uiState =
                        uiState.copy(
                            ownerCandidates = null,
                            info = uiState.info.copy(name = name, address = address),
                        )
                }

                override fun dismissOwnerPick() {
                    dismissCount.incrementAndGet()
                    uiState = uiState.copy(ownerCandidates = null)
                }
            }

        EmergencyE2eHarness.withComposeHost(
            content = {
                EditInfoScreen(
                    state = uiState,
                    actions = actions,
                    onPickContact = {},
                    onPickOwner = {},
                )
            },
        ) { device, _ ->
            EmergencyE2eHarness.waitText(device, "Address for $CANDIDATE_NAME")
            EmergencyE2eHarness.waitText(device, ADDR_PRIMARY)
            EmergencyE2eHarness.waitText(device, ADDR_SECONDARY)

            EmergencyE2eHarness.clickText(device, "Cancel")
            EmergencyE2eHarness.waitGoneText(device, "Address for $CANDIDATE_NAME")

            assertEquals(1, dismissCount.get())
            assertTrue("cancel must not confirm an address", confirmed.isEmpty())
            assertEquals("", uiState.info.name)
            assertEquals("", uiState.info.address)
            EmergencyE2eHarness.findOrScrollToToken(device, "Fills your name and address")
        }
    }

    @Test
    fun ownerAddressDialog_confirmSavesChosenAddressAndRendersOwner() {
        var uiState by mutableStateOf(
            EmergencyUiState(
                loading = false,
                hasContactsAccess = true,
                ownerCandidates =
                    OwnerPickCandidates(
                        name = CANDIDATE_NAME,
                        addresses = listOf(ADDR_PRIMARY, ADDR_SECONDARY),
                    ),
            ),
        )
        val confirmed = mutableListOf<String>()

        val actions =
            object : EmergencyActions {
                override fun confirmOwnerAddress(address: String) {
                    confirmed += address
                    val name = uiState.ownerCandidates?.name.orEmpty()
                    uiState =
                        uiState.copy(
                            ownerCandidates = null,
                            info = uiState.info.copy(name = name, address = address),
                        )
                }

                override fun dismissOwnerPick() {
                    uiState = uiState.copy(ownerCandidates = null)
                }
            }

        EmergencyE2eHarness.withComposeHost(
            content = {
                EditInfoScreen(
                    state = uiState,
                    actions = actions,
                    onPickContact = {},
                    onPickOwner = {},
                )
            },
        ) { device, _ ->
            EmergencyE2eHarness.waitText(device, "Address for $CANDIDATE_NAME")
            EmergencyE2eHarness.clickText(device, ADDR_SECONDARY)
            EmergencyE2eHarness.waitGoneText(device, "Address for $CANDIDATE_NAME")

            assertEquals(listOf(ADDR_SECONDARY), confirmed)
            assertEquals(CANDIDATE_NAME, uiState.info.name)
            assertEquals(ADDR_SECONDARY, uiState.info.address)
            EmergencyE2eHarness.findOrScrollToToken(device, CANDIDATE_NAME)
            EmergencyE2eHarness.findOrScrollToToken(device, ADDR_SECONDARY)
            EmergencyE2eHarness.findOrScrollToToken(device, "Choose your contact")
        }
    }

    // --- Inline error rows (EditErrorRow) & recovery ---

    @Test
    fun editErrorRows_ownerAndContactFailures_displayAndDismissIndividually() {
        var uiState by mutableStateOf(
            EmergencyUiState(
                loading = false,
                hasContactsAccess = true,
                ownerPickFailed = true,
                addFailed = true,
            ),
        )
        val ownerClearCount = AtomicInteger(0)
        val addClearCount = AtomicInteger(0)

        val actions =
            object : EmergencyActions {
                override fun clearOwnerPickFailed() {
                    ownerClearCount.incrementAndGet()
                    uiState = uiState.copy(ownerPickFailed = false)
                }

                override fun clearAddFailed() {
                    addClearCount.incrementAndGet()
                    uiState = uiState.copy(addFailed = false)
                }
            }

        EmergencyE2eHarness.withComposeHost(
            content = {
                EditInfoScreen(
                    state = uiState,
                    actions = actions,
                    onPickContact = {},
                    onPickOwner = {},
                )
            },
        ) { device, _ ->
            EmergencyE2eHarness.findOrScrollToToken(device, "Couldn't read contact")
            EmergencyE2eHarness.clickToken(device, "Couldn't read contact")
            EmergencyE2eHarness.waitGoneToken(device, "Couldn't read contact")
            assertEquals(1, ownerClearCount.get())
            assertEquals(0, addClearCount.get())

            // Contact error remains until dismissed independently.
            EmergencyE2eHarness.findOrScrollToToken(device, "Couldn't add contact")
            EmergencyE2eHarness.clickToken(device, "Couldn't add contact")
            EmergencyE2eHarness.waitGoneToken(device, "Couldn't add contact")
            assertEquals(1, addClearCount.get())

            // Editor stays cleanly interactive after error recovery.
            EmergencyE2eHarness.findOrScrollToToken(device, "Add contact")
        }
    }

    // --- EditInfoScreen contacts permission, loading, removal & Health Connect branches ---

    @Test
    fun editInfoScreen_contactsPermissionLoadingAndMultiContactRemoval() {
        val contactA = sampleContact()
        val contactB =
            EmergencyContact(
                phoneUri = "content://com.android.contacts/data/2".toUri(),
                displayName = "Jordan Lee",
                phoneNumber = "(555) 010-9999",
                phoneType = "Home",
            )
        var uiState by mutableStateOf(
            EmergencyUiState(
                loading = false,
                hasContactsAccess = false,
            ),
        )
        val pickClicks = AtomicInteger(0)
        val removedUris = mutableListOf<Uri>()

        val actions =
            object : EmergencyActions {
                override fun removeContact(phoneUri: Uri) {
                    removedUris += phoneUri
                    uiState =
                        uiState.copy(
                            info =
                                uiState.info.copy(
                                    contacts = uiState.info.contacts.filterNot { it.phoneUri == phoneUri },
                                ),
                        )
                }
            }

        EmergencyE2eHarness.withComposeHost(
            content = {
                EditInfoScreen(
                    state = uiState,
                    actions = actions,
                    onPickContact = { pickClicks.incrementAndGet() },
                    onPickOwner = {},
                )
            },
        ) { device, _ ->
            // Stage 1: No READ_CONTACTS grant -> honest permission prompt.
            EmergencyE2eHarness.findOrScrollToToken(device, "Allow contacts access")
            EmergencyE2eHarness.findOrScrollToToken(device, "Needed to pick emergency contacts")
            EmergencyE2eHarness.assertAbsentToken(device, "Add contact")
            EmergencyE2eHarness.clickToken(device, "Allow contacts access")
            assertEquals(1, pickClicks.get())

            // Stage 2: Contacts granted + loading -> disabled loading placeholder.
            EmergencyE2eHarness.instrumentation().runOnMainSync {
                uiState = EmergencyUiState(loading = true, hasContactsAccess = true)
            }
            EmergencyE2eHarness.findOrScrollToToken(device, "Loading contacts…")
            EmergencyE2eHarness.assertAbsentToken(device, "Add contact")

            // Stage 3: Loaded with two contacts -> remove one, verify second stays, remove second.
            EmergencyE2eHarness.instrumentation().runOnMainSync {
                uiState =
                    EmergencyUiState(
                        loading = false,
                        hasContactsAccess = true,
                        info = EmergencyInfo(contacts = listOf(contactA, contactB)),
                    )
            }
            EmergencyE2eHarness.findOrScrollToToken(device, "Alex Rivera")
            EmergencyE2eHarness.findOrScrollToToken(device, "Jordan Lee")
            EmergencyE2eHarness.clickDesc(device, "Remove Alex Rivera")
            EmergencyE2eHarness.waitGoneDesc(device, "Remove Alex Rivera")
            EmergencyE2eHarness.findOrScrollToToken(device, "Jordan Lee")
            assertEquals(listOf(contactA.phoneUri), removedUris)

            EmergencyE2eHarness.clickDesc(device, "Remove Jordan Lee")
            EmergencyE2eHarness.waitGoneDesc(device, "Remove Jordan Lee")
            assertEquals(listOf(contactA.phoneUri, contactB.phoneUri), removedUris)
            EmergencyE2eHarness.findOrScrollToToken(device, "Add contact")
        }
    }

    @Test
    fun editInfoScreen_healthConnectStates_unavailableUngrantedAndGranted() {
        var uiState by mutableStateOf(
            EmergencyUiState(
                loading = false,
                hasContactsAccess = true,
                health = HealthConnectMedicalState(available = false, granted = false),
            ),
        )
        val connectClicks = AtomicInteger(0)

        EmergencyE2eHarness.withComposeHost(
            content = {
                EditInfoScreen(
                    state = uiState,
                    actions = EmergencyActions.Noop,
                    onPickContact = {},
                    onPickOwner = {},
                    onConnectHealth = { connectClicks.incrementAndGet() },
                )
            },
        ) { device, _ ->
            // Unavailable: row hidden cleanly.
            EmergencyE2eHarness.findOrScrollToText(device, "Medical info")
            EmergencyE2eHarness.assertAbsentToken(device, "Import from Health Connect")
            EmergencyE2eHarness.assertAbsentToken(device, "Connected to Health Connect")

            // Available but ungranted: clickable import row.
            EmergencyE2eHarness.instrumentation().runOnMainSync {
                uiState = uiState.copy(health = HealthConnectMedicalState(available = true, granted = false))
            }
            EmergencyE2eHarness.findOrScrollToToken(device, "Import from Health Connect")
            EmergencyE2eHarness.findOrScrollToToken(device, "Allergies, conditions, and medications")
            EmergencyE2eHarness.clickToken(device, "Import from Health Connect")
            assertEquals(1, connectClicks.get())

            // Available and granted: connected status row.
            EmergencyE2eHarness.instrumentation().runOnMainSync {
                uiState = uiState.copy(health = HealthConnectMedicalState(available = true, granted = true))
            }
            EmergencyE2eHarness.findOrScrollToToken(device, "Connected to Health Connect")
            EmergencyE2eHarness.assertAbsentToken(device, "Import from Health Connect")
        }
    }

    // --- Populated ViewInfoScreen (owner + multiple contacts + Health Connect + edge cases) ---

    @Test
    fun viewInfoScreen_populatedOwnerMultipleContactsAndHealthConnect_rendersAllGroups() {
        val secondContact =
            EmergencyContact(
                phoneUri = "content://com.android.contacts/data/2".toUri(),
                displayName = "Jordan Lee",
                phoneNumber = "(555) 010-9999",
                phoneType = "Home",
            )
        val populatedState =
            EmergencyUiState(
                loading = false,
                info =
                    EmergencyInfo(
                        name = "Jamie Owner",
                        address = "123 Maple St",
                        bloodType = "o+",
                        organDonor = ORGAN_DONOR_YES,
                        contacts = listOf(sampleContact(), secondContact),
                    ),
                health = sampleHealthConnect(),
            )

        EmergencyE2eHarness.withComposeHost(
            content = { ViewInfoScreen(state = populatedState) },
        ) { device, _ ->
            EmergencyE2eHarness.assertAbsentText(device, "No emergency info")

            EmergencyE2eHarness.findOrScrollToText(device, "Owner")
            EmergencyE2eHarness.findOrScrollToToken(device, "Jamie Owner")
            EmergencyE2eHarness.findOrScrollToToken(device, "123 Maple St")
            EmergencyE2eHarness.findOrScrollToToken(device, "Address")
            EmergencyE2eHarness.findOrScrollToToken(device, "O+")
            EmergencyE2eHarness.findOrScrollToToken(device, "Blood type")
            EmergencyE2eHarness.findOrScrollToToken(device, "Yes")
            EmergencyE2eHarness.findOrScrollToToken(device, "Organ donor")

            EmergencyE2eHarness.findOrScrollToText(device, "Emergency contact 1")
            EmergencyE2eHarness.findOrScrollToToken(device, "Alex Rivera")
            EmergencyE2eHarness.findOrScrollToToken(device, "Mobile · (555) 010-2030")

            EmergencyE2eHarness.findOrScrollToText(device, "Emergency contact 2")
            EmergencyE2eHarness.findOrScrollToToken(device, "Jordan Lee")
            EmergencyE2eHarness.findOrScrollToToken(device, "Home · (555) 010-9999")

            EmergencyE2eHarness.findOrScrollToText(device, "Allergies")
            EmergencyE2eHarness.findOrScrollToToken(device, "Penicillin")
            EmergencyE2eHarness.findOrScrollToToken(device, "Anaphylaxis · Severe")
            EmergencyE2eHarness.findOrScrollToToken(device, "Peanuts")
            EmergencyE2eHarness.findOrScrollToToken(device, "Hives · Severe")
            EmergencyE2eHarness.findOrScrollToToken(device, "Pollen")
            EmergencyE2eHarness.findOrScrollToToken(device, "Mild")

            EmergencyE2eHarness.findOrScrollToText(device, "Conditions")
            EmergencyE2eHarness.findOrScrollToToken(device, "Asthma")
            EmergencyE2eHarness.findOrScrollToToken(device, "Hypertension")

            EmergencyE2eHarness.findOrScrollToText(device, "Medications")
            EmergencyE2eHarness.findOrScrollToToken(device, "Salbutamol 100mcg inhaler")
            EmergencyE2eHarness.findOrScrollToToken(device, "Lisinopril 10mg")
        }
    }

    @Test
    fun viewInfoScreen_singleContactBlankNameOrganDonorNoAndUnresolvedEmpty() {
        val numberOnlyContact =
            EmergencyContact(
                phoneUri = "content://com.android.contacts/data/3".toUri(),
                displayName = "",
                phoneNumber = "(555) 019-1234",
                phoneType = "Work",
            )
        val unresolvedPreUnlockContact =
            EmergencyContact(
                phoneUri = "content://com.android.contacts/data/4".toUri(),
                displayName = "",
                phoneNumber = "",
                phoneType = "",
            )
        var uiState by mutableStateOf(
            EmergencyUiState(
                loading = false,
                info =
                    EmergencyInfo(
                        organDonor = ORGAN_DONOR_NO,
                        contacts = listOf(numberOnlyContact),
                    ),
            ),
        )

        EmergencyE2eHarness.withComposeHost(
            content = { ViewInfoScreen(state = uiState) },
        ) { device, _ ->
            EmergencyE2eHarness.findOrScrollToText(device, "Owner")
            EmergencyE2eHarness.findOrScrollToToken(device, "No")
            EmergencyE2eHarness.findOrScrollToToken(device, "Organ donor")
            // Single contact uses singular heading without trailing index.
            EmergencyE2eHarness.findOrScrollToText(device, "Emergency contact")
            EmergencyE2eHarness.assertAbsentText(device, "Emergency contact 1")
            EmergencyE2eHarness.findOrScrollToToken(device, "(555) 019-1234")
            EmergencyE2eHarness.findOrScrollToToken(device, "Work")

            // Unresolved blank contacts + unknown donor hide empty sections and show empty state.
            EmergencyE2eHarness.instrumentation().runOnMainSync {
                uiState =
                    EmergencyUiState(
                        loading = false,
                        info =
                            EmergencyInfo(
                                organDonor = "unknown",
                                contacts = listOf(unresolvedPreUnlockContact),
                            ),
                    )
            }
            EmergencyE2eHarness.waitText(device, "No emergency info")
            EmergencyE2eHarness.assertAbsentText(device, "Owner")
            EmergencyE2eHarness.assertAbsentText(device, "Emergency contact")
        }
    }

    private companion object {
        const val CANDIDATE_NAME = "Sam Rivera"
        const val ADDR_PRIMARY = "100 Oak Ave, Springfield"
        const val ADDR_SECONDARY = "200 Pine Rd, Shelbyville"
    }
}
