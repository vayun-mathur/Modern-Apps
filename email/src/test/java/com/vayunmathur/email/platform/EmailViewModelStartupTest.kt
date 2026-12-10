package com.vayunmathur.email.platform

import android.app.Application
import android.content.Context
import android.util.Base64
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.email.data.EmailDatabase
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.library.util.databases
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression tests for the remaining #939 startup crash: the earlier guard
 * covered failures while *collecting* the accounts flow and running
 * background startup steps, but database *construction* still threw
 * synchronously during start. `EmailRepository` handed the (lazy) database
 * to its four stores in its constructor and `EmailViewModel` resolved DAOs
 * in property initializers, so merely obtaining the repository/ViewModel
 * ran SQLCipher passphrase decryption — which throws when the device's
 * AndroidKeyStore key has been invalidated (OS upgrade, lock-screen
 * change, data restore, as on the reporter's Android 15 device) — and the
 * exception escaped `viewModel()` inside composition, exiting the app
 * before the Add Account gate could stay on screen.
 *
 * These tests poison the stored database passphrase so the next database
 * build fails GCM authentication, then pin that the repository and the
 * ViewModel still construct and every eagerly-created list flow degrades
 * to its empty value instead of throwing.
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

    @Test
    fun `repository and view model survive a database that cannot be built`() {
        // Construction itself is the regression: both used to throw here.
        EmailRepository.get(context)
        val viewModel = EmailViewModel(context)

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
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(viewModel.hasLoadedOutbox.value)
        assertTrue(viewModel.hasLoadedDrafts.value)
        assertTrue(viewModel.hasLoaded.value)
    }

    @Test
    fun `view model still constructs against a working database`() {
        val db = Room.inMemoryDatabaseBuilder(context, EmailDatabase::class.java)
            .allowMainThreadQueries().build()
        databases[EmailDatabase::class] = db
        try {
            val viewModel = EmailViewModel(context)
            assertTrue(viewModel.accounts.value.isEmpty()) // no accounts yet
            runBlocking {
                assertEquals(emptyList(), EmailRepository.get(context).getAccounts())
            }
        } finally {
            databases.remove(EmailDatabase::class)
            runCatching { db.close() }
        }
    }

    /** SharedPreferences contract owned by the library [DatabaseHelper]. */
    private companion object {
        const val SECURE_PREFS = "secure_prefs"
        const val PASSPHRASE_KEY = "encrypted_passphrase_no_auth"
    }
}
