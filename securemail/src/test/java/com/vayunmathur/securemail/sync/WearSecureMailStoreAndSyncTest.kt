package com.vayunmathur.securemail.sync

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.runtime.MutableState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.library.wearlink.securemail.WearSecureMailProtocol
import com.vayunmathur.library.wearlink.securemail.WearSecureMailSnapshot
import com.vayunmathur.library.wearlink.securemail.WearSecureMessage
import com.vayunmathur.library.wearlink.securemail.buildWearSecureMailSnapshot
import com.vayunmathur.securemail.MainActivity
import com.vayunmathur.securemail.Navigation
import com.vayunmathur.securemail.Route
import com.vayunmathur.securemail.data.MailConfig
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.StoredMessage
import com.vayunmathur.securemail.data.StoredMessagePreview
import com.vayunmathur.securemail.data.WearSecureMailStore
import com.vayunmathur.securemail.platform.BootReceiver
import com.vayunmathur.securemail.platform.FakeMailStore
import com.vayunmathur.securemail.platform.IntentState
import com.vayunmathur.securemail.platform.MailUiState
import com.vayunmathur.securemail.platform.MailViewModel
import com.vayunmathur.securemail.ui.ShadowIdentities
import com.vayunmathur.securemail.ui.WearInboxListContent
import com.vayunmathur.securemail.ui.WearMessageContent
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowIdentities::class])
class WearSecureMailStoreAndSyncTest {
    companion object {
        private const val T0 = 1_700_000_000_000L
    }

    @get:Rule val composeRule = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() {
        FakeAndroidKeyStore.install()
        tempDir = Files.createTempDirectory("wear-securemail-test").toFile()
        IntentState.navigationRoute = null
    }

    @AfterTest
    fun tearDown() {
        IntentState.navigationRoute = null
        tempDir.deleteRecursively()
    }

    private fun newStore(
        clock: AtomicLong = AtomicLong(T0),
        onSnapshotApplied: () -> Unit = {},
        onPendingChanged: () -> Unit = {},
    ): WearSecureMailStore =
        WearSecureMailStore(
            snapshotFile = File(tempDir, "snapshot.json"),
            pendingFile = File(tempDir, "pending.json"),
            nowMillis = { clock.get() },
            ioDispatcher = Dispatchers.IO,
            onSnapshotApplied = onSnapshotApplied,
            onPendingChanged = onPendingChanged,
        )

    // ---- Bug 1 [CRITICAL]: PGP encrypted sender MUST NEVER leave the phone ----

    @Test
    fun `toWearSecureMessage redacts sender for PGP encrypted messages and keeps sender for unencrypted`() {
        val encryptedPreview =
            StoredMessagePreview(
                id = "enc-1",
                from = "whistleblower@secret.org",
                toJson = "me@maemail.org",
                dateMillis = T0 + 1_000L,
                messageId = "enc-1",
                unencrypted = false,
                isRead = false,
                folder = MailFolder.INBOX,
                hasDecryptedBody = true,
            )
        val plainPreview =
            StoredMessagePreview(
                id = "plain-1",
                from = "newsletter@public.org",
                toJson = "me@maemail.org",
                dateMillis = T0,
                messageId = "plain-1",
                unencrypted = true,
                isRead = true,
                folder = MailFolder.INBOX,
                hasDecryptedBody = false,
            )

        val wearEnc = encryptedPreview.toWearSecureMessage()
        val wearPlain = plainPreview.toWearSecureMessage()
        assertEquals("", wearEnc.sender)
        assertFalse(wearEnc.unencrypted)
        assertEquals("newsletter@public.org", wearPlain.sender)
        assertTrue(wearPlain.unencrypted)

        val snap = buildWearSecureMailSnapshot(listOf(wearEnc, wearPlain), T0 + 2_000L)
        val wireJson = WearSecureMailProtocol.json.encodeToString(snap)
        assertFalse(wireJson.contains("whistleblower@secret.org"))
        assertTrue(wireJson.contains("newsletter@public.org"))
    }

    @Test
    fun `WearInboxListContent falls back to encrypted sender label when sender is blank`() {
        val encryptedMsg =
            WearSecureMessage(
                id = "enc-1",
                sender = "",
                dateMillis = T0,
                isRead = false,
                folder = "INBOX",
                hasDecryptedBody = true,
                unencrypted = false,
            )
        composeRule.setContent {
            WearInboxListContent(messages = listOf(encryptedMsg), pendingCount = 0, onOpenMessage = {})
        }
        composeRule.onNodeWithText("(encrypted sender)").assertExists()
    }

    @Test
    fun `WearMessageContent falls back to encrypted sender label when sender is blank`() {
        val encryptedMsg =
            WearSecureMessage(
                id = "enc-1",
                sender = "",
                dateMillis = T0,
                isRead = false,
                folder = "INBOX",
                hasDecryptedBody = true,
                unencrypted = false,
            )
        composeRule.setContent {
            WearMessageContent(message = encryptedMsg, onToggleRead = { _, _ -> })
        }
        composeRule.onNodeWithText("(encrypted sender)").assertExists()
    }

    @Test
    fun `WearMessageContent shows unavailable message when snapshot exists but message is gone`() {
        composeRule.setContent {
            WearMessageContent(
                message = null,
                hasSyncedMessages = true,
                onToggleRead = { _, _ -> },
            )
        }
        composeRule.onNodeWithText("Message no longer available").assertExists()
    }

    // ---- Bug 2: ConduitSyncTriggerHandler / Receiver watch guard ----

    @Test
    fun `conduit sync trigger handler and receiver reject watch form factor`() {
        var invoked = false
        assertFalse(
            ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, ConduitSyncTriggerHandler.APP_ID, isWatch = true) {
                invoked = true
            },
        )
        assertFalse(invoked)

        Shadows.shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        val intent =
            Intent(ConduitSync.ACTION).putExtra(ConduitSync.EXTRA_APP_ID, ConduitSyncTriggerHandler.APP_ID)
        ConduitSyncTriggerReceiver().onReceive(context, intent)
    }

    // ---- Bug 3: MainActivity EXTRA_ENTITY_ID + Navigation lock screen gate ----

    @Test
    fun `MainActivity queues Route Reader for wear_open_id`() {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, "msg-42")
            }
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent)
        controller.create()
        assertEquals(Route.Reader("msg-42"), IntentState.navigationRoute)
        controller.destroy()
    }

    @Test
    fun `Navigation never bypasses Route Lock for queued Reader route and opens Reader after unlock`() {
        val store = FakeMailStore()
        val config = MailConfig(context)
        runBlocking {
            config.setIdentity("me@maemail.org", "pub", "AA")
            store.messages.upsert(
                StoredMessage(
                    id = "r1",
                    from = "ada@example.org",
                    toJson = "me@maemail.org",
                    dateMillis = T0,
                    messageId = "r1",
                    blobBase64 = "",
                    decryptedBody = "Top secret body",
                    decryptedSubject = "Locked subject",
                    folder = MailFolder.INBOX,
                ),
            )
        }
        try {
            val viewModel = MailViewModel(context, store)
            val stateDelegateField = MailViewModel::class.java.getDeclaredField("state\$delegate")
            stateDelegateField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val stateDelegate = stateDelegateField.get(viewModel) as MutableState<MailUiState>
            stateDelegate.value = MailUiState(onboarded = true, locked = true)

            var consumed = false
            composeRule.setContent {
                Navigation(
                    viewModel = viewModel,
                    initialRoute = Route.Reader("r1"),
                    onConsumeInitialRoute = { consumed = true },
                )
            }
            composeRule.waitForIdle()
            // While locked, Lock screen MUST remain displayed and Reader MUST NOT be opened or consumed.
            composeRule.onNodeWithText("SecureMail locked").assertExists()
            assertFalse(consumed)

            // Unlock -> Reader route opens and is consumed.
            composeRule.runOnUiThread {
                stateDelegate.value = MailUiState(onboarded = true, locked = false)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Locked subject").assertExists()
            assertTrue(consumed)
        } finally {
            runBlocking { config.clear() }
        }
    }

    // ---- Bug 4: WearSecureMailStore monotonic snapshots, pruning, atomic persistence & thread safety ----

    @Test
    fun `store rejects older snapshots and prunes absent or expired pending ops`() {
        runBlocking {
            val clock = AtomicLong(T0 + 5_000L)
            val store = newStore(clock = clock)
            val m1 = WearSecureMessage("m1", "", T0 + 1_000L, isRead = false)
            val m2 = WearSecureMessage("m2", "", T0 + 2_000L, isRead = false)

            assertTrue(store.setSnapshot(WearSecureMailSnapshot(T0 + 2_000L, listOf(m1, m2))))
            assertFalse(store.setSnapshot(WearSecureMailSnapshot(T0 + 1_000L, listOf(m1))))
            assertEquals(T0 + 2_000L, store.appliedGeneratedAtMillis)

            store.markRead(m1, read = true)
            assertEquals(1, store.pendingOps.value.size)

            // Snapshot at T0 + 4_000L (<= op.createdAtMillis = T0 + 5_000L) missing m1 keeps op pending.
            assertTrue(store.setSnapshot(WearSecureMailSnapshot(T0 + 4_000L, listOf(m2))))
            assertEquals(1, store.pendingOps.value.size)

            // Newer snapshot at T0 + 6_000L (> op.createdAtMillis) missing m1 prunes op.
            assertTrue(store.setSnapshot(WearSecureMailSnapshot(T0 + 6_000L, listOf(m2))))
            assertTrue(store.pendingOps.value.isEmpty())

            // Test TTL expiry.
            store.markRead(m2, read = true)
            assertEquals(1, store.pendingOps.value.size)
            clock.set(T0 + 5_000L + WearSecureMailStore.PENDING_OP_TTL_MS + 1L)
            assertTrue(store.setSnapshot(WearSecureMailSnapshot(T0 + 7_000L, listOf(m2.copy(isRead = false)))))
            assertTrue(store.pendingOps.value.isEmpty())

            store.awaitPersisted()
            assertTrue(tempDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
            val reloaded = newStore(clock = clock)
            assertEquals(T0 + 7_000L, reloaded.appliedGeneratedAtMillis)
            assertTrue(reloaded.pendingOps.value.isEmpty())
        }
    }

    @Test
    fun `store handles concurrent setSnapshot and markRead mutations safely`() {
        runBlocking {
            val clock = AtomicLong(T0)
            val store = newStore(clock = clock)
            val msg = WearSecureMessage("m1", "", T0, isRead = false)
            store.setSnapshot(WearSecureMailSnapshot(T0, listOf(msg)))

            val pool = Executors.newFixedThreadPool(4)
            val latch = CountDownLatch(4)
            val failures = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
            repeat(4) { worker ->
                pool.execute {
                    try {
                        for (i in 1..25) {
                            val ts = clock.addAndGet(10L)
                            if (worker % 2 == 0) {
                                store.setSnapshot(WearSecureMailSnapshot(ts, listOf(msg.copy(isRead = i % 2 == 0))))
                            } else {
                                store.markRead(msg, i % 2 == 1)
                            }
                        }
                    } catch (t: Throwable) {
                        failures.add(t)
                    } finally {
                        latch.countDown()
                    }
                }
            }
            latch.await()
            pool.shutdown()
            store.awaitPersisted()
            assertTrue(failures.isEmpty(), "Unexpected concurrent errors: $failures")
            assertEquals(1, store.messages.value.size)
        }
    }

    // ---- Bug 5: WearLinkBridge shouldRequestSync ----

    @Test
    fun `WearLinkBridge requests sync when store is empty or stale`() {
        assertTrue(WearLinkBridge.shouldRequestSync(messageCount = 0, appliedGeneratedAtMillis = T0, nowMillis = T0))
        assertTrue(WearLinkBridge.shouldRequestSync(messageCount = 3, appliedGeneratedAtMillis = 0L, nowMillis = T0))
        assertTrue(
            WearLinkBridge.shouldRequestSync(
                messageCount = 3,
                appliedGeneratedAtMillis = T0,
                nowMillis = T0 + WearLinkBridge.SNAPSHOT_STALE_MS,
            ),
        )
        assertFalse(
            WearLinkBridge.shouldRequestSync(
                messageCount = 3,
                appliedGeneratedAtMillis = T0,
                nowMillis = T0 + WearLinkBridge.SNAPSHOT_STALE_MS - 1L,
            ),
        )
    }

    // ---- Bug 6: BootReceiver watch guard ----

    @Test
    fun `BootReceiver is a no-op on watch form factor`() {
        Shadows.shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(null, Shadows.shadowOf(context).nextStartedService)
    }

    // ---- Bug 7: Manifest theme, taskAffinity, launchMode ----

    @Test
    fun `WearMainActivity manifest declares Material theme, empty taskAffinity, and singleTask`() {
        val manifest = locateModuleFile("securemail/src/main/AndroidManifest.xml").readText()
        val wearBlock =
            manifest
                .split("<activity")
                .firstOrNull { it.contains(".ui.WearMainActivity") }
        assertNotNull(wearBlock)
        assertTrue(wearBlock.contains("""android:theme="@android:style/Theme.Material.NoActionBar""""))
        assertTrue(wearBlock.contains("""android:taskAffinity="""""))
        assertTrue(wearBlock.contains("""android:launchMode="singleTask""""))
    }

    private fun locateModuleFile(relativePath: String): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            val candidate = File(dir, relativePath)
            if (candidate.isFile) return candidate
            dir = dir.parentFile ?: error("Could not locate $relativePath")
        }
    }
}
