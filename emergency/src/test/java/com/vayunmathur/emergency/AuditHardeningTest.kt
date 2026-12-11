package com.vayunmathur.emergency

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.UserManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.emergency.data.AllergyCriticality
import com.vayunmathur.emergency.data.EmergencyContact
import com.vayunmathur.emergency.data.EmergencyInfo
import com.vayunmathur.emergency.data.EmergencyKeys
import com.vayunmathur.emergency.data.EmergencyPrefs
import com.vayunmathur.emergency.data.ImportedAllergy
import com.vayunmathur.emergency.data.ImportedCondition
import com.vayunmathur.emergency.data.ImportedMedication
import com.vayunmathur.emergency.intents.EmergencyIntents
import com.vayunmathur.emergency.notifications.SosActionReceiver
import com.vayunmathur.emergency.platform.ContactReader
import com.vayunmathur.emergency.platform.EmergencyUiState
import com.vayunmathur.emergency.platform.EmergencyViewModel
import com.vayunmathur.emergency.platform.GestureProvider
import com.vayunmathur.emergency.platform.OwnerIdentity
import com.vayunmathur.emergency.platform.OwnerIdentityReader
import com.vayunmathur.emergency.platform.OwnerPickCandidates
import com.vayunmathur.emergency.platform.SosUiState
import com.vayunmathur.emergency.platform.sampleContact
import com.vayunmathur.emergency.platform.sampleHealthConnect
import com.vayunmathur.emergency.ui.EditInfoScreen
import com.vayunmathur.emergency.ui.OwnerAddressDialog
import com.vayunmathur.emergency.ui.RecordingEmergencyActions
import com.vayunmathur.emergency.ui.RecordingSosActions
import com.vayunmathur.emergency.ui.SosScreen
import com.vayunmathur.emergency.ui.ViewInfoScreen
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp")
class AuditHardeningTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        val field =
            com.vayunmathur.emergency.data.EmergencyRepository::class.java
                .getDeclaredField("instance")
                .apply { isAccessible = true }
        field.set(null, null)
    }

    @Test
    fun `lock screen strictly forces read-only view route for edit actions`() {
        val editEmergency = Intent(MainActivity.ACTION_EDIT_EMERGENCY_INFO)
        val editMedical = Intent(MainActivity.ACTION_EDIT_MEDICAL_INFO)
        assertEquals(Route.EditInfo, EmergencyIntents.resolveMainRoute(editEmergency, isDeviceLocked = false))
        assertEquals(Route.EditInfo, EmergencyIntents.resolveMainRoute(editMedical, isDeviceLocked = false))
        assertEquals(Route.ViewInfo, EmergencyIntents.resolveMainRoute(editEmergency, isDeviceLocked = true))
        assertEquals(Route.ViewInfo, EmergencyIntents.resolveMainRoute(editMedical, isDeviceLocked = true))
        assertEquals(Route.ViewInfo, MainActivity.routeFor(editEmergency, isDeviceLocked = true))
    }

    @Test
    fun `locked device prevents MainActivity from opening edit route`() {
        val userManager = ctx.getSystemService(UserManager::class.java)
        Shadows.shadowOf(userManager).setUserUnlocked(false)
        assertFalse(userManager.isUserUnlocked)
        val controller =
            Robolectric.buildActivity(
                MainActivity::class.java,
                Intent(MainActivity.ACTION_EDIT_EMERGENCY_INFO),
            )
        val activity =
            controller
                .create()
                .start()
                .resume()
                .visible()
                .get()
        ShadowLooper.idleMainLooper()
        assertNotNull(activity)
        controller.pause().stop().destroy()
        Shadows.shadowOf(userManager).setUserUnlocked(true)
    }

    @Test
    fun `navigation renders read-only view instead of editor when deviceLocked is true`() {
        val vm = EmergencyViewModel(ctx as Application)
        vm.setHasLoadedForTest(true)
        rule.setContent {
            Navigation(
                viewModel = vm,
                initialRoute = Route.EditInfo,
                deviceLocked = true,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Your identity").assertDoesNotExist()
    }

    @Test
    fun `emergency intents sanitize overrides bound durations and validate URIs`() {
        assertEquals("999", EmergencyIntents.sanitizeNumberOverride(" 999 "))
        assertEquals("+1 (555) 010-2030", EmergencyIntents.sanitizeNumberOverride("+1 (555) 010-2030"))
        assertNull(EmergencyIntents.sanitizeNumberOverride(null))
        assertNull(EmergencyIntents.sanitizeNumberOverride("   "))
        assertNull(EmergencyIntents.sanitizeNumberOverride("911\n123"))
        assertNull(EmergencyIntents.sanitizeNumberOverride("abc"))
        assertNull(EmergencyIntents.sanitizeNumberOverride("9".repeat(40)))
        assertNull(EmergencyIntents.sanitizeNumberOverride("---"))

        val hugeIntent = Intent().putExtra(EmergencyIntents.EXTRA_REMAINING_MS, Long.MAX_VALUE)
        assertEquals(
            EmergencyIntents.MAX_SOS_COUNTDOWN_MS,
            EmergencyIntents.parseSosRemainingMillis(hugeIntent, nowMillis = 1_000L),
        )
        val negIntent = Intent().putExtra(EmergencyIntents.EXTRA_REMAINING_MS, -42L)
        assertEquals(-1L, EmergencyIntents.parseSosRemainingMillis(negIntent, nowMillis = 1_000L))

        assertNull(EmergencyIntents.parseBinarySetting(null, GestureProvider.EXTRA_VALUE))
        assertNull(EmergencyIntents.parseBinarySetting(Bundle(), GestureProvider.EXTRA_VALUE))
        assertEquals(
            EmergencyIntents.SETTING_ON,
            EmergencyIntents.parseBinarySetting(
                Bundle().apply { putInt(GestureProvider.EXTRA_VALUE, 5) },
                GestureProvider.EXTRA_VALUE,
            ),
        )
        assertEquals(
            EmergencyIntents.SETTING_OFF,
            EmergencyIntents.parseBinarySetting(
                Bundle().apply { putInt(GestureProvider.EXTRA_VALUE, 0) },
                GestureProvider.EXTRA_VALUE,
            ),
        )

        assertTrue(EmergencyIntents.isValidContactsUri(Uri.parse("content://com.android.contacts/data/1")))
        assertFalse(EmergencyIntents.isValidContactsUri(Uri.parse("file:///etc/passwd")))
        assertFalse(EmergencyIntents.isValidContactsUri(Uri.parse("content://com.example.evil/data/1")))
        assertFalse(EmergencyIntents.isValidContactsUri(null))

        assertTrue(EmergencyIntents.isAllowedSosBroadcastAction(SosActionReceiver.ACTION_MAKE_CALL))
        assertTrue(EmergencyIntents.isAllowedSosBroadcastAction(SosActionReceiver.ACTION_CANCEL_COUNTDOWN))
        assertFalse(EmergencyIntents.isAllowedSosBroadcastAction("com.example.FAKE"))
    }

    @Test
    fun `contact and owner readers reject non-contacts URIs`() {
        val evil = Uri.parse("content://com.example.other/secret/1")
        assertNull(ContactReader(ctx.contentResolver, ctx.resources).read(evil))
        assertFalse(ContactReader(ctx.contentResolver, ctx.resources).isValid(evil))
        assertNull(OwnerIdentityReader(ctx).read(evil))
    }

    @Test
    fun `emergency prefs recovers from corrupt preference types with defaults`() {
        val prefs = EmergencyPrefs(ctx)
        prefs.infoPrefs
            .edit()
            .putInt(EmergencyKeys.NAME, 42)
            .putBoolean(EmergencyKeys.ADDRESS, true)
            .putFloat(EmergencyKeys.BLOOD_TYPE, 3.14f)
            .putLong(EmergencyKeys.ORGAN_DONOR, 99L)
            .putStringSet(EmergencyKeys.CONTACTS, setOf("legacy"))
            .commit()
        prefs.overridePrefs
            .edit()
            .putInt(EmergencyPrefs.EXTRA_CALL_NUMBER, 911)
            .commit()

        assertEquals("", prefs.readName())
        assertEquals("", prefs.readAddress())
        assertEquals("", prefs.readBloodType())
        assertEquals("", prefs.readOrganDonor())
        assertEquals("", prefs.readContactsRaw())
        assertNull(prefs.readNumberOverride())

        // Clean up for subsequent tests.
        prefs.infoPrefs
            .edit()
            .clear()
            .commit()
        prefs.overridePrefs
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `sensitive medical and PII models redact fields in toString`() {
        val info =
            EmergencyInfo(
                name = "Jordan Secret",
                address = "742 Evergreen Terrace",
                bloodType = "AB-",
                organDonor = "yes",
                contacts =
                    listOf(
                        EmergencyContact(
                            phoneUri = Uri.parse("content://com.android.contacts/data/1"),
                            displayName = "Casey Contact",
                            phoneNumber = "555-867-5309",
                            phoneType = "Mobile",
                        ),
                    ),
            )
        val allergy = ImportedAllergy("Penicillin", AllergyCriticality.High, "Anaphylaxis")
        val med = ImportedMedication("Lisinopril 10mg")
        val cond = ImportedCondition("Asthma")
        val owner = OwnerIdentity("Jordan Secret", listOf("742 Evergreen Terrace"))
        val candidates = OwnerPickCandidates("Jordan Secret", listOf("1 Main St", "2 Oak Ave"))
        val uiState = EmergencyUiState(info = info, health = sampleHealthConnect(), ownerCandidates = candidates)

        assertFalse(info.toString().contains("Jordan Secret"))
        assertFalse(info.toString().contains("Evergreen"))
        assertFalse(info.toString().contains("AB-"))
        assertFalse(
            info.contacts
                .first()
                .toString()
                .contains("555-867-5309"),
        )
        assertFalse(allergy.toString().contains("Penicillin"))
        assertFalse(allergy.toString().contains("Anaphylaxis"))
        assertFalse(med.toString().contains("Lisinopril"))
        assertFalse(cond.toString().contains("Asthma"))
        assertFalse(owner.toString().contains("Jordan Secret"))
        assertFalse(candidates.toString().contains("1 Main St"))
        assertFalse(uiState.toString().contains("Penicillin"))
    }

    @Test
    fun `view model restores pending owner address candidates from SavedStateHandle`() {
        val handle =
            SavedStateHandle(
                mapOf(
                    "owner_candidates_name" to "Sam Rivera",
                    "owner_candidates_addresses" to arrayListOf("1 Main St", "2 Oak Ave"),
                ),
            )
        val vm = EmergencyViewModel(ctx as Application, handle)
        val deadline = System.currentTimeMillis() + 5_000
        while (vm.state.value.ownerCandidates == null && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(20)
        }
        assertEquals(
            "Sam Rivera",
            vm.state.value.ownerCandidates
                ?.name,
        )
        assertEquals(
            listOf("1 Main St", "2 Oak Ave"),
            vm.state.value.ownerCandidates
                ?.addresses,
        )
        vm.dismissOwnerPick()
        assertNull(handle.get<String>("owner_candidates_name"))
    }

    @Test
    fun `expanded view info renders two-column layout with headings`() {
        val state =
            EmergencyUiState(
                loading = false,
                info =
                    EmergencyInfo(
                        name = "Sam Rivera",
                        address = "1 Main St",
                        bloodType = "O+",
                        organDonor = "yes",
                        contacts = listOf(sampleContact()),
                    ),
                health = sampleHealthConnect(),
            )
        rule.setContent { ViewInfoScreen(state = state) }
        rule.onNodeWithText("Owner").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("Allergies").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("Sam Rivera").assertIsDisplayed()
        rule.onNodeWithText("Penicillin").assertIsDisplayed()
        rule.onNodeWithText("Asthma").assertIsDisplayed()
    }

    @Test
    fun `expanded edit info has accessible remove description 48dp touch targets and live error region`() {
        val actions = RecordingEmergencyActions()
        val state =
            EmergencyUiState(
                loading = false,
                hasContactsAccess = true,
                addFailed = true,
                info = EmergencyInfo(name = "Sam Rivera", contacts = listOf(sampleContact())),
                health = sampleHealthConnect(),
            )
        rule.setContent {
            EditInfoScreen(
                state = state,
                actions = actions,
                onPickContact = {},
                onPickOwner = {},
            )
        }
        rule
            .onNodeWithContentDescription("Remove Alex Rivera")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(actions.calls.contains("remove"))
        rule
            .onNodeWithText("Couldn't add contact")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun `sos screen exposes heading live region and accessible 56dp cancel button`() {
        val actions = RecordingSosActions()
        rule.setContent {
            SosScreen(
                state =
                    SosUiState(
                        number = "911",
                        totalMillis = 5_000,
                        gestureEnabled = true,
                        loaded = true,
                    ),
                actions = actions,
            )
        }
        rule.onNodeWithText("Emergency SOS").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule
            .onNodeWithText("Calling 911 in", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule
            .onNodeWithContentDescription("Cancel emergency call to 911")
            .assertHeightIsAtLeast(56.dp)
            .performClick()
        assertEquals(listOf("cancel"), actions.calls)
    }

    @Test
    fun `owner address dialog exposes heading and 48dp rows`() {
        var picked: String? = null
        rule.setContent {
            OwnerAddressDialog(
                name = "Sam Rivera",
                addresses = listOf("1 Main St", "2 Oak Ave"),
                onConfirm = { picked = it },
                onDismiss = {},
            )
        }
        rule
            .onNodeWithText("Address for Sam Rivera")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("1 Main St").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("1 Main St", picked)
    }
}
