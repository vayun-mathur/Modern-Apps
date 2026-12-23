package com.vayunmathur.communicate.ui

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.FakeContactsProvider
import com.vayunmathur.communicate.data.FakeContactsState
import com.vayunmathur.communicate.data.FakeMmsProvider
import com.vayunmathur.communicate.data.FakeMmsSmsProvider
import com.vayunmathur.communicate.data.FakeSmsProvider
import com.vayunmathur.communicate.data.FakeTelephonyState
import com.vayunmathur.communicate.data.ResolvedContact
import com.vayunmathur.communicate.data.findContactLookupUri
import com.vayunmathur.communicate.data.isDialablePhoneAddress
import com.vayunmathur.communicate.data.resolveContact
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowRoleManager

/**
 * Unit and Compose tests for opening a contact from the conversation header via
 * standard generic Android contacts intents (`ACTION_VIEW` on the contact lookup URI,
 * `SHOW_OR_CREATE_CONTACT` fallback for unsaved dialable numbers, no package pinned).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ContactOpenIntentTest {

    @get:Rule val rule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val context: Context get() = app

    @BeforeTest
    fun setUp() {
        FakeTelephonyState.reset()
        FakeContactsState.reset()
        Robolectric.setupContentProvider(FakeSmsProvider::class.java, "sms")
        Robolectric.setupContentProvider(FakeMmsProvider::class.java, "mms")
        Robolectric.setupContentProvider(FakeMmsSmsProvider::class.java, "mms-sms")
        Robolectric.setupContentProvider(FakeContactsProvider::class.java, ContactsContract.AUTHORITY)
        shadowOf(app).grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_PHONE_STATE,
        )
        val shadowRoles = Shadow.extract<ShadowRoleManager>(app.getSystemService(RoleManager::class.java))
        shadowRoles.addHeldRole(RoleManager.ROLE_SMS)
        shadowRoles.addAvailableRole(RoleManager.ROLE_SMS)
        // Drain any leftover started activity from earlier setup.
        while (shadowOf(app).nextStartedActivity != null) Unit
    }

    @AfterTest
    fun tearDown() {
        val shadowRoles = Shadow.extract<ShadowRoleManager>(app.getSystemService(RoleManager::class.java))
        shadowRoles.removeHeldRole(RoleManager.ROLE_SMS)
        FakeContactsState.reset()
        FakeTelephonyState.reset()
    }

    // -- Intent construction & safe launching --

    @Test
    fun `viewContactIntent builds generic ACTION_VIEW intent with lookup URI and no package`() {
        val lookupUri = ContactsContract.Contacts.getLookupUri(42L, "0r42-abc")
        val intent = ContactIntents.viewContactIntent(lookupUri)

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(lookupUri, intent.data)
        assertNull(intent.`package`)
        assertNull(intent.component)
    }

    @Test
    fun `showOrCreateContactIntent builds generic intent for dialable numbers and rejects service ids`() {
        val intent = ContactIntents.showOrCreateContactIntent(" +14155550102 ")
        assertNotNull(intent)
        assertEquals(ContactsContract.Intents.SHOW_OR_CREATE_CONTACT, intent.action)
        assertEquals(Uri.fromParts("tel", "+14155550102", null), intent.data)
        assertNull(intent.`package`)
        assertNull(intent.component)

        assertNull(ContactIntents.showOrCreateContactIntent(""))
        assertNull(ContactIntents.showOrCreateContactIntent("   "))
        assertNull(ContactIntents.showOrCreateContactIntent("alice@s.whatsapp.net"))
        assertNull(ContactIntents.showOrCreateContactIntent("7c1d9b4e-aaaa-bbbb-cccc-ddddeeeeffff"))
        assertNull(ContactIntents.showOrCreateContactIntent("service-no-digits"))
    }

    @Test
    fun `openContact launches generic ACTION_VIEW when lookup URI is present`() {
        val lookupUri = ContactsContract.Contacts.getLookupUri(7L, "0r7-xyz")

        val launched = ContactIntents.openContact(
            context = context,
            lookupUri = lookupUri,
            fallbackNumber = "+14155550102",
        )

        assertTrue(launched)
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(lookupUri, started.data)
        assertNull(started.`package`)
        assertNull(started.component)
    }

    @Test
    fun `openContact falls back to generic SHOW_OR_CREATE_CONTACT when lookup URI is null`() {
        val launched = ContactIntents.openContact(
            context = context,
            lookupUri = null,
            fallbackNumber = "+14155550199",
        )

        assertTrue(launched)
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(ContactsContract.Intents.SHOW_OR_CREATE_CONTACT, started.action)
        assertEquals(Uri.fromParts("tel", "+14155550199", null), started.data)
        assertNull(started.`package`)
        assertNull(started.component)
    }

    @Test
    fun `openContact returns false without launching for missing lookup URI and non-dialable address`() {
        assertFalse(ContactIntents.openContact(context, lookupUri = null, fallbackNumber = null))
        assertFalse(ContactIntents.openContact(context, lookupUri = null, fallbackNumber = ""))
        assertFalse(
            ContactIntents.openContact(
                context,
                lookupUri = null,
                fallbackNumber = "7c1d9b4e-aaaa-bbbb-cccc-ddddeeeeffff",
            ),
        )
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `openContact catches ActivityNotFoundException and SecurityException without crashing`() {
        val lookupUri = ContactsContract.Contacts.getLookupUri(9L, "0r9-k")
        val noHandlerContext = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent?) {
                throw ActivityNotFoundException("No contacts app")
            }
        }
        val deniedContext = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent?) {
                throw SecurityException("Denied")
            }
        }

        assertFalse(ContactIntents.openContact(noHandlerContext, lookupUri))
        assertFalse(ContactIntents.openContact(deniedContext, lookupUri))
    }

    // -- Contact resolution --

    @Test
    fun `resolveContact and findContactLookupUri resolve lookup URI handle misses and respect permission`() {
        FakeContactsState.lookupRows = listOf(
            mapOf(
                ContactsContract.PhoneLookup.DISPLAY_NAME_PRIMARY to "Alice",
                ContactsContract.PhoneLookup.CONTACT_ID to 42L,
                ContactsContract.PhoneLookup.LOOKUP_KEY to "0r42-abc",
            ),
        )
        val expectedUri = ContactsContract.Contacts.getLookupUri(42L, "0r42-abc")

        val resolved = CommunicateRepository.resolveContact(context, "+14155550102")
        assertEquals("Alice", resolved.displayName)
        assertEquals(expectedUri, resolved.lookupUri)
        assertFalse(resolved.isUnknownContact)
        assertEquals(expectedUri, CommunicateRepository.findContactLookupUri(context, "+14155550102"))

        // Partial row (name only, missing contact id / lookup key).
        FakeContactsState.lookupRows = listOf(
            mapOf(ContactsContract.PhoneLookup.DISPLAY_NAME_PRIMARY to "Alice"),
        )
        val partial = CommunicateRepository.resolveContact(context, "+14155550102")
        assertEquals("Alice", partial.displayName)
        assertNull(partial.lookupUri)
        assertFalse(partial.isUnknownContact)

        // Unknown dialable number.
        FakeContactsState.lookupRows = emptyList()
        val missing = CommunicateRepository.resolveContact(context, "+14155550199")
        assertNull(missing.displayName)
        assertNull(missing.lookupUri)
        assertTrue(missing.isUnknownContact)

        // Non-dialable service ids never trigger unknown-contact or lookup URI.
        assertFalse(isDialablePhoneAddress("alice@s.whatsapp.net"))
        assertFalse(isDialablePhoneAddress("7c1d9b4e-aaaa-bbbb-cccc-ddddeeeeffff"))
        assertEquals(ResolvedContact.EMPTY, CommunicateRepository.resolveContact(context, "alice@s.whatsapp.net"))

        // Denied READ_CONTACTS returns EMPTY.
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        FakeContactsState.lookupRows = listOf(
            mapOf(
                ContactsContract.PhoneLookup.DISPLAY_NAME_PRIMARY to "Alice",
                ContactsContract.PhoneLookup.CONTACT_ID to 42L,
                ContactsContract.PhoneLookup.LOOKUP_KEY to "0r42-abc",
            ),
        )
        assertEquals(ResolvedContact.EMPTY, CommunicateRepository.resolveContact(context, "+14155550102"))
        assertNull(CommunicateRepository.findContactLookupUri(context, "+14155550102"))
    }

    // -- ConversationTitle Compose tests --

    @Test
    fun `tapping one-to-one ConversationTitle invokes onOpenContact`() {
        var clicks = 0
        rule.setContent {
            ConversationTitle(
                threadId = 1L,
                isGroup = false,
                groupTitle = null,
                title = "Alice",
                groupSubtitle = null,
                address = "+14155550102",
                line = CommunicateLine.Sim,
                onOpenContact = { clicks++ },
            )
        }

        rule.onNodeWithText("Alice").assertIsDisplayed().assert(hasClickAction()).performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun `group ConversationTitle is not clickable even if callback is provided`() {
        var clicks = 0
        rule.setContent {
            ConversationTitle(
                threadId = 2L,
                isGroup = true,
                groupTitle = "Weekend plans",
                title = "ignored",
                groupSubtitle = "Alice, Bob",
                address = "+14155550102",
                line = CommunicateLine.Sim,
                onOpenContact = { clicks++ },
            )
        }

        rule.onNodeWithText("Weekend plans").assertIsDisplayed()
        assertTrue(rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText("Weekend plans").performClick()
        assertEquals(0, clicks)
    }

    @Test
    fun `ConversationTitle without callback exposes no click action`() {
        rule.setContent {
            ConversationTitle(
                threadId = 3L,
                isGroup = false,
                groupTitle = null,
                title = "7c1d9b4e-aaaa-bbbb-cccc-ddddeeeeffff",
                groupSubtitle = null,
                address = "7c1d9b4e-aaaa-bbbb-cccc-ddddeeeeffff",
                line = CommunicateLine.Signal,
                onOpenContact = null,
            )
        }

        assertTrue(rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().isEmpty())
    }

    // -- ConversationScreen end-to-end tests --

    @Test
    fun `tapping saved contact name in ConversationScreen opens generic ACTION_VIEW lookup URI`() {
        val expectedUri = ContactsContract.Contacts.getLookupUri(42L, "0r42-abc")
        FakeContactsState.lookupRows = listOf(
            mapOf(
                ContactsContract.PhoneLookup.DISPLAY_NAME_PRIMARY to "Alice",
                ContactsContract.PhoneLookup.CONTACT_ID to 42L,
                ContactsContract.PhoneLookup.LOOKUP_KEY to "0r42-abc",
            ),
        )

        rule.setContent {
            ConversationScreen(
                threadId = 10L,
                address = "+14155550102",
                line = CommunicateLine.Sim,
                remoteId = null,
                onBack = {},
            )
        }

        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Alice").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Alice").performClick()
        rule.waitUntil(5_000) { shadowOf(app).peekNextStartedActivity() != null }

        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(expectedUri, started.data)
        assertNull(started.`package`)
        assertNull(started.component)
    }

    @Test
    fun `tapping unsaved phone number in ConversationScreen falls back to generic SHOW_OR_CREATE_CONTACT`() {
        FakeContactsState.lookupRows = emptyList()

        rule.setContent {
            ConversationScreen(
                threadId = 11L,
                address = "+14155550199",
                line = CommunicateLine.Sim,
                remoteId = null,
                onBack = {},
            )
        }

        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("+14155550199").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("+14155550199").performClick()
        rule.waitUntil(5_000) { shadowOf(app).peekNextStartedActivity() != null }

        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(ContactsContract.Intents.SHOW_OR_CREATE_CONTACT, started.action)
        assertEquals(Uri.fromParts("tel", "+14155550199", null), started.data)
        assertNull(started.`package`)
        assertNull(started.component)
    }

    @Test
    fun `tapping group title in ConversationScreen does not launch any contact intent`() {
        FakeContactsState.lookupRows = listOf(
            mapOf(
                ContactsContract.PhoneLookup.DISPLAY_NAME_PRIMARY to "Alice",
                ContactsContract.PhoneLookup.CONTACT_ID to 42L,
                ContactsContract.PhoneLookup.LOOKUP_KEY to "0r42-abc",
            ),
        )

        rule.setContent {
            ConversationScreen(
                threadId = 12L,
                address = "+14155550102",
                line = CommunicateLine.Sim,
                remoteId = null,
                isGroup = true,
                participants = listOf("+14155550102", "+14155550103"),
                groupTitle = "Weekend plans",
                onBack = {},
            )
        }

        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Weekend plans").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Weekend plans").performClick()
        rule.waitForIdle()

        assertNull(shadowOf(app).nextStartedActivity)
    }
}
