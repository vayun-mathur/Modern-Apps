package com.vayunmathur.email.platform

import android.app.Application
import android.content.Context
import android.os.Looper
import android.util.Base64
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.email.data.EmailAccount
import com.vayunmathur.email.data.EmailAccountDao
import com.vayunmathur.email.data.EmailDatabase
import com.vayunmathur.email.data.EmailMessage
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.library.util.databases
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Startup regression and single-pass loading tests for [EmailViewModel]:
 * - Degrades cleanly to empty lists and resolves `hasLoaded` when the Room
 *   database cannot be built (invalidated AndroidKeyStore passphrase, #939) or
 *   fails at collection time.
 * - Derives the initial account selection directly from the single reactive
 *   `getAccountsFlow()` emission without issuing a redundant `getAccounts()`
 *   query, while honoring restored `SavedStateHandle` selections (including
 *   `null` for Unified Inbox) and empty account lists.
 */
@RunWith(RobolectricTestRunner::class)
class EmailViewModelStartupTest {

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun poisonDatabasePassphrase() {
        FakeAndroidKeyStore.install()
        FakeAndroidKeyStore.clear()
        resetRepositorySingleton()
        databases.remove(EmailDatabase::class)

        // A valid passphrase first (key generated + ciphertext stored)...
        DatabaseHelper(context).storePassphrase("startup-test-passphrase")
        // ...then corrupt the stored ciphertext, as a device whose
        // AndroidKeyStore-rotated key makes decryption fail equivalently.
        val prefs = context.getSharedPreferences(SECURE_PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(PASSPHRASE_KEY, null)!!
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        bytes[0] = (bytes[0] + 1).toByte()
        prefs.edit()
            .putString(PASSPHRASE_KEY, Base64.encodeToString(bytes, Base64.NO_WRAP))
            .commit()
    }

    @AfterTest
    fun reset() {
        databases.remove(EmailDatabase::class)
        resetRepositorySingleton()
    }

    private fun resetRepositorySingleton() {
        val field = EmailRepository::class.java.getDeclaredField("instance")
        field.isAccessible = true
        field.set(null, null)
    }

    private fun openInMemoryDb(): EmailDatabase {
        val db = Room.inMemoryDatabaseBuilder(context, EmailDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        databases[EmailDatabase::class] = db
        return db
    }

    private fun awaitCondition(description: String, condition: () -> Boolean) {
        repeat(600) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue(condition(), "Timed out waiting for: $description")
    }

    private fun sampleMessage(accountEmail: String, uid: Long, subject: String) = EmailMessage(
        accountEmail = accountEmail,
        folderName = "INBOX",
        id = uid,
        subject = subject,
        from = "sender@example.com",
        date = "Wed Nov 27 14:30:00 PST 2024",
        dateMillis = FIXED_DATE_MILLIS + uid,
        threadId = "thread-$uid",
    )

    private class CountingAccountDao(
        private val delegate: EmailAccountDao,
        private val flowOverride: (() -> Flow<List<EmailAccount>>)? = null,
    ) : EmailAccountDao by delegate {
        val flowCalls = AtomicInteger(0)
        val oneShotCalls = AtomicInteger(0)

        override fun getAccountsFlow(): Flow<List<EmailAccount>> {
            flowCalls.incrementAndGet()
            return flowOverride?.invoke() ?: delegate.getAccountsFlow()
        }

        override suspend fun getAccounts(): List<EmailAccount> {
            oneShotCalls.incrementAndGet()
            return delegate.getAccounts()
        }
    }

    @Test
    fun `repository and view model survive a database that cannot be built`() {
        // Construction itself is the regression: both used to throw here.
        EmailRepository.get(context)
        val viewModel = EmailViewModel(context)
        try {
            // The gate-critical flows degrade to empty instead of crashing.
            assertTrue(viewModel.accounts.value.isEmpty())
            runBlocking {
                assertEquals(emptyList(), viewModel.outbox.first())
                assertEquals(emptyList(), viewModel.drafts.first())
                assertEquals(emptyList(), viewModel.blockedSenders.first())
                assertEquals(emptyList(), viewModel.accounts.first())
                assertEquals(emptyList(), viewModel.messages.first())
            }
            // The failure-empties count as loaded so the screens do not spin
            // forever behind a database that will never open on this device.
            awaitCondition("hasLoaded on unbuildable database") { viewModel.hasLoaded.value }
            assertTrue(viewModel.hasLoadedOutbox.value)
            assertTrue(viewModel.hasLoadedDrafts.value)
            assertTrue(viewModel.hasLoaded.value)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `view model still constructs against a working database`() {
        val db = openInMemoryDb()
        val viewModel = EmailViewModel(context)
        try {
            assertTrue(viewModel.accounts.value.isEmpty()) // no accounts yet
            runBlocking {
                assertEquals(emptyList(), EmailRepository.get(context).getAccounts())
            }
        } finally {
            viewModel.viewModelScope.cancel()
            databases.remove(EmailDatabase::class)
            runCatching { db.close() }
        }
    }

    @Test
    fun `single-pass startup selects first account from flow without calling getAccounts`() {
        val db = openInMemoryDb()
        val savedState = SavedStateHandle()
        val countingDao = CountingAccountDao(db.accountDao())
        runBlocking {
            db.accountDao().insertAccount(EmailAccount(email = "first@x.com"))
            db.accountDao().insertAccount(EmailAccount(email = "second@x.com"))
            db.messageDao().insertMessages(
                listOf(
                    sampleMessage("first@x.com", 1L, "First mail"),
                    sampleMessage("second@x.com", 2L, "Second mail"),
                ),
            )
        }
        val viewModel = EmailViewModel(context, savedState, countingDao, null)
        try {
            val loadedMessages = runBlocking { viewModel.messages.first() }
            awaitCondition("hasLoaded and savedState persistence") {
                viewModel.hasLoaded.value && savedState.contains(KEY_SELECTED_ACCOUNT)
            }
            assertEquals(1, countingDao.flowCalls.get(), "accounts flow should subscribe once")
            assertEquals(0, countingDao.oneShotCalls.get(), "startup must not issue redundant getAccounts()")
            assertEquals("first@x.com", viewModel.selectedAccountEmail.value)
            assertEquals("first@x.com", savedState.get<String>(KEY_SELECTED_ACCOUNT))
            assertEquals(setOf("first@x.com", "second@x.com"), viewModel.accounts.value.map { it.email }.toSet())
            assertEquals(listOf("First mail"), loadedMessages.map { it.subject })
            assertTrue(viewModel.hasLoaded.value)
        } finally {
            viewModel.viewModelScope.cancel()
            databases.remove(EmailDatabase::class)
            runCatching { db.close() }
        }
    }

    @Test
    fun `empty accounts resolves hasLoaded without selecting an account`() {
        val db = openInMemoryDb()
        val savedState = SavedStateHandle()
        val countingDao = CountingAccountDao(db.accountDao())
        val viewModel = EmailViewModel(context, savedState, countingDao, null)
        try {
            val loadedMessages = runBlocking { viewModel.messages.first() }
            awaitCondition("hasLoaded with empty accounts") { viewModel.hasLoaded.value }
            assertEquals(1, countingDao.flowCalls.get())
            assertEquals(0, countingDao.oneShotCalls.get())
            assertTrue(viewModel.accounts.value.isEmpty())
            assertTrue(loadedMessages.isEmpty())
            assertNull(viewModel.selectedAccountEmail.value)
            assertFalse(savedState.contains(KEY_SELECTED_ACCOUNT))
            assertTrue(viewModel.hasLoaded.value)
        } finally {
            viewModel.viewModelScope.cancel()
            databases.remove(EmailDatabase::class)
            runCatching { db.close() }
        }
    }

    @Test
    fun `restored unified inbox null selection is preserved and loads messages without waiting on accounts`() {
        val db = openInMemoryDb()
        runBlocking {
            db.accountDao().insertAccount(EmailAccount(email = "first@x.com"))
            db.accountDao().insertAccount(EmailAccount(email = "second@x.com"))
            db.messageDao().insertMessages(
                listOf(
                    sampleMessage("first@x.com", 1L, "From first"),
                    sampleMessage("second@x.com", 2L, "From second"),
                ),
            )
        }
        val accountsGate = CompletableDeferred<Unit>()
        val countingDao = CountingAccountDao(
            delegate = db.accountDao(),
            flowOverride = {
                flow {
                    accountsGate.await()
                    emitAll(db.accountDao().getAccountsFlow())
                }
            },
        )
        val savedState = SavedStateHandle(mapOf(KEY_SELECTED_ACCOUNT to null))
        val viewModel = EmailViewModel(context, savedState, countingDao, null)
        try {
            // Messages must start and resolve immediately using the restored null (Unified Inbox)
            // selection without waiting for the accounts flow to emit first.
            val loadedMessages = runBlocking { viewModel.messages.first() }
            assertEquals(setOf("From first", "From second"), loadedMessages.map { it.subject }.toSet())
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(viewModel.hasLoaded.value, "hasLoaded waits until accounts also emit")

            accountsGate.complete(Unit)
            awaitCondition("hasLoaded after accounts gate opens") { viewModel.hasLoaded.value }
            assertNull(viewModel.selectedAccountEmail.value, "Unified Inbox null must not be overwritten")
            assertEquals(2, viewModel.accounts.value.size)
            assertEquals(0, countingDao.oneShotCalls.get())
            assertTrue(viewModel.hasLoaded.value)
        } finally {
            accountsGate.complete(Unit)
            viewModel.viewModelScope.cancel()
            databases.remove(EmailDatabase::class)
            runCatching { db.close() }
        }
    }

    @Test
    fun `restored explicit account selection is preserved over first account`() {
        val db = openInMemoryDb()
        runBlocking {
            db.accountDao().insertAccount(EmailAccount(email = "first@x.com"))
            db.accountDao().insertAccount(EmailAccount(email = "second@x.com"))
            db.messageDao().insertMessages(
                listOf(
                    sampleMessage("first@x.com", 1L, "From first"),
                    sampleMessage("second@x.com", 2L, "From second"),
                ),
            )
        }
        val countingDao = CountingAccountDao(db.accountDao())
        val savedState = SavedStateHandle(mapOf(KEY_SELECTED_ACCOUNT to "second@x.com"))
        val viewModel = EmailViewModel(context, savedState, countingDao, null)
        try {
            val loadedMessages = runBlocking { viewModel.messages.first() }
            awaitCondition("hasLoaded with restored explicit account") { viewModel.hasLoaded.value }
            assertEquals("second@x.com", viewModel.selectedAccountEmail.value)
            assertEquals(listOf("From second"), loadedMessages.map { it.subject })
            assertEquals(0, countingDao.oneShotCalls.get())
        } finally {
            viewModel.viewModelScope.cancel()
            databases.remove(EmailDatabase::class)
            runCatching { db.close() }
        }
    }

    @Test
    fun `accounts flow open failure at collection time degrades cleanly and resolves hasLoaded`() {
        val db = openInMemoryDb()
        val countingDao = CountingAccountDao(
            delegate = db.accountDao(),
            flowOverride = { flow { throw IllegalStateException("database failed to open") } },
        )
        val viewModel = EmailViewModel(context, SavedStateHandle(), countingDao, null)
        try {
            val loadedMessages = runBlocking { viewModel.messages.first() }
            awaitCondition("hasLoaded after collection-time open failure") { viewModel.hasLoaded.value }
            assertTrue(viewModel.accounts.value.isEmpty())
            assertTrue(loadedMessages.isEmpty())
            assertNull(viewModel.selectedAccountEmail.value)
            assertEquals(0, countingDao.oneShotCalls.get())
            assertTrue(viewModel.hasLoaded.value)
        } finally {
            viewModel.viewModelScope.cancel()
            databases.remove(EmailDatabase::class)
            runCatching { db.close() }
        }
    }

    /** SharedPreferences contract owned by the library [DatabaseHelper]. */
    private companion object {
        const val SECURE_PREFS = "secure_prefs"
        const val PASSPHRASE_KEY = "encrypted_passphrase_no_auth"
        const val KEY_SELECTED_ACCOUNT = "selected_account_email"
        const val FIXED_DATE_MILLIS = 1_732_746_600_000L
    }
}
