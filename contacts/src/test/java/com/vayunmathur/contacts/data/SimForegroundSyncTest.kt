package com.vayunmathur.contacts.data

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.refreshOnForeground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Issue #934: an external SIM edit (another contacts app, SIM toolkit,
 * modem side) fires no ContactsContract change, no ADN notifyChange and
 * no subscription change, so before the foreground trigger only swapping
 * the SIM out and in ever re-read the ADN rows. The fake provider below
 * models that edit by mutating its rows directly, with no notification.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SimForegroundSyncTest {

    class ExternalIccProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): Cursor {
            queryCount.incrementAndGet()
            queryGate?.await(10, java.util.concurrent.TimeUnit.SECONDS)
            val cursor = MatrixCursor(arrayOf("name", "number", "emails", "anrs", "_id"))
            rows.forEachIndexed { index, row ->
                cursor.addRow(arrayOf<Any?>(row.first, row.second, null, null, index.toLong()))
            }
            return cursor
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun update(
            uri: Uri, values: ContentValues?, selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun getType(uri: Uri): String? = null

        companion object {
            /** (name, number) rows, mutated directly to model an external edit. */
            val rows = mutableListOf<Pair<String, String>>()
            val queryCount = java.util.concurrent.atomic.AtomicInteger(0)
            @Volatile var queryGate: java.util.concurrent.CountDownLatch? = null

            fun reset(seed: List<Pair<String, String>>) {
                rows.clear()
                rows += seed
                queryCount.set(0)
                queryGate = null
            }
        }
    }

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        ShadowContentResolver.registerProviderInternal("icc", ExternalIccProvider())
        ExternalIccProvider.reset(listOf("Aisha Rahman" to "+14155550102"))
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun simNames(vm: ContactViewModel): List<String> =
        vm.allContactsForExport.value
            .filter { isSimAccountType(it.accountType) }
            .map { it.name.value.trim() }

    private fun awaitSimNames(vm: ContactViewModel, expected: List<String>): List<String> {
        val deadline = System.nanoTime() + 10_000_000_000L
        var seen = simNames(vm)
        while (seen != expected && System.nanoTime() < deadline) {
            Thread.sleep(25)
            seen = simNames(vm)
        }
        return seen
    }

    @Test
    fun externalSimEditStaysStaleUntilForegroundRefresh() {
        assertEquals(1, SimContactsDataSource.listSimContacts(ctx).size)
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }
        assertEquals(listOf("Aisha Rahman"), awaitSimNames(vm, listOf("Aisha Rahman")))

        // External edit: a new ADN row appears with no notifyChange, no
        // ContactsContract write and no subscription change. Nothing in the
        // running ViewModel re-reads, so the list stays stale — the #934
        // symptom within one session.
        ExternalIccProvider.rows += "New External" to "+1999"
        assertEquals(listOf("Aisha Rahman"), simNames(vm))

        vm.refreshOnForeground()
        assertEquals(
            listOf("Aisha Rahman", "New External"),
            awaitSimNames(vm, listOf("Aisha Rahman", "New External")),
        )
    }

    @Test
    fun foregroundRefreshBeforeFirstLoadDoesNotReplaceInitialSync() {
        val gate = java.util.concurrent.CountDownLatch(1)
        ExternalIccProvider.queryGate = gate
        try {
            val vm = ContactViewModel(app)
            // The initial resume coincides with init's own sync; while initial load
            // is still in flight, refreshOnForeground() must be a no-op rather than
            // starting a second sync or populating the list.
            vm.refreshOnForeground()
            assertTrue(simNames(vm).isEmpty())
            assertTrue(ExternalIccProvider.queryCount.get() <= 1)
            gate.countDown()
            runBlocking { vm.syncFromSystem() }
            assertEquals(listOf("Aisha Rahman"), awaitSimNames(vm, listOf("Aisha Rahman")))
        } finally {
            gate.countDown()
            ExternalIccProvider.queryGate = null
        }
    }
}
