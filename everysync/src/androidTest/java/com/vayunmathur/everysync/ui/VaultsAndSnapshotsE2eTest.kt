package com.vayunmathur.everysync.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.everysync.data.VaultStore
import com.vayunmathur.everysync.network.remote.RelaySync
import com.vayunmathur.everysync.sync.SnapshotStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.io.encoding.Base64
import kotlin.math.abs

/**
 * E2E coverage for Personal Vaults, ShareVaultDialog, and Recovery Snapshots:
 * - Empty vault state, blank-title button disabling, creating Contacts and
 *   Calendar vaults, and Recovery snapshots visibility gating.
 * - Owner `ShareVaultDialog`: share link + Copy, device ID display, recipient
 *   validation (blank disables invite + safety code), role dropdown (contacts
 *   offers owner/editor/viewer; passwords excludes viewer), safety-code
 *   computation, sending invites (success + unknown-recipient failure), and Close.
 * - Pending join requests: Deny removes request locally; Refresh pulls a real
 *   PQC-sealed join request from the relay inbox; Approve seals invite to peer
 *   and adds them to Members.
 * - Non-owner (joined) `ShareVaultDialog`: shows viewer note only and hides
 *   owner sharing/invite controls.
 * - Recovery snapshots: empty state + "Back up now", seeded deterministic
 *   snapshot row, and `RestoreSnapshotDialog` Cancel + Confirm flows.
 */
@RunWith(AndroidJUnit4::class)
class VaultsAndSnapshotsE2eTest {
    private val harness = EverySyncE2eHarness()
    private lateinit var relay: EverySyncE2eHarness.InMemoryRelay

    @Before
    fun setUp() {
        harness.resetAppState(extraVaultIds = ALL_TEST_VAULT_IDS)
        relay = harness.installRelay()
    }

    @After
    fun tearDown() {
        harness.resetAppState(extraVaultIds = ALL_TEST_VAULT_IDS)
        harness.uninstallRelay()
    }

    @Test
    fun vaults_emptyState_andCreateContactsAndCalendarVaults() {
        harness.seedAccount(VAULT_ACCOUNT)
        harness.launch()
        harness.clickText(VAULT_ACCOUNT)
        harness.waitText("Synced data")

        harness.scrollToText("Personal vaults")
        harness.waitText("No vaults yet")

        // Both create buttons are disabled while the new-vault title is blank.
        harness.scrollToText("Contacts vault")
        val contactsBtnBefore = harness.waitButtonByText("Contacts vault")
        val calendarBtnBefore = harness.waitButtonByText("Calendar vault")
        assertFalse("Contacts vault button should be disabled when title is blank", contactsBtnBefore.isEnabled)
        assertFalse("Calendar vault button should be disabled when title is blank", calendarBtnBefore.isEnabled)
        assertNull(
            "Recovery snapshots section should stay hidden when no vaults or snapshots exist",
            harness.device.findObject(By.text("Recovery snapshots")),
        )

        // Create a Contacts vault via the UI.
        harness.fillFieldBelow("Personal vaults", "Family Contacts")
        harness.waitCondition("Contacts vault button enabled") {
            harness.findButtonByText("Contacts vault")?.isEnabled == true
        }
        harness.clickText("Contacts vault")

        harness.scrollToText("Family Contacts")
        harness.waitText("Contacts")
        assertTrue("No vaults yet should disappear after vault creation", harness.waitGoneText("No vaults yet"))

        // Recovery snapshots section appears once a vault exists.
        harness.scrollToText("Recovery snapshots")
        harness.waitText("No snapshots yet")
        harness.waitText("Back up now")

        // Create a Calendar vault as well.
        harness.scrollToTop()
        harness.scrollToText("Personal vaults")
        harness.fillFieldBelow("Personal vaults", "Work Calendar")
        harness.waitCondition("Calendar vault button enabled") {
            harness.findButtonByText("Calendar vault")?.isEnabled == true
        }
        harness.clickText("Calendar vault")
        harness.scrollToText("Work Calendar")
        harness.waitText("Calendar")

        harness.waitCondition("both created vaults persisted in VaultStore") {
            val titles = VaultStore.getAll(harness.targetContext).map { it.title }.toSet()
            "Family Contacts" in titles && "Work Calendar" in titles
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun vaults_shareDialog_ownerControls_copyLink_roles_invite_safetyCode_andClose() {
        val selfPubB64 = Base64.encode(RelaySync.publicBundle)
        harness.seedAccount(VAULT_ACCOUNT)
        harness.seedVault(
            vaultId = OWNER_CONTACTS_VAULT_ID,
            dataType = "contacts",
            title = "Shared Contacts",
            isOwner = true,
            ownerKeyB64 = selfPubB64,
        )
        harness.seedVault(
            vaultId = OWNER_PASSWORDS_VAULT_ID,
            dataType = "passwords",
            title = "Shared Passwords",
            isOwner = true,
            ownerKeyB64 = selfPubB64,
        )

        harness.launch()
        harness.clickText(VAULT_ACCOUNT)
        harness.waitText("Synced data")

        // Open Share dialog for the owned contacts vault.
        harness.clickShareForVault("Shared Contacts")
        harness.waitText("Share vault")
        harness.waitText("Shared Contacts")
        harness.waitText("Share link")
        harness.waitText("Copy")
        harness.waitTextContains("https://maproj.org/es/share#id=$OWNER_CONTACTS_VAULT_ID")
        harness.waitText("Invite by device ID.")

        // Copy share link works without leaving the dialog.
        harness.clickText("Copy")
        harness.waitText("Share vault")

        // Send invite + Show safety code stay disabled while recipient is blank.
        harness.scrollToText("Send invite")
        val sendInviteBlank = harness.waitButtonByText("Send invite")
        assertFalse("Send invite must be disabled for blank recipient", sendInviteBlank.isEnabled)
        harness.scrollToText("Show safety code")
        val safetyCodeBlank = harness.waitButtonByText("Show safety code")
        assertFalse("Show safety code must be disabled for blank recipient", safetyCodeBlank.isEnabled)

        // Contacts vault offers owner, editor, and viewer roles.
        clickRolePickerButton("owner")
        harness.waitText("editor")
        harness.waitText("viewer")
        harness.clickText("editor")

        // Valid registered peer enables both safety code computation and invite sending.
        harness.fillFieldBelow("Invite by device ID.", EverySyncE2eHarness.PEER_DEVICE_ID)
        harness.waitCondition("Send invite enabled for non-blank recipient") {
            harness.findButtonByText("Send invite")?.isEnabled == true
        }
        harness.scrollToText("Show safety code")
        harness.clickText("Show safety code")
        harness.scrollToText("Verify this code with the recipient.")

        harness.clickText("Send invite")
        harness.waitCondition("sealed invite delivered to peer inbox") {
            relay.channel("inbox:${EverySyncE2eHarness.PEER_DEVICE_ID}").isNotEmpty()
        }

        // Unknown recipient fails cleanly on both safety code and invite without crashing.
        harness.fillFieldBelow("Invite by device ID.", "ghost-unregistered-peer")
        harness.clickText("Send invite")
        harness.scrollToText("Show safety code")
        harness.clickText("Show safety code")

        // Device ID row is visible at the bottom of the dialog, and Close dismisses it.
        harness.scrollToText("Your device ID")
        harness.waitText(harness.localDeviceId())
        harness.clickText("Close")
        assertTrue("Share vault dialog did not close", harness.waitGoneText("Share vault"))

        // Passwords vault excludes "viewer" role (read-only still discloses secrets).
        harness.clickShareForVault("Shared Passwords")
        harness.waitText("Share vault")
        harness.waitText("Shared Passwords")
        clickRolePickerButton("owner")
        harness.waitText("editor")
        assertNull(
            "passwords vault must not offer viewer role",
            harness.device.findObject(By.text("viewer")),
        )
        harness.device.pressBack()
        harness.clickText("Close")
        assertTrue("Passwords Share dialog did not close", harness.waitGoneText("Share vault"))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun vaults_shareDialog_pendingRequests_deny_refreshInbox_andApprove() {
        val selfPubB64 = Base64.encode(RelaySync.publicBundle)
        harness.seedAccount(VAULT_ACCOUNT)
        harness.seedVault(
            vaultId = REQUESTS_VAULT_ID,
            dataType = "contacts",
            title = "Team Contacts",
            isOwner = true,
            ownerKeyB64 = selfPubB64,
        )
        harness.seedPendingRequests(
            REQUESTS_VAULT_ID,
            listOf("bob-device-id" to "Bob Requester"),
        )

        harness.launch()
        harness.clickText(VAULT_ACCOUNT)
        harness.waitText("Synced data")

        // Deny removes the pending request locally and dismisses the Requests block.
        harness.clickShareForVault("Team Contacts")
        harness.waitText("Share vault")
        harness.scrollToText("Requests")
        harness.waitText("Bob Requester")
        harness.scrollToText("Deny")
        harness.clickText("Deny")
        assertTrue("denied request remained visible", harness.waitGoneText("Bob Requester"))
        harness.clickText("Close")
        assertTrue("Share dialog did not close after deny", harness.waitGoneText("Share vault"))

        // Push a real PQC-sealed join request into this device's inbox and tap Refresh.
        runBlocking {
            val sent =
                RelaySync.sendJoinRequest(
                    ownerId = harness.localDeviceId(),
                    vaultId = REQUESTS_VAULT_ID,
                    dataType = "contacts",
                    requesterId = EverySyncE2eHarness.PEER_DEVICE_ID,
                    name = "Alice Peer",
                )
            assertTrue("failed to seed inbox join request", sent)
        }
        harness.scrollToDesc("Refresh Team Contacts")
        harness.clickDesc("Refresh Team Contacts")
        harness.waitCondition("inbox join request ingested into DataStore") {
            runBlocking {
                com.vayunmathur.library.util.DataStoreUtils
                    .getInstance(harness.targetContext)
                    .getStringAwait("everysync_requests:$REQUESTS_VAULT_ID")
                    .orEmpty()
                    .contains("Alice Peer")
            }
        }

        // Re-open Share dialog: pulled request appears; Approve seals invite and updates Members.
        harness.clickShareForVault("Team Contacts")
        harness.waitText("Share vault")
        harness.scrollToText("Requests")
        harness.waitText("Alice Peer")
        harness.scrollToText("Approve")
        harness.clickText("Approve")

        assertTrue("approved request did not clear from Requests", harness.waitGoneText("Alice Peer"))
        harness.waitCondition("sealed invite delivered on approve") {
            relay.channel("inbox:${EverySyncE2eHarness.PEER_DEVICE_ID}").isNotEmpty()
        }
        harness.scrollToTop()
        harness.waitText("Members")
        harness.waitText(EverySyncE2eHarness.PEER_DEVICE_ID)
        harness.clickText("Close")
        assertTrue("Share dialog did not close after approve", harness.waitGoneText("Share vault"))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun vaults_shareDialog_nonOwner_showsViewerNoteOnly() {
        harness.seedAccount(VAULT_ACCOUNT)
        harness.seedVault(
            vaultId = JOINED_VAULT_ID,
            dataType = "calendar",
            title = "Joined Calendar",
            isOwner = false,
            ownerDeviceId = EverySyncE2eHarness.PEER_DEVICE_ID,
        )

        harness.launch()
        harness.clickText(VAULT_ACCOUNT)
        harness.waitText("Synced data")

        harness.clickShareForVault("Joined Calendar")
        harness.waitText("Share vault")
        harness.waitText("Joined Calendar")
        harness.waitText("Only the owner can change sharing.")
        harness.waitText("Your device ID")

        assertNull("non-owner should not see Share link", harness.device.findObject(By.text("Share link")))
        assertNull("non-owner should not see Send invite", harness.device.findObject(By.text("Send invite")))
        assertNull("non-owner should not see Show safety code", harness.device.findObject(By.text("Show safety code")))

        harness.clickText("Close")
        assertTrue("non-owner Share dialog did not close", harness.waitGoneText("Share vault"))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun snapshots_backupNow_andRestoreDialogCancelAndConfirm() {
        harness.seedAccount(SNAPSHOT_ACCOUNT)
        harness.seedVault(
            vaultId = SNAPSHOT_VAULT_ID,
            dataType = "contacts",
            title = "Backed Up Contacts",
            isOwner = true,
            bindToAccount = SNAPSHOT_ACCOUNT,
        )

        harness.launch()
        harness.clickText(SNAPSHOT_ACCOUNT)
        harness.waitText("Synced data")

        harness.scrollToText("Recovery snapshots")
        harness.waitText("No snapshots yet")
        harness.waitText("Back up now")

        // Take a snapshot via UI "Back up now" and verify a snapshot row appears.
        harness.clickText("Back up now")
        harness.waitCondition("snapshot created via Back up now") {
            SnapshotStore.listForVault(harness.targetContext, SNAPSHOT_VAULT_ID).isNotEmpty()
        }
        assertTrue("No snapshots yet did not disappear", harness.waitGoneText("No snapshots yet"))
        harness.scrollToTextContains("Contacts · ")
        harness.scrollToText("Restore")

        // Open RestoreSnapshotDialog and exercise Cancel.
        harness.clickText("Restore")
        harness.waitText("Restore snapshot?")
        harness.waitTextContains("Newer edits are kept.")
        harness.clickText("Cancel")
        assertTrue("restore dialog did not dismiss on Cancel", harness.waitGoneText("Restore snapshot?"))
        harness.scrollToText("Back up now")

        // Re-open RestoreSnapshotDialog and exercise Confirm ("Restore").
        harness.scrollToText("Restore")
        harness.clickText("Restore")
        harness.waitText("Restore snapshot?")
        harness.clickDialogAction(actionText = "Restore", siblingText = "Cancel")
        assertTrue("restore dialog did not dismiss on Confirm", harness.waitGoneText("Restore snapshot?"))
        harness.waitText("Back up now")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun snapshots_seededDeterministicSnapshot_restoreDialogCancelAndConfirm() {
        harness.grantAll()
        harness.seedAccount(SNAPSHOT_ACCOUNT)
        harness.seedVault(
            vaultId = SEEDED_SNAPSHOT_VAULT_ID,
            dataType = "contacts",
            title = "Seeded Contacts Vault",
            isOwner = true,
            bindToAccount = SNAPSHOT_ACCOUNT,
        )
        val created =
            runBlocking {
                SnapshotStore.snapshotVault(
                    harness.targetContext,
                    SEEDED_SNAPSHOT_VAULT_ID,
                    "contacts",
                    EverySyncE2eHarness.FIXED_SNAPSHOT_EPOCH_MS,
                )
            }
        assertTrue("deterministic contacts snapshot failed to seed", created)
        assertTrue(
            "seeded snapshot missing from index",
            SnapshotStore.listForVault(harness.targetContext, SEEDED_SNAPSHOT_VAULT_ID).isNotEmpty(),
        )

        harness.launch()
        harness.clickText(SNAPSHOT_ACCOUNT)
        harness.waitText("Synced data")

        harness.scrollToText("Recovery snapshots")
        harness.scrollToTextContains("Contacts · ")
        harness.scrollToText("Restore")

        // Cancel flow.
        harness.clickText("Restore")
        harness.waitText("Restore snapshot?")
        harness.waitTextContains("Newer edits are kept.")
        harness.clickText("Cancel")
        assertTrue("seeded restore dialog did not dismiss on Cancel", harness.waitGoneText("Restore snapshot?"))

        // Confirm flow.
        harness.scrollToText("Restore")
        harness.clickText("Restore")
        harness.waitText("Restore snapshot?")
        harness.clickDialogAction(actionText = "Restore", siblingText = "Cancel")
        assertTrue("seeded restore dialog did not dismiss on Confirm", harness.waitGoneText("Restore snapshot?"))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private fun clickRolePickerButton(currentRole: String) {
        val roleLabel = harness.scrollToText("Role")
        val roleY = roleLabel.visibleBounds.centerY()
        val candidates = harness.device.findObjects(By.text(currentRole)).orEmpty()
        val target = candidates.minByOrNull { abs(it.visibleBounds.centerY() - roleY) }
        assertNotNull("role picker button '$currentRole' near 'Role' missing", target)
        val bounds = target!!.visibleBounds
        harness.device.click(bounds.centerX(), bounds.centerY())
        harness.device.wait(Until.findObject(By.text("editor")), 3_000L)
    }

    private companion object {
        const val VAULT_ACCOUNT = "E2E Vault Account"
        const val SNAPSHOT_ACCOUNT = "E2E Snapshot Account"
        const val OWNER_CONTACTS_VAULT_ID = "e2e-owner-contacts-1"
        const val OWNER_PASSWORDS_VAULT_ID = "e2e-owner-passwords-1"
        const val REQUESTS_VAULT_ID = "e2e-requests-vault-1"
        const val JOINED_VAULT_ID = "e2e-joined-vault-1"
        const val SNAPSHOT_VAULT_ID = "e2e-snapshot-vault-1"
        const val SEEDED_SNAPSHOT_VAULT_ID = "e2e-seeded-snapshot-vault-1"

        val ALL_TEST_VAULT_IDS =
            listOf(
                OWNER_CONTACTS_VAULT_ID,
                OWNER_PASSWORDS_VAULT_ID,
                REQUESTS_VAULT_ID,
                JOINED_VAULT_ID,
                SNAPSHOT_VAULT_ID,
                SEEDED_SNAPSHOT_VAULT_ID,
            )
    }
}
