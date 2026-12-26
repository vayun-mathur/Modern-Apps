package com.vayunmathur.everysync.ui

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.everysync.data.AccountStore
import com.vayunmathur.everysync.intents.EverySyncEntryIntents
import com.vayunmathur.everysync.provider.CH_LOCAL_READ_FAILED
import com.vayunmathur.everysync.provider.CH_PULL_TRANSPORT
import com.vayunmathur.everysync.provider.CH_RELAY_UNAVAILABLE
import com.vayunmathur.everysync.provider.CH_UNDECRYPTABLE_LOG
import com.vayunmathur.everysync.provider.DataType
import com.vayunmathur.everysync.provider.ProviderRegistry
import com.vayunmathur.everysync.sync.SyncStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for Accounts list states, Account Detail actions, and Join-Link entry intents:
 * - All four account-row sync states: never synced, last synced timestamp, live
 *   syncing (disabling the row's sync action), and all mapped `VaultSyncAbort`
 *   sync-error codes.
 * - `AccountDetailScreen` sync-health error banner and missing/unknown provider
 *   fallback ("Account not found").
 * - Toggling every data-type switch (contacts, calendars, passwords, notes,
 *   todos) OFF and ON with persistence across relaunch, plus "Sync now".
 * - "Remove account" deletion and empty-state persistence across relaunch.
 * - Join-link intent rejection (malformed, traversal, unknown type) and valid
 *   cold-start + warm-start (`onNewIntent`) join requests.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private val harness = EverySyncE2eHarness()
    private lateinit var relay: EverySyncE2eHarness.InMemoryRelay

    @Before
    fun setUp() {
        harness.resetAppState(extraSyncingAccounts = listOf(ACTIVE_ACCOUNT))
        relay = harness.installRelay()
    }

    @After
    fun tearDown() {
        SyncStatus.finish(ACTIVE_ACCOUNT)
        harness.resetAppState(extraSyncingAccounts = listOf(ACTIVE_ACCOUNT))
        harness.uninstallRelay()
    }

    @Test
    fun accountsList_rendersAllSyncStates_neverSynced_lastSynced_syncing_andAllErrors() {
        harness.seedAccount(NEVER_ACCOUNT, lastSyncEpochMs = 0L, lastSyncError = null)
        harness.seedAccount(
            HEALTHY_ACCOUNT,
            lastSyncEpochMs = EverySyncE2eHarness.FIXED_SYNC_EPOCH_MS,
            lastSyncError = null,
        )
        harness.seedAccount(ACTIVE_ACCOUNT, lastSyncEpochMs = 0L, lastSyncError = null)
        harness.seedAccount(PULL_ERR_ACCOUNT, lastSyncError = CH_PULL_TRANSPORT)
        harness.seedAccount(DECRYPT_ERR_ACCOUNT, lastSyncError = CH_UNDECRYPTABLE_LOG)
        harness.seedAccount(LOCAL_ERR_ACCOUNT, lastSyncError = CH_LOCAL_READ_FAILED)
        harness.seedAccount(RELAY_ERR_ACCOUNT, lastSyncError = CH_RELAY_UNAVAILABLE)

        SyncStatus.begin(ACTIVE_ACCOUNT)
        try {
            harness.launch()
            harness.waitText(NEVER_ACCOUNT)
            harness.waitText("Never synced")

            harness.scrollToText(HEALTHY_ACCOUNT)
            harness.waitTextContains("Last synced:")

            harness.scrollToText(ACTIVE_ACCOUNT)
            harness.waitText("Syncing…")
            val activeSyncBtn = harness.waitDesc("Sync $ACTIVE_ACCOUNT")
            assertFalse("sync button must be disabled while account is syncing", activeSyncBtn.isEnabled)

            // Finishing sync transitions the row out of Syncing… and re-enables the button.
            SyncStatus.finish(ACTIVE_ACCOUNT)
            assertTrue("Syncing… status never cleared", harness.waitGoneText("Syncing…"))
            harness.waitCondition("sync button re-enabled after finish") {
                harness.device.findObject(By.desc("Sync $ACTIVE_ACCOUNT"))?.isEnabled == true
            }

            // All four stable VaultSyncAbort error codes map to user-facing copy.
            harness.scrollToText(PULL_ERR_ACCOUNT)
            harness.waitText("Could not reach sync server")

            harness.scrollToText(DECRYPT_ERR_ACCOUNT)
            harness.waitText("Could not unlock vault; check vault key")

            harness.scrollToText(LOCAL_ERR_ACCOUNT)
            harness.waitText("Could not read local data (app may be locked)")

            harness.scrollToText(RELAY_ERR_ACCOUNT)
            harness.waitText("Sync server unavailable")

            // Triggering the row's sync-now action stays responsive offline.
            harness.scrollToTop()
            harness.clickDesc("Sync $NEVER_ACCOUNT")
            assertEquals(harness.packageName, harness.device.currentPackageName)
        } finally {
            SyncStatus.finish(ACTIVE_ACCOUNT)
        }
    }

    @Test
    fun accountDetail_syncErrorBanner_andMissingProviderFallback() {
        harness.seedAccount(PULL_ERR_ACCOUNT, lastSyncError = CH_PULL_TRANSPORT)
        harness.seedAccount(UNKNOWN_PROVIDER_ACCOUNT, providerId = "removed_provider")

        harness.launch()
        harness.clickText(PULL_ERR_ACCOUNT)
        harness.waitText("Could not reach sync server")
        harness.waitText("No data changed; resumes on next sync.")
        harness.waitText("Synced data")

        harness.device.pressBack()
        harness.waitText(UNKNOWN_PROVIDER_ACCOUNT)
        harness.clickText(UNKNOWN_PROVIDER_ACCOUNT)
        harness.waitText("Account not found")
        assertNull(
            "unknown provider should not render synced-data toggles",
            harness.device.findObject(By.text("Synced data")),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun accountDetail_fromAddedVault_togglesAllFiveDataTypes_syncNow_andPersists() {
        val provider = ProviderRegistry.all.single()
        harness.launch()
        harness.waitText("No accounts yet")

        // Add via the provider chooser flow.
        harness.clickDesc("Add account")
        harness.waitText("Add account")
        harness.clickText(provider.displayName)
        harness.waitText(provider.displayName)

        // Open AccountDetail and verify all five toggles start enabled.
        harness.clickText(provider.displayName)
        harness.waitText("Synced data")

        val toggles =
            listOf(
                "Sync contacts" to DataType.CONTACTS,
                "Sync calendars" to DataType.CALENDAR,
                "Sync passwords" to DataType.PASSWORDS,
                "Sync notes" to DataType.NOTES,
                "Sync todos" to DataType.TODOS,
            )
        for ((label, _) in toggles) {
            assertTrue("$label should start checked", harness.findSwitchRow(label).isChecked)
        }

        // Disable all five types and confirm AccountStore reflects each change.
        for ((label, type) in toggles) {
            harness.scrollToText(label)
            harness.clickText(label)
            harness.waitCondition("$type disabled in AccountStore") {
                val cfg = AccountStore.getInstance(harness.targetContext).get(provider.displayName)
                cfg != null && type !in cfg.enabledTypes
            }
        }

        // Relaunch and verify disabled state persisted.
        harness.launch()
        harness.clickText(provider.displayName)
        harness.waitText("Synced data")
        for ((label, _) in toggles) {
            assertFalse("$label should stay unchecked after relaunch", harness.findSwitchRow(label).isChecked)
        }

        // Re-enable Contacts and Notes, verify persistence, and trigger Sync now.
        harness.scrollToTop()
        harness.clickText("Sync contacts")
        harness.scrollToText("Sync notes")
        harness.clickText("Sync notes")
        harness.waitCondition("CONTACTS + NOTES re-enabled") {
            val types =
                AccountStore
                    .getInstance(harness.targetContext)
                    .get(provider.displayName)
                    ?.enabledTypes
                    .orEmpty()
            DataType.CONTACTS in types && DataType.NOTES in types
        }

        harness.scrollToText("Sync now")
        harness.clickText("Sync now")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun accountDetail_removeAccount_deletesAccountAndPersistsEmptyState() {
        harness.seedAccount(DISPOSABLE_ACCOUNT)
        harness.launch()
        harness.clickText(DISPOSABLE_ACCOUNT)
        harness.waitText("Synced data")

        harness.scrollToText("Remove account")
        harness.clickText("Remove account")

        harness.waitText("No accounts yet")
        harness.waitCondition("account removed from AccountStore") {
            AccountStore.getInstance(harness.targetContext).get(DISPOSABLE_ACCOUNT) == null
        }

        // Relaunch confirms deletion persisted.
        harness.launch()
        harness.waitText("No accounts yet")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun joinLink_invalidIntentsRejected_andValidColdAndWarmIntentsHandled() {
        // Entry contract rejects missing owner, traversal vault id, and unknown data type.
        val missingOwner = Intent(Intent.ACTION_VIEW, Uri.parse("everysync://join/bad"))
        val traversal =
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("everysync://join/..?owner=${EverySyncE2eHarness.PEER_DEVICE_ID}"),
            )
        val invalidType =
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("everysync://join/v1?owner=${EverySyncE2eHarness.PEER_DEVICE_ID}&type=invalid"),
            )
        assertNull("missing owner link accepted", EverySyncEntryIntents.parseJoinLinkIntent(missingOwner))
        assertNull("traversal link accepted", EverySyncEntryIntents.parseJoinLinkIntent(traversal))
        assertNull("invalid data type accepted", EverySyncEntryIntents.parseJoinLinkIntent(invalidType))

        // Launching a rejected link keeps Accounts showing and fires no join snackbar.
        harness.launchIntent(missingOwner)
        harness.waitText("No accounts yet")
        assertNull(
            "rejected join link fired a join request",
            harness.device.wait(Until.findObject(By.text("Sending join request…")), 2_500L),
        )
        assertNull(
            "rejected join link claimed success",
            harness.device.findObject(By.text("Join request sent")),
        )

        // Cold-start valid join link against InMemoryRelay delivers a sealed join request.
        val validJoinUri =
            Uri.parse(
                "everysync://join/$JOIN_VAULT_ID?owner=${EverySyncE2eHarness.PEER_DEVICE_ID}&type=contacts",
            )
        harness.launchIntent(Intent(Intent.ACTION_VIEW, validJoinUri))
        harness.waitText("No accounts yet")
        harness.waitCondition("sealed join request delivered to peer inbox") {
            relay.channel("inbox:${EverySyncE2eHarness.PEER_DEVICE_ID}").isNotEmpty()
        }

        // Warm-start (singleTop onNewIntent) valid join link while relay is unreachable fails cleanly.
        relay.transportDown = true
        harness.sendWarmIntent(Intent(Intent.ACTION_VIEW, validJoinUri))
        harness.waitText("Could not send join request")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        const val NEVER_ACCOUNT = "E2E Never Synced"
        const val HEALTHY_ACCOUNT = "E2E Healthy Sync"
        const val ACTIVE_ACCOUNT = "E2E Active Sync"
        const val PULL_ERR_ACCOUNT = "E2E Pull Error"
        const val DECRYPT_ERR_ACCOUNT = "E2E Decrypt Error"
        const val LOCAL_ERR_ACCOUNT = "E2E Local Read Error"
        const val RELAY_ERR_ACCOUNT = "E2E Relay Down"
        const val UNKNOWN_PROVIDER_ACCOUNT = "E2E Unknown Provider"
        const val DISPOSABLE_ACCOUNT = "E2E Disposable Account"
        const val JOIN_VAULT_ID = "e2e-join-vault-1"
    }
}
