package com.vayunmathur.email.sync

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.email.MainActivity
import com.vayunmathur.email.Route
import com.vayunmathur.email.data.EmailAccount
import com.vayunmathur.email.data.EmailDatabase
import com.vayunmathur.email.data.EmailMessage
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.WearEmailStore
import com.vayunmathur.email.data.plainTextBody
import com.vayunmathur.email.platform.BootReceiver
import com.vayunmathur.email.platform.IntentState
import com.vayunmathur.email.platform.WearOpenTarget
import com.vayunmathur.email.platform.parseWearOpenId
import com.vayunmathur.email.ui.WearMessageContent
import com.vayunmathur.email.ui.splitWearBodyParagraphs
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.library.wearlink.email.WearEmailMessage
import com.vayunmathur.library.wearlink.email.WearEmailOp
import com.vayunmathur.library.wearlink.email.WearEmailOpKind
import com.vayunmathur.library.wearlink.email.WearEmailProtocol
import com.vayunmathur.library.wearlink.email.WearEmailSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WearEmailStoreAndSyncTest {
    companion object {
        private const val T0 = 1_700_000_000_000L
    }

    @get:Rule val composeRule = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var tempDir: File
    private var db: EmailDatabase? = null

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("wear-email-test").toFile()
        IntentState.navigationRoute = null
    }

    @AfterTest
    fun tearDown() {
        IntentState.navigationRoute = null
        db?.let {
            com.vayunmathur.library.util.databases.remove(EmailDatabase::class)
            resetRepositorySingleton()
            it.close()
        }
        db = null
        tempDir.deleteRecursively()
    }

    private fun resetRepositorySingleton() {
        val field = EmailRepository::class.java.getDeclaredField("instance")
        field.isAccessible = true
        field.set(null, null)
    }

    private fun sampleWearMsg(
        uid: Long,
        isRead: Boolean = false,
        body: String = "Body $uid",
    ): WearEmailMessage =
        WearEmailMessage(
            id = "me@x.com|INBOX|$uid",
            accountEmail = "me@x.com",
            folderName = "INBOX",
            uid = uid,
            sender = "Sender $uid",
            subject = "Subject $uid",
            dateMillis = T0 + uid * 1_000L,
            isRead = isRead,
            body = body,
        )

    private fun newStore(
        clock: AtomicLong = AtomicLong(T0),
        onSnapshotApplied: () -> Unit = {},
        onPendingChanged: () -> Unit = {},
    ): WearEmailStore =
        WearEmailStore(
            snapshotFile = File(tempDir, "snapshot.json"),
            pendingFile = File(tempDir, "pending.json"),
            nowMillis = { clock.get() },
            ioDispatcher = Dispatchers.IO,
            onSnapshotApplied = onSnapshotApplied,
            onPendingChanged = onPendingChanged,
        )

    // ---- Bug 4: WearEmailStore monotonic snapshots, pruning, atomic persistence & thread safety ----

    @Test
    fun `store rejects older snapshot by generatedAtMillis`() {
        runBlocking {
            val store = newStore()
            val newer = WearEmailSnapshot(generatedAtMillis = T0 + 2_000L, messages = listOf(sampleWearMsg(2)))
            val older = WearEmailSnapshot(generatedAtMillis = T0 + 1_000L, messages = listOf(sampleWearMsg(1)))

            assertTrue(store.setSnapshot(newer))
            assertFalse(store.setSnapshot(older))
            assertEquals(T0 + 2_000L, store.appliedGeneratedAtMillis)
            assertEquals(listOf("me@x.com|INBOX|2"), store.messages.value.map { it.id })
            store.awaitPersisted()
        }
    }

    @Test
    fun `store prunes pending op when absent from a newer snapshot so ops never wedge`() {
        runBlocking {
            val clock = AtomicLong(T0 + 5_000L)
            val store = newStore(clock = clock)
            val msg1 = sampleWearMsg(1, isRead = false)
            val msg2 = sampleWearMsg(2, isRead = false)
            assertTrue(store.setSnapshot(WearEmailSnapshot(T0 + 1_000L, listOf(msg1, msg2))))

            // Mark msg1 read at T0 + 5_000L.
            store.markRead(msg1, read = true)
            assertEquals(1, store.pendingOps.value.size)
            assertEquals(T0 + 5_000L, store.pendingOps.value.single().createdAtMillis)
            assertTrue(store.messages.value.first { it.id == msg1.id }.isRead)

            // Snapshot at T0 + 4_000L (older than op.createdAtMillis, newer than lastSnapshot) missing msg1:
            // must NOT prune the op yet because the snapshot predates the op.
            assertTrue(store.setSnapshot(WearEmailSnapshot(T0 + 4_000L, listOf(msg2))))
            assertEquals(1, store.pendingOps.value.size)

            // Newer snapshot at T0 + 6_000L (> op.createdAtMillis) where msg1 has left the 30-message inbox:
            // pending op MUST be pruned instead of wedging forever.
            assertTrue(store.setSnapshot(WearEmailSnapshot(T0 + 6_000L, listOf(msg2))))
            assertTrue(store.pendingOps.value.isEmpty())
            store.awaitPersisted()
        }
    }

    @Test
    fun `store prunes reflected and expired pending ops and persists atomically`() {
        runBlocking {
            val clock = AtomicLong(T0)
            val store = newStore(clock = clock)
            val msg1 = sampleWearMsg(1, isRead = false)
            val msg2 = sampleWearMsg(2, isRead = false)
            store.setSnapshot(WearEmailSnapshot(T0, listOf(msg1, msg2)))

            store.markRead(msg1, read = true)
            store.markRead(msg2, read = true)
            assertEquals(2, store.pendingOps.value.size)

            // Advance past TTL and reflect msg1; msg2 stays unread in snapshot but has expired.
            clock.set(T0 + WearEmailStore.PENDING_OP_TTL_MS + 1L)
            store.setSnapshot(
                WearEmailSnapshot(
                    T0 + 10_000L,
                    listOf(msg1.copy(isRead = true), msg2.copy(isRead = false)),
                ),
            )
            assertTrue(store.pendingOps.value.isEmpty())
            store.awaitPersisted()

            // Verify atomic persistence left valid JSON and no leftover .tmp files.
            val tmpFiles = tempDir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
            assertTrue(tmpFiles.isEmpty())
            val reloaded = newStore(clock = clock)
            assertEquals(T0 + 10_000L, reloaded.appliedGeneratedAtMillis)
            assertEquals(2, reloaded.messages.value.size)
            assertTrue(reloaded.pendingOps.value.isEmpty())
        }
    }

    @Test
    fun `store handles concurrent setSnapshot and markRead mutations without racing`() {
        runBlocking {
            val clock = AtomicLong(T0)
            val store = newStore(clock = clock)
            val msg = sampleWearMsg(1, isRead = false)
            store.setSnapshot(WearEmailSnapshot(T0, listOf(msg)))

            val pool = Executors.newFixedThreadPool(4)
            val latch = CountDownLatch(4)
            val failures = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
            repeat(4) { worker ->
                pool.execute {
                    try {
                        for (i in 1..25) {
                            val ts = clock.addAndGet(10L)
                            if (worker % 2 == 0) {
                                store.setSnapshot(WearEmailSnapshot(ts, listOf(msg.copy(isRead = i % 2 == 0))))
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
        // Must return immediately without crashing or starting phone sync on a watch.
        ConduitSyncTriggerReceiver().onReceive(context, intent)
    }

    // ---- Bug 3: parseWearOpenId + MainActivity EXTRA_ENTITY_ID routing ----

    @Test
    fun `parseWearOpenId parses valid ids and rejects malformed ones`() {
        assertEquals(
            WearOpenTarget("me@x.com", "INBOX", 42L),
            parseWearOpenId("me@x.com|INBOX|42"),
        )
        assertEquals(
            WearOpenTarget("me@x.com", "Work|Urgent", 99L),
            parseWearOpenId("me@x.com|Work|Urgent|99"),
        )
        assertNull(parseWearOpenId(""))
        assertNull(parseWearOpenId("me@x.com|INBOX|notanumber"))
        assertNull(parseWearOpenId("|INBOX|42"))
        assertNull(parseWearOpenId("me@x.com||42"))
        assertNull(parseWearOpenId("onlyonepart"))
    }

    @Test
    fun `MainActivity routes wear_open_id to resolved threadId from Room`() {
        runBlocking {
            try {
                WorkManager.initialize(context, Configuration.Builder().build())
            } catch (_: IllegalStateException) {
            }
            val database =
                Room.inMemoryDatabaseBuilder(context, EmailDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            db = database
            resetRepositorySingleton()
            com.vayunmathur.library.util.databases[EmailDatabase::class] = database
            database.accountDao().insertAccount(EmailAccount(email = "me@x.com"))
            database.messageDao().insertMessages(
                listOf(
                    EmailMessage(
                        accountEmail = "me@x.com",
                        folderName = "INBOX",
                        id = 77L,
                        threadId = "thr-77",
                        subject = "Hello",
                        from = "ada@x.com",
                        date = "Wed, 9 Dec 2026 10:00:00 +0000",
                        dateMillis = T0,
                        body = "Body",
                    ),
                ),
            )

            val intent =
                Intent(context, MainActivity::class.java).apply {
                    putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, "me@x.com|INBOX|77")
                }
            val controller = Robolectric.buildActivity(MainActivity::class.java, intent)
            controller.create()
            val resolved =
                withTimeoutOrNull(5_000L) {
                    while (IntentState.navigationRoute == null) delay(20)
                    IntentState.navigationRoute
                }
            assertEquals(Route.MessageThread("me@x.com", "thr-77"), resolved)
            controller.destroy()
        }
    }

    // ---- Bug 5: WearLinkBridge shouldRequestSync ----

    @Test
    fun `WearLinkBridge requests sync when store is empty or stale`() {
        assertTrue(WearLinkBridge.shouldRequestSync(messageCount = 0, appliedGeneratedAtMillis = T0, nowMillis = T0))
        assertTrue(WearLinkBridge.shouldRequestSync(messageCount = 5, appliedGeneratedAtMillis = 0L, nowMillis = T0))
        assertTrue(
            WearLinkBridge.shouldRequestSync(
                messageCount = 5,
                appliedGeneratedAtMillis = T0,
                nowMillis = T0 + WearLinkBridge.SNAPSHOT_STALE_MS,
            ),
        )
        assertFalse(
            WearLinkBridge.shouldRequestSync(
                messageCount = 5,
                appliedGeneratedAtMillis = T0,
                nowMillis = T0 + WearLinkBridge.SNAPSHOT_STALE_MS - 1L,
            ),
        )
    }

    // ---- Bug 6: BootReceiver watch guard ----

    @Test
    fun `BootReceiver is a no-op on watch form factor`() {
        Shadows.shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        val prefs = context.getSharedPreferences(BootReceiver.PREFS, android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertFalse(prefs.getBoolean(BootReceiver.KEY_PENDING, false))
    }

    // ---- Bug 7: Manifest theme, taskAffinity, launchMode ----

    @Test
    fun `WearMainActivity manifest declares Material theme, empty taskAffinity, and singleTask`() {
        val manifest = locateModuleFile("email/src/main/AndroidManifest.xml").readText()
        val wearBlock =
            manifest
                .split("<activity")
                .firstOrNull { it.contains(".ui.WearMainActivity") }
        assertNotNull(wearBlock)
        assertTrue(wearBlock.contains("""android:theme="@android:style/Theme.Material.NoActionBar""""))
        assertTrue(wearBlock.contains("""android:taskAffinity="""""))
        assertTrue(wearBlock.contains("""android:launchMode="singleTask""""))
    }

    // ---- Bug 8: Snoozed/blocked filter, plainTextBody trimming, paragraph splitting, unavailable string ----

    @Test
    fun `filterWearInboxMessages excludes snoozed and blocked senders`() {
        val rows =
            listOf(
                EmailMessage("a@x", "INBOX", 1L, subject = "Normal", from = "Alice <alice@ok.com>", date = "", dateMillis = T0),
                EmailMessage(
                    "a@x",
                    "INBOX",
                    2L,
                    subject = "Snoozed",
                    from = "Bob <bob@ok.com>",
                    date = "",
                    dateMillis = T0,
                    snoozedUntil = T0 + 60_000L,
                ),
                EmailMessage(
                    "a@x",
                    "INBOX",
                    3L,
                    subject = "Resurfaced",
                    from = "Carol <carol@ok.com>",
                    date = "",
                    dateMillis = T0,
                    snoozedUntil = T0 - 1L,
                ),
                EmailMessage("a@x", "INBOX", 4L, subject = "Spam", from = "Spammer <SPAM@evil.com>", date = "", dateMillis = T0),
            )
        val filtered = filterWearInboxMessages(rows, blockedAddresses = setOf("spam@evil.com"), nowMillis = T0)
        assertEquals(listOf(1L, 3L), filtered.map { it.id })
    }

    @Test
    fun `plainTextBody trims leading blank lines and collapses excessive blank runs`() {
        val plainMsg =
            EmailMessage(
                accountEmail = "a@x",
                folderName = "INBOX",
                id = 1L,
                subject = "Sub",
                from = "a@b.com",
                date = "",
                body = "\n\n\r\n   First paragraph\n\n\n\nSecond paragraph\n\n  ",
                isHtml = false,
            )
        assertEquals("First paragraph\n\nSecond paragraph", plainMsg.plainTextBody())

        val htmlMsg =
            EmailMessage(
                accountEmail = "a@x",
                folderName = "INBOX",
                id = 2L,
                subject = "Sub",
                from = "a@b.com",
                date = "",
                body = "<div><br><br><p>Hello</p><p>World</p></div>",
                isHtml = true,
            )
        val htmlPlain = htmlMsg.plainTextBody()!!
        assertTrue(htmlPlain.startsWith("Hello"), "Expected leading blank lines trimmed, got: '$htmlPlain'")
        assertTrue(htmlPlain.contains("World"), htmlPlain)
    }

    @Test
    fun `splitWearBodyParagraphs splits multi-paragraph and long bodies cleanly`() {
        assertEquals(emptyList(), splitWearBodyParagraphs("   \n\n  "))
        assertEquals(listOf("Para one", "Para two"), splitWearBodyParagraphs("\n\nPara one\n\n\nPara two\n"))
        val longLine = List(60) { "word$it" }.joinToString(" ")
        val chunks = splitWearBodyParagraphs(longLine)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.all { it.length <= 280 })
    }

    @Test
    fun `WearMessageContent shows dedicated unavailable text when messages exist but selected is missing`() {
        composeRule.setContent {
            WearMessageContent(
                message = null,
                hasSyncedMessages = true,
                onToggleRead = { _, _ -> },
            )
        }
        composeRule.onNodeWithText("Message no longer available").assertExists()
    }

    @Test
    fun `WearMessageContent shows empty sync prompt when no messages are synced`() {
        composeRule.setContent {
            WearMessageContent(
                message = null,
                hasSyncedMessages = false,
                onToggleRead = { _, _ -> },
            )
        }
        composeRule.onNodeWithText("No mail synced yet. Open Email on your phone to sync this watch.").assertExists()
    }

    @Test
    fun `pending op JSON preserves createdAtMillis`() {
        val op = WearEmailOp(WearEmailOpKind.MARK_READ, "a|INBOX|5", "a", "INBOX", 5L, true, createdAtMillis = T0)
        val decoded = WearEmailProtocol.json.decodeFromString<WearEmailOp>(WearEmailProtocol.json.encodeToString(op))
        assertEquals(T0, decoded.createdAtMillis)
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
