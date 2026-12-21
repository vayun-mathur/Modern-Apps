package com.vayunmathur.contacts.data

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.domain.SimProfile
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.initEditDraft
import com.vayunmathur.contacts.platform.saveEditDraft
import com.vayunmathur.contacts.platform.updateEditDraft
import com.vayunmathur.contacts.ui.SimNumbersSection
import com.vayunmathur.library.ui.DynamicTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end regression test for #1001 / #841 / #934 (lagging physical SIM modem read cache)
 * and #971 (My numbers section displaying physical SIM and eSIM own phone numbers).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SimOptimisticSync1001Test {
    @get:Rule
    val composeRule = createComposeRule()

    /**
     * Simulates a physical SIM `IccProvider` whose read cache lags behind writes for
     * [staleReadsRemaining] queries before surfacing the committed rows.
     */
    class StaleCacheIccProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val useStale = staleReadsRemaining.getAndUpdate { if (it > 0) it - 1 else 0 } > 0
            val snapshot = if (useStale) staleSnapshot.toList() else liveRows.toList()
            val cursor = MatrixCursor(arrayOf("name", "number", "emails", "_id"))
            snapshot.forEachIndexed { idx, row ->
                cursor.addRow(arrayOf<Any?>(row.first, row.second, null, idx.toLong()))
            }
            return cursor
        }

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri {
            staleSnapshot.clear()
            staleSnapshot.addAll(liveRows)
            staleReadsRemaining.set(2)
            liveRows += values?.getAsString("tag").orEmpty() to
                values?.getAsString("number").orEmpty()
            return "content://icc/adn/1".toUri()
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun getType(uri: Uri): String? = null

        companion object {
            val liveRows = mutableListOf<Pair<String, String>>()
            val staleSnapshot = mutableListOf<Pair<String, String>>()
            val staleReadsRemaining = AtomicInteger(0)

            fun reset(seed: List<Pair<String, String>>) {
                liveRows.clear()
                liveRows += seed
                staleSnapshot.clear()
                staleSnapshot += seed
                staleReadsRemaining.set(0)
            }
        }
    }

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            FakeProviderPass2Test.FakeContactsProvider(),
        )
        ShadowContentResolver.registerProviderInternal("icc", StaleCacheIccProvider())
        StaleCacheIccProvider.reset(listOf("Existing Sim" to "+14155550101"))
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun currentSimNames(vm: ContactViewModel): List<String> =
        vm.allContactsForExport.value
            .filter { isSimAccountType(it.accountType) }
            .map { it.name.value }

    @Test
    fun newlyCreatedSimContactAppearsImmediatelyDespiteStaleModemReads() {
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }
        assertEquals(listOf("Existing Sim"), currentSimNames(vm))

        vm.initEditDraft(null)
        vm.updateEditDraft { draft ->
            draft.copy(
                accountType = SIM_ACCOUNT_TYPE,
                accountName = "",
                firstName = "Fresh",
                lastName = "Sim",
                phoneNumbers = listOf(PhoneNumber(0, "+14155550199", CDKPhone.TYPE_MOBILE)),
            )
        }
        val result = CompletableDeferred<Triple<Boolean, String?, Long?>>()
        vm.saveEditDraft { ok, err, id -> result.complete(Triple(ok, err, id)) }
        val (ok, _, savedId) = runBlocking { withTimeout(10_000) { result.await() } }

        assertTrue(ok)
        assertNotNull(savedId, "new SIM contact must have an immediate valid ID (#1001)")

        // Immediate post-save sync hit stale read #1: Fresh Sim MUST still be visible!
        assertEquals(listOf("Existing Sim", "Fresh Sim"), currentSimNames(vm))
        assertNotNull(vm.allContactsForExport.value.find { it.id == savedId })

        // Even another stale sync (stale read #2) must NOT revert Fresh Sim!
        runBlocking { vm.syncFromSystem() }
        assertEquals(listOf("Existing Sim", "Fresh Sim"), currentSimNames(vm))

        // Third read reflects the converged modem cache: overlay settles with zero duplicates!
        runBlocking { vm.syncFromSystem() }
        assertEquals(listOf("Existing Sim", "Fresh Sim"), currentSimNames(vm))
        assertFalse(vm.syncCoordinator.simWriteOverlay.hasPending(1_700_000_000_000L))
    }

    @Test
    fun simNumbersSectionRendersPhysicalSimAndEsimOwnNumbers() {
        val profiles =
            listOf(
                SimProfile(
                    subscriptionId = 1,
                    slotIndex = 0,
                    displayName = "SIM 1",
                    carrierName = "T-Mobile",
                    phoneNumber = "+14155550100",
                    isEmbedded = false,
                ),
                SimProfile(
                    subscriptionId = 2,
                    slotIndex = 1,
                    displayName = "Travel",
                    carrierName = "Airalo",
                    phoneNumber = "+442079460958",
                    isEmbedded = true,
                ),
                SimProfile(
                    subscriptionId = 3,
                    slotIndex = 2,
                    displayName = "No Number",
                    carrierName = "Hidden",
                    phoneNumber = null,
                    isEmbedded = false,
                ),
            )
        composeRule.setContent {
            DynamicTheme {
                SimNumbersSection(profiles = profiles)
            }
        }
        composeRule.onNodeWithText("My numbers").assertIsDisplayed()
        composeRule.onNodeWithText("SIM 1 — T-Mobile").assertIsDisplayed()
        composeRule.onNodeWithText("eSIM — Airalo").assertIsDisplayed()
        composeRule.onNodeWithText("Hidden").assertDoesNotExist()
    }
}
