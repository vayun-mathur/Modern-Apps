package com.vayunmathur.contacts.sync

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.ContactsContract
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.contacts.MainActivity
import com.vayunmathur.contacts.data.FakeProviderPass2Test
import com.vayunmathur.contacts.data.SimContactsDataSource
import com.vayunmathur.contacts.data.SimProviderPass2Test
import com.vayunmathur.contacts.platform.PackageUtils
import com.vayunmathur.contacts.platform.WearDeviceCapabilities
import com.vayunmathur.contacts.ui.WearContactDetailScreen
import com.vayunmathur.contacts.ui.actionPrimaryLabel
import com.vayunmathur.contacts.ui.actionSecondaryLabel
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.library.wearlink.contacts.WearAction
import com.vayunmathur.library.wearlink.contacts.WearActionOption
import com.vayunmathur.library.wearlink.contacts.WearContact
import com.vayunmathur.library.wearlink.contacts.WearContactPlatforms
import com.vayunmathur.library.wearlink.contacts.WearContactsProtocol
import com.vayunmathur.library.wearlink.contacts.WearHandoffRequest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
class WearContactsFixesTest {

    @get:Rule
    val rule = createComposeRule()

    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    private fun actCtx(): Activity =
        Robolectric.buildActivity(Activity::class.java).setup().get()

    private fun nextStarted(): Intent? = Shadows.shadowOf(app).nextStartedActivity

    @Test
    fun wearContactsSyncGetReturnsSingletonAndMonotonicGenerations() {
        val first = WearContactsSync.get(app)
        val second = WearContactsSync.get(app)
        assertSame(first, second)

        val sync = WearContactsSync(app, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val g1 = sync.nextGeneration(FIXED_NOW_MS)
        val g2 = sync.nextGeneration(FIXED_NOW_MS)
        val g3 = sync.nextGeneration(FIXED_NOW_MS - 5_000L)
        assertEquals(FIXED_NOW_MS, g1)
        assertEquals(FIXED_NOW_MS + 1L, g2)
        assertEquals(FIXED_NOW_MS + 2L, g3)
    }

    @Test
    fun handoffRejectsStaleTimestampAndProtectsMessengerPrivacy() {
        val ctx = actCtx()
        val sync = WearContactsSync(ctx, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

        // Stale handoff (> 60s old) is dropped without starting any activity.
        val stale = WearHandoffRequest(
            kind = WearHandoffRequest.KIND_CALL,
            value = "+14155550102",
            platform = WearContactsProtocol.PLATFORM_SIM,
            contactId = 7L,
            requestedAtMillis = FIXED_NOW_MS - WearHandoffRequest.MAX_AGE_MS - 1_000L,
        )
        assertFalse(sync.handleHandoffRequest(stale, nowMillis = FIXED_NOW_MS))
        assertNull(nextStarted())

        // Signal message fallback without provider row MUST stay scoped to Signal, never system SMS.
        val signalMsg = WearHandoffRequest(
            kind = WearHandoffRequest.KIND_MESSAGE,
            value = "+14155550102",
            platform = WearContactsProtocol.PLATFORM_SIGNAL,
            contactId = 999L,
            requestedAtMillis = FIXED_NOW_MS - 5_000L,
        )
        assertTrue(sync.handleHandoffRequest(signalMsg, nowMillis = FIXED_NOW_MS))
        val signalIntent = assertNotNull(nextStarted())
        assertEquals(PackageUtils.SIGNAL_PACKAGE, signalIntent.`package`)

        // WhatsApp message fallback without provider row uses wa.me, never system smsto:.
        val waMsg = signalMsg.copy(platform = WearContactsProtocol.PLATFORM_WHATSAPP)
        assertTrue(sync.handleHandoffRequest(waMsg, nowMillis = FIXED_NOW_MS))
        val waIntent = assertNotNull(nextStarted())
        assertEquals("https://wa.me/14155550102", waIntent.data.toString())

        // Telegram message fallback without digits fails cleanly without redirecting to system SMS.
        val tgNoDigits = signalMsg.copy(
            platform = WearContactsProtocol.PLATFORM_TELEGRAM,
            value = "no-digits",
        )
        assertTrue(sync.handleHandoffRequest(tgNoDigits, nowMillis = FIXED_NOW_MS))
        assertNull(nextStarted())
    }

    @Test
    fun handoffHandlesVideoAndSimCallSafely() {
        val ctx = actCtx()
        val sync = WearContactsSync(ctx, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

        // Video handoff without provider row must NEVER fall back to voice ACTION_DIAL.
        val videoNoRow = WearHandoffRequest(
            kind = WearHandoffRequest.KIND_VIDEO,
            value = "+14155550102",
            platform = WearContactsProtocol.PLATFORM_WHATSAPP,
            contactId = 999L,
            requestedAtMillis = FIXED_NOW_MS - 1_000L,
        )
        assertTrue(sync.handleHandoffRequest(videoNoRow, nowMillis = FIXED_NOW_MS))
        assertNull(nextStarted())

        // Meet video handoff percent-encodes '#' in tel: URI.
        val meetVideo = WearHandoffRequest(
            kind = WearHandoffRequest.KIND_VIDEO,
            value = "*67#123",
            platform = WearContactsProtocol.PLATFORM_MEET,
            contactId = 0L,
            requestedAtMillis = FIXED_NOW_MS,
        )
        assertTrue(sync.handleHandoffRequest(meetVideo, nowMillis = FIXED_NOW_MS))
        val meetIntent = assertNotNull(nextStarted())
        assertEquals(PackageUtils.GOOGLE_MEET_PACKAGE, meetIntent.`package`)
        assertNull(meetIntent.data?.fragment)
        assertTrue(meetIntent.data.toString().contains("%23"), meetIntent.data.toString())

        // SIM call uses placeCall() (TelecomManager when CALL_PHONE granted, dialer fallback otherwise).
        val simCall = WearHandoffRequest(
            kind = WearHandoffRequest.KIND_CALL,
            value = "+14155550102",
            platform = WearContactsProtocol.PLATFORM_SIM,
            contactId = 0L,
            requestedAtMillis = FIXED_NOW_MS,
        )
        assertTrue(sync.handleHandoffRequest(simCall, nowMillis = FIXED_NOW_MS))
        val dialIntent = assertNotNull(nextStarted())
        assertEquals(Intent.ACTION_DIAL, dialIntent.action)
    }

    @Test
    fun deleteContactByIdDeletesSimContactByNegativeSyntheticId() {
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            FakeProviderPass2Test.FakeContactsProvider(),
        )
        ShadowContentResolver.registerProviderInternal("icc", SimProviderPass2Test.FakeIccProvider())
        val simContacts = SimContactsDataSource.listSimContacts(app)
        assertTrue(simContacts.isNotEmpty())
        val target = simContacts.first()
        val syntheticId = SimContactsDataSource.syntheticIdFor(target)
        assertTrue(syntheticId < 0L)

        assertTrue(deleteContactById(app, syntheticId))
        assertFalse(deleteContactById(app, 0L))
        assertFalse(deleteContactById(app, -999_999_999_999L))
    }

    @Test
    fun publishWearContactsPublishesEmptySnapshotAndPostDedupeCount() = runBlocking {
        val sync = WearContactsSync(app, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        sync.publishWearContacts(emptyList())
        // Wait briefly for IO dispatch to update lastManifest.
        var manifest = sync.lastManifest.value
        var attempts = 0
        while (manifest == null && attempts < 50) {
            kotlinx.coroutines.delay(10)
            manifest = sync.lastManifest.value
            attempts++
        }
        assertNotNull(manifest)
        assertEquals(0, manifest.totalContacts)
        assertEquals(0, manifest.includedContacts)
        assertEquals(1, manifest.chunkCount)
        assertFalse(manifest.truncated)
    }

    @Test
    fun conduitSyncTriggerReceiverIgnoresBroadcastOnWatchFormFactor() {
        Shadows.shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        val receiver = ConduitSyncTriggerReceiver()
        val intent = Intent(ConduitSync.ACTION).putExtra(
            ConduitSync.EXTRA_APP_ID,
            ConduitSyncTriggerHandler.APP_ID,
        )
        // Must return immediately without calling goAsync() (which would fail without PendingResult).
        receiver.onReceive(app, intent)
    }

    @Test
    fun wearContactDetailScreenGatesOfflineAndPlacesCancelBeforeConfirmDelete() {
        val contact = WearContact(
            id = 42L,
            name = "Ada Lovelace",
            phones = listOf("+14155550100"),
            platforms = WearContactPlatforms(
                call = listOf("signal", "whatsapp", "sim"),
                message = listOf("telegram", "sim"),
            ),
        )
        // Offline: Open on phone and Delete contact must not be exposed.
        rule.setContent {
            MaterialTheme {
                WearContactDetailScreen(
                    contact = contact,
                    capabilities = WearDeviceCapabilities(phoneReachable = false),
                )
            }
        }
        rule.onNodeWithText("Open on phone").assertDoesNotExist()
        rule.onNodeWithText("Delete contact").assertDoesNotExist()
        rule.onNodeWithText("Phone offline", substring = true).assertExists()

        // Distinct labels keep platforms identifiable on narrow round screens.
        assertEquals("Message", actionPrimaryLabel(WearActionOption(WearAction.MESSAGE_VIA_PHONE, "signal")))
        assertEquals("Signal · phone", actionSecondaryLabel(WearActionOption(WearAction.MESSAGE_VIA_PHONE, "signal")))
        assertEquals("WhatsApp · phone", actionSecondaryLabel(WearActionOption(WearAction.MESSAGE_VIA_PHONE, "whatsapp")))
        assertEquals("Telegram · phone", actionSecondaryLabel(WearActionOption(WearAction.MESSAGE_VIA_PHONE, "telegram")))
        assertEquals("Meet", actionSecondaryLabel(WearActionOption(WearAction.VIDEO_ON_WATCH, "meet")))
    }

    @Test
    fun wearContactDetailScreenConfirmDeleteRendersCancelBeforeConfirmDelete() {
        val contact = WearContact(id = 42L, name = "Ada")
        rule.setContent {
            MaterialTheme {
                WearContactDetailScreen(
                    contact = contact,
                    capabilities = WearDeviceCapabilities(phoneReachable = true),
                )
            }
        }
        rule.onNodeWithText("Open on phone").assertExists()
        rule.onNodeWithText("Delete contact").performClick()

        val cancelBounds = rule.onNodeWithText("Cancel").getBoundsInRoot()
        val confirmBounds = rule.onNodeWithText("Confirm delete").getBoundsInRoot()
        assertTrue(
            cancelBounds.top < confirmBounds.top,
            "Cancel ($cancelBounds) must appear before red Confirm delete ($confirmBounds)",
        )
    }

    @Test
    fun mainActivityHandlesOpenOnPhoneEntityIdDeepLink() {
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
        )
        val intent = Intent(app, MainActivity::class.java).apply {
            putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, "42")
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(controller.get().isFinishing)
        assertEquals(com.vayunmathur.contacts.Route.ContactDetail(42L), controller.get().externalRoute.value)

        // Warm deep link via onNewIntent also routes negative SIM synthetic ids.
        val simIntent = Intent(app, MainActivity::class.java).apply {
            putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, "-1000000123")
        }
        controller.newIntent(simIntent)
        assertEquals(
            com.vayunmathur.contacts.Route.ContactDetail(-1_000_000_123L),
            controller.get().externalRoute.value,
        )
        controller.pause().stop().destroy()
    }

    @Test
    fun contactsManifestHasCapabilityQueriesAndWearActivityConfiguration() {
        val manifestFile = locateContactsManifest()
        val manifest = manifestFile.readText()
        assertTrue(manifest.contains("android.intent.action.DIAL"))
        assertTrue(manifest.contains("""android:scheme="tel""""))
        assertTrue(manifest.contains("android.intent.action.SENDTO"))
        assertTrue(manifest.contains("""android:scheme="smsto""""))
        assertTrue(manifest.contains("""android:scheme="mailto""""))
        assertTrue(manifest.contains("""android:name="com.google.android.wearable.standalone""""))
        assertTrue(
            manifest.contains(
                "com.google.android.wearable.standalone\"\n            android:value=\"false\"",
            ),
            "com.google.android.wearable.standalone must be false",
        )
        val wearBlock = manifest.substringAfter("""android:name=".ui.WearMainActivity"""")
            .substringBefore("/>")
        assertTrue(wearBlock.contains("""android:theme="@android:style/Theme.Material.NoActionBar""""))
        assertTrue(wearBlock.contains("""android:taskAffinity="""""))
        assertTrue(wearBlock.contains("""android:launchMode="singleTask""""))
    }

    private fun locateContactsManifest(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            val candidate = File(dir, "contacts/src/main/AndroidManifest.xml")
            if (candidate.isFile) return candidate
            val local = File(dir, "src/main/AndroidManifest.xml")
            if (local.isFile && dir.name == "contacts") return local
            dir = dir.parentFile ?: error("contacts/src/main/AndroidManifest.xml not found")
        }
    }

    companion object {
        private const val FIXED_NOW_MS = 1_700_000_000_000L
    }
}
