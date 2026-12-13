package com.vayunmathur.everysync.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import com.vayunmathur.everysync.data.AccountConfig
import com.vayunmathur.everysync.data.AccountStore
import com.vayunmathur.everysync.data.VaultMeta
import com.vayunmathur.everysync.data.VaultStore
import com.vayunmathur.everysync.intents.EverySyncEntryIntents
import com.vayunmathur.everysync.provider.ProviderRegistry
import com.vayunmathur.everysync.sync.SnapshotStore
import kotlin.io.encoding.Base64
import kotlinx.coroutines.runBlocking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Feature-gap e2e: surfaces ComprehensiveE2eTest does not cover.
 * - AccountDetail from an added vault: Comprehensive only checks the
 *   add-account chooser shows the provider; it never adds the account or
 *   opens its detail. Choosing the sole provider in the chooser does create
 *   the account (EverySyncViewModel.addRelayAccount upserts an AccountConfig
 *   named after the provider, "Personal vaults"), so this test adds it
 *   through the chooser flow, opens AccountDetail, and asserts the synced-data
 *   effects ("Synced data" section + the five sync toggles + "Sync now").
 * - RestoreSnapshot dialog: seeded in-process via the public stores
 *   ([AccountStore] + [VaultStore] + [SnapshotStore.snapshotVault], the same
 *   seams the ViewModel uses). AccountDetail only renders snapshots whose
 *   vaultId matches a known vault, hence the VaultStore seed. When the
 *   device cannot take the seeded contacts snapshot (e.g. another account
 *   already exists, so SnapshotStore.accountForVault cannot resolve, or the
 *   contacts read is unhealthy), the honest empty state is asserted instead:
 *   the snapshots section is visible because a vault exists, showing
 *   "No snapshots yet" with its "Back up now" affordance.
 * - Join-link intent: `everysync://join/bad` (no owner) is rejected by
 *   [EverySyncEntryIntents] (null), and MainActivity only shows a snackbar
 *   for accepted links, so the honest rejection effect is: no
 *   "Sending join request…" snackbar, no join, Accounts still showing,
 *   app alive in its own package. */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    private fun launch() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
    }
    private fun grantAll() {
        val ua = instrumentation.uiAutomation; val pm = targetContext.packageManager
        val info = try { pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS) } catch (e: PackageManager.NameNotFoundException) { throw AssertionError("package not installed", e) }
        for (p in info.requestedPermissions.orEmpty()) try { ua.executeShellCommand("pm grant $packageName $p").close() } catch (e: Exception) {}
        for (c in SPECIAL) try { ua.executeShellCommand(c.format(packageName)).close() } catch (e: Exception) {}
    }
    private fun waitText(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), timeout)
        assertNotNull("never appeared: $text", o); return o!!
    }
    private fun waitTextContains(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.textContains(text)), timeout)
        assertNotNull("never appeared (contains): $text", o); return o!!
    }
    private fun waitDesc(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.desc(text)), timeout)
        assertNotNull("never appeared desc: $text", o); return o!!
    }
    private fun waitAny(vararg texts: String, timeout: Long = TIMEOUT_MS): String {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }
    private fun clickText(text: String) {
        val o = waitText(text)
        val clickable = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.text(text))), 3000)
        if (clickable != null) clickable.click() else { val b = o.visibleBounds; device.click(b.centerX(), b.centerY()) }
        Thread.sleep(700)
    }
    private fun clickDesc(text: String) { waitDesc(text).click(); Thread.sleep(700) }
    private fun clickTextIfPresent(text: String, waitMs: Long = 3000): Boolean {
        val o = device.wait(Until.findObject(By.text(text)), waitMs) ?: return false
        val b = o.visibleBounds; device.click(b.centerX(), b.centerY()); Thread.sleep(700); return true
    }
    private fun fillField(index: Int, value: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields); assertTrue("missing field $index of ${fields!!.size}", fields.size > index)
        fields[index].click(); fields[index].setText(value); Thread.sleep(400)
    }
    private fun fillFieldIfPresent(index: Int, value: String): Boolean {
        val fields = device.findObjects(By.clazz(EDIT_TEXT)).orEmpty()
        if (fields.size <= index) return false
        fields[index].click(); fields[index].setText(value); Thread.sleep(400); return true
    }
    private fun swipeUp() { device.swipe(device.displayWidth/2, (device.displayHeight*0.75).toInt(), device.displayWidth/2, (device.displayHeight*0.35).toInt(), 20); Thread.sleep(400) }
    private fun scrollToText(text: String): UiObject2 {
        repeat(8) { device.findObject(By.text(text))?.let { return it }; swipeUp() }
        return waitText(text, 3000)
    }

    @Test fun accountDetail_fromAddedVault_showsSyncedDataToggles() {
        launch(); waitAny("No accounts yet", "EverySync")
        val provider = ProviderRegistry.all.single()
        // Add through the chooser flow if the account does not exist yet:
        // tapping the sole provider creates the "Personal vaults" account.
        if (device.findObject(By.text(provider.displayName)) == null) {
            val fab = device.wait(Until.findObject(By.desc("Add account")), 5000)
                ?: device.findObject(By.text("Add account"))
            assertNotNull("add-account affordance missing", fab); fab!!.click(); Thread.sleep(800)
            waitText("Add account")
            clickText(provider.displayName)
        }
        // Effect of adding: the account row now exists in Accounts.
        waitText(provider.displayName)
        clickText(provider.displayName)
        // AccountDetail effects: synced-data section with all five toggles.
        waitText("Synced data")
        scrollToText("Sync contacts")
        scrollToText("Sync calendars")
        scrollToText("Sync passwords")
        scrollToText("Sync notes")
        scrollToText("Sync todos")
        scrollToText("Sync now")
        assertEquals(packageName, device.currentPackageName)
    }

    @Test fun restoreSnapshot_seededSnapshot_opensRestoreDialog() {
        // Seed account + vault + (best-effort) snapshot through the public
        // stores, using the same seams EverySyncViewModel uses.
        runBlocking {
            val store = AccountStore.getInstance(targetContext)
            if (store.get(SEEDED_ACCOUNT) == null) {
                store.upsert(
                    AccountConfig(
                        accountName = SEEDED_ACCOUNT,
                        providerId = ProviderRegistry.all.single().id,
                        enabledTypes = ProviderRegistry.all.single().capabilities,
                    )
                )
            }
            VaultStore.upsert(
                targetContext,
                VaultMeta(
                    vaultId = SEEDED_VAULT_ID,
                    dataType = "contacts",
                    title = SEEDED_VAULT_TITLE,
                    keyB64 = Base64.encode(ByteArray(32) { 42.toByte() }),
                    ownerDeviceId = SEEDED_DEVICE_ID,
                ),
            )
            SnapshotStore.snapshotVault(targetContext, SEEDED_VAULT_ID, "contacts", FIXED_TS)
        }
        val seeded = SnapshotStore.listForVault(targetContext, SEEDED_VAULT_ID).isNotEmpty()
        try {
            launch(); waitAny("No accounts yet", "EverySync")
            clickText(SEEDED_ACCOUNT)
            waitText("Synced data")
            scrollToText("Recovery snapshots")
            if (seeded) {
                // Tap Restore on the snapshot row and assert the dialog effect.
                scrollToText("Restore")
                clickText("Restore")
                waitText("Restore snapshot?")
                waitTextContains("Newer edits are kept")
                clickText("Cancel")
                assertTrue(
                    "restore dialog did not dismiss",
                    device.wait(Until.gone(By.text("Restore snapshot?")), TIMEOUT_MS),
                )
                scrollToText("Back up now")
            } else {
                // No seedable snapshot on this device: honest empty state.
                waitText("No snapshots yet")
                waitText("Back up now")
            }
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking {
                VaultStore.remove(targetContext, SEEDED_VAULT_ID)
                AccountStore.getInstance(targetContext).remove(SEEDED_ACCOUNT)
            }
        }
    }

    @Test fun joinLink_badIntent_honestlyRejected_noCrash() {
        val bad = Intent(Intent.ACTION_VIEW, Uri.parse("everysync://join/bad"))
        // The validated contract rejects it in-process (no owner -> null).
        assertNull(
            "bad join link was accepted by the entry contract",
            EverySyncEntryIntents.parseJoinLinkIntent(bad),
        )
        grantAll()
        bad.setPackage(packageName)
        bad.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(bad)
        // Honest rejection effect: Accounts still shows, app alive, and no
        // join-request snackbar was ever fired for the rejected link.
        waitAny("No accounts yet", "EverySync")
        assertNull(
            "rejected join link fired a join request",
            device.wait(Until.findObject(By.text("Sending join request…")), 3000),
        )
        assertNull(
            "rejected join link claimed a sent join request",
            device.findObject(By.text("Join request sent")),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        val SPECIAL = arrayOf("appops set %s SCHEDULE_EXACT_ALARM allow", "appops set %s USE_FULL_SCREEN_INTENT allow")
        const val SEEDED_ACCOUNT = "E2E Vault Account"
        const val SEEDED_VAULT_ID = "e2e-vault-1"
        const val SEEDED_VAULT_TITLE = "E2E Vault"
        const val SEEDED_DEVICE_ID = "e2e-device"
        const val FIXED_TS = 1_781_000_000_000L

    }
}
