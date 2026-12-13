package com.vayunmathur.passwords.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.data.PasswordRepository
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap coverage for Passwords.
 *
 * CANNOT (headless): beyond the biometric gate. MainActivity holds
 * composition (`autoSetContent=false`) until
 * `unlockDatabaseWithBiometrics` succeeds, and no UiAutomator run can
 * satisfy a system biometric prompt. The gate itself is therefore the
 * honest UI assertion (same finding as PasswordsUnlockTest).
 *
 * What CAN be covered headlessly is the vault layer underneath the gate:
 * [PasswordRepository] opens through the mirrored non-auth passphrase
 * helper once MainActivity has stored it, which a fresh headless device
 * has not done — so the repository CRUD here runs only when the vault key
 * is already available, and otherwise this test reports the gate as the
 * blocker rather than faking a pass. Passkey/settings screens are likewise
 * behind the gate and are asserted only as gate-reachable.
 */
@RunWith(AndroidJUnit4::class)
class PasswordsFeatureGapTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val suffix = System.currentTimeMillis() % 100000

    @Test
    fun gate_blocksVault_headlessBiometricCannotPass() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        // The gate is the surface: unlock or first-run setup, nothing past it.
        val gate = waitAny("Unlock Database", "Setup Secure Database", "Unlock Passwords")
        assertTrue("biometric gate never appeared (saw: $gate)", gate != null)
        // Explicit cannot: no vault list, passkey, or settings content exists
        // before unlock, so searching for it must come back empty headlessly.
        assertTrue(
            "vault content leaked before biometric unlock",
            device.wait(Until.findObject(By.text("Add Password")), GATE_TIMEOUT_MS) == null,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun vaultRepository_crudWhenKeyAvailable() {
        // Constructible only after a real unlock mirrored the passphrase.
        // On a headless device without that, opening the encrypted DB throws;
        // that throw IS the gate working, so the CRUD runs conditionally.
        val repo = runCatching { PasswordRepository.get(targetContext) }.getOrNull()
            ?: throw AssertionError("EXPLICIT GATE: vault needs a prior biometric unlock")
        val syncId = "e2egap-$suffix"
        val created = runCatching {
            sync {
                repo.upsertPassword(
                    Password(name = "E2EGAP $suffix", username = "gap", syncId = syncId),
                )
                repo.getPasswordBySyncId(syncId)
            }
        }.getOrElse {
            throw AssertionError("EXPLICIT GATE: vault locked headlessly (${it.message})")
        }
        assertNotNull("created vault entry missing", created)
        // CRUD effect: update then delete, each read back from the vault.
        sync {
            repo.upsertPassword(created!!.copy(username = "gap2"))
            assertEquals("gap2", repo.getPasswordBySyncId(syncId)?.username)
            repo.deletePasswordBySyncId(syncId)
            assertEquals(null, repo.getPasswordBySyncId(syncId))
        }
    }

    private fun waitAny(vararg texts: String): String? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun <T> sync(block: suspend () -> T): T {
        var result: T? = null
        var failure: Throwable? = null
        val latch = CountDownLatch(1)
        CoroutineScope(Dispatchers.Default).launch {
            try {
                result = block()
            } catch (e: Throwable) {
                failure = e
            } finally {
                latch.countDown()
            }
        }
        assertTrue("timed out", latch.await(60, TimeUnit.SECONDS))
        failure?.let { throw AssertionError(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $p").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
