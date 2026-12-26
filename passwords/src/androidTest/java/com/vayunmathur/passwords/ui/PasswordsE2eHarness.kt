package com.vayunmathur.passwords.ui

import android.app.Instrumentation
import android.app.KeyguardManager
import android.app.UiAutomation
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.passwords.Navigation
import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.platform.PasswordsViewModel
import com.vayunmathur.passwords.platform.PasswordsViewModelFactory
import com.vayunmathur.passwords.sync.KdbxPasswordHelper
import com.vayunmathur.passwords.sync.KdbxSyncScheduler
import com.vayunmathur.passwords.sync.KdbxSyncSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Shared deterministic E2E test harness for `:passwords` instrumented tests.
 *
 * Uses [UiDevice] polling with [SystemClock.uptimeMillis] deadlines (never wall
 * clocks or Espresso compose-rule idle sync, whose hidden InputManager
 * reflection crashes on current Android releases).
 */
internal object PasswordsE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 4_000L
    const val GATE_TIMEOUT_MS = 4_000L
    const val LOCK_TIMEOUT_MS = 15_000L
    const val POLL_MS = 150L
    const val SETTLE_MS = 350L

    const val FIXED_TIME_MS = 1_768_651_200_000L
    const val FIXED_CREATED_MS = 1_760_000_000_000L
    const val FIXED_LAST_USED_MS = 1_768_600_000_000L
    const val TEST_PIN = "1111"
    const val TEST_TOTP_SECRET = "JBSWY3DPEHPK3PXP"
    const val TEST_KDBX_PASSPHRASE = "kdbx-master-2026"

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val SETUP_PROMPT_TITLE = "Setup Secure Database"
    const val UNLOCK_PROMPT_TITLE = "Unlock Database"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    val instrumentation: Instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    val device: UiDevice
        get() = UiDevice.getInstance(instrumentation)

    val targetContext: Context
        get() = instrumentation.targetContext

    val packageName: String
        get() = targetContext.packageName

    fun samplePassword(
        name: String = "GitHub",
        username: String = "octocat",
        email: String = "octo@example.com",
        password: String = "Hunter2!Secret",
        note: String = "Primary dev account",
        totpSecret: String? = TEST_TOTP_SECRET,
        websites: List<String> = listOf("github.com", "https://gist.github.com"),
        syncId: String = "e2e00000000000000000000000000001",
    ): Password =
        Password(
            name = name,
            username = username,
            email = email,
            password = password,
            note = note,
            totpSecret = totpSecret,
            websites = websites,
            syncId = syncId,
            updatedAt = FIXED_TIME_MS,
        )

    fun samplePasskey(
        rpId: String = "github.com",
        rpName: String = "GitHub Passkey",
        credentialId: String = "cred_github_0123456789abcdef_long",
        userId: String = "dXNlci1vY3RvY2F0",
        userName: String = "octocat",
        userDisplayName: String = "The Octocat",
        linkedPasswordSyncId: String? = null,
        syncId: String = "e2e00000000000000000000000000101",
    ): Passkey =
        Passkey(
            rpId = rpId,
            rpName = rpName,
            credentialId = credentialId,
            userId = userId,
            userName = userName,
            userDisplayName = userDisplayName,
            privateKeyBytes = ByteArray(32) { idx -> (idx + 1).toByte() },
            creationTime = FIXED_CREATED_MS,
            lastUsedTime = FIXED_LAST_USED_MS,
            signCount = 3,
            linkedPasswordSyncId = linkedPasswordSyncId,
            syncId = syncId,
            updatedAt = FIXED_TIME_MS,
        )

    fun shell(command: String) {
        try {
            ParcelFileDescriptor
                .AutoCloseInputStream(
                    instrumentation.uiAutomation.executeShellCommand(command),
                ).use { it.readBytes() }
        } catch (_: SecurityException) {
            // Unavailable on this build/device; caller assertions observe actual state.
        } catch (_: IOException) {
            // Shell pipe error; caller assertions observe actual state.
        }
    }

    fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation = instrumentation.uiAutomation,
        packageManager: PackageManager = targetContext.packageManager,
        pkg: String = packageName,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
                // Not a headlessly grantable permission.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop missing on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    /**
     * Ensures the headless emulator has a screen lock enrolled so
     * `BiometricManager.canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)`
     * succeeds and `MainActivity` reaches the system biometric prompt instead of
     * immediately finishing with `BIOMETRIC_ERROR_NONE_ENROLLED`. Clears the PIN
     * in `finally` only when this helper created it.
     */
    fun withSecureLockScreen(block: () -> Unit) {
        val ctx = targetContext
        val keyguard = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val biometricManager = BiometricManager.from(ctx)
        val authenticators =
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        var createdPin = false
        if (!keyguard.isDeviceSecure) {
            shell("locksettings clear --old $TEST_PIN")
            shell("locksettings set-pin $TEST_PIN")
            createdPin = true
            val secured =
                waitUntil(LOCK_TIMEOUT_MS) {
                    keyguard.isDeviceSecure &&
                        biometricManager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
                }
            assertTrue("lock screen never became secure after set-pin", secured)
        }
        try {
            block()
        } finally {
            if (createdPin) {
                shell("locksettings clear --old $TEST_PIN")
                waitUntil(LOCK_TIMEOUT_MS) { !keyguard.isDeviceSecure }
            }
        }
    }

    fun launchMainActivity() {
        grantAllRequestedPermissions()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    fun <T> syncIo(block: suspend () -> T): T {
        var result: T? = null
        var failure: Throwable? = null
        val latch = CountDownLatch(1)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                result = block()
            } catch (e: Throwable) {
                failure = e
            } finally {
                latch.countDown()
            }
        }
        assertTrue("IO block timed out", latch.await(60, TimeUnit.SECONDS))
        failure?.let { throw AssertionError(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    /** Clears all vault rows, sync snapshots, KDBX sync settings, and stored KDBX vault password. */
    fun resetVaultAndSettings(context: Context = targetContext) {
        KdbxSyncScheduler.cancel(context)
        KdbxPasswordHelper(context).deleteKey()
        KdbxPasswordHelper.notifyChanged()
        syncIo {
            val repo = PasswordRepository.get(context)
            repo.deleteAllPasswords()
            repo.deleteAllPasskeys()
            repo.snapshots.deleteAll()
            KdbxSyncSettings.setEnabled(context, false)
            KdbxSyncSettings.resetForNewDocument(context, "")
        }
    }

    /**
     * Launches the unlocked `Navigation(PasswordsViewModel)` hierarchy inside the
     * `dev`-manifest-registered [ComponentActivity], backed by the real encrypted
     * SQLCipher [PasswordRepository], real [PasswordsViewModel], real DataStore,
     * and real native KDBX bridge — allowing full UiAutomator E2E coverage of
     * every unlocked screen, dialog, and user action on headless `Medium_Phone`
     * while leaving `MainActivity`'s biometric gate intact.
     */
    fun launchUnlockedVault(
        expectedVisibleText: String? = null,
        block: (ActivityScenario<ComponentActivity>, UiDevice, PasswordsViewModel) -> Unit,
    ) {
        grantAllRequestedPermissions()
        var viewModelRef: PasswordsViewModel? = null
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.enableEdgeToEdge()
                NetworkClient.init(activity, TrustBundle.FIRST_PARTY)
                val vm =
                    ViewModelProvider(
                        activity,
                        PasswordsViewModelFactory(activity.application, PasswordRepository.get(activity.application)),
                    )[PasswordsViewModel::class.java]
                viewModelRef = vm
                activity.setContent {
                    DynamicTheme {
                        OfflineAware {
                            Navigation(vm)
                        }
                    }
                }
            }
            val vm = requireNotNull(viewModelRef) { "PasswordsViewModel was not created" }
            assertTrue(
                "vault never finished initial load (hasLoaded remained false)",
                waitUntil(CONTENT_TIMEOUT_MS) { vm.hasLoaded.value },
            )
            waitText("Search")
            if (expectedVisibleText != null) {
                waitText(expectedVisibleText)
            }
            block(scenario, device, vm)
        }
    }

    fun clearA11yCache() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    /**
     * Checks enabled state on a Material3 button/icon-button control, walking up to its
     * clickable ancestor (which carries `enabled=false` while inner text/icon nodes stay enabled).
     */
    fun isControlEnabled(node: UiObject2?): Boolean {
        var cur = node ?: return false
        repeat(4) {
            if (!cur.isEnabled) return false
            if (cur.isClickable) return true
            cur = cur.parent ?: return true
        }
        return true
    }

    /**
     * Asserts the app is gated behind the system BiometricPrompt overlay (hosted by
     * `com.android.systemui` on Android 16) rather than having crashed to launcher.
     */
    fun assertBiometricGateForeground() {
        val current = device.currentPackageName
        assertTrue(
            "expected app ($packageName) or SystemUI biometric prompt in foreground, got '$current'",
            current == packageName || current == "com.android.systemui",
        )
    }

    fun waitUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (condition()) return true
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        return condition()
    }

    fun waitText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(By.text(text))?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        val found = device.findObject(By.text(text))
        assertNotNull("expected text '$text' never appeared", found)
        return found!!
    }

    fun waitTextContains(
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(By.textContains(part))?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        val found = device.findObject(By.textContains(part))
        assertNotNull("expected text containing '$part' never appeared", found)
        return found!!
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val selector = if (desc == "Back") By.pkg(packageName).desc(desc) else By.desc(desc)
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        val found = device.findObject(selector)
        assertNotNull("expected desc '$desc' never appeared", found)
        return found!!
    }

    fun waitDescContains(
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(By.descContains(part))?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        val found = device.findObject(By.descContains(part))
        assertNotNull("expected desc containing '$part' never appeared", found)
        return found!!
    }

    fun waitAnyText(
        vararg texts: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            for (t in texts) {
                if (device.findObject(By.text(t)) != null) return t
            }
            SystemClock.sleep(POLL_MS)
        }
        return null
    }

    fun assertTextGone(
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        val gone = waitUntil(timeoutMs) { device.findObject(By.text(text)) == null }
        assertTrue("expected text '$text' to disappear, but it is still visible", gone)
    }

    fun clickText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = waitText(text, timeoutMs)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = waitDesc(desc, timeoutMs)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickDescContains(
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = waitDescContains(part, timeoutMs)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    fun swipeDownContent() {
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w / 2, (h * 0.78).toInt(), w / 2, (h * 0.28).toInt(), 18)
        SystemClock.sleep(SETTLE_MS)
    }

    fun swipeUpContent() {
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w / 2, (h * 0.28).toInt(), w / 2, (h * 0.78).toInt(), 18)
        SystemClock.sleep(SETTLE_MS)
    }

    fun scrollToText(
        text: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        clearA11yCache()
        device.findObject(By.text(text))?.let { return it }
        repeat(maxSwipes) {
            swipeDownContent()
            clearA11yCache()
            device.findObject(By.text(text))?.let { return it }
        }
        repeat(maxSwipes * 2) {
            swipeUpContent()
            clearA11yCache()
            device.findObject(By.text(text))?.let { return it }
        }
        return waitText(text, SHORT_TIMEOUT_MS)
    }

    fun scrollToTextContains(
        part: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        clearA11yCache()
        device.findObject(By.textContains(part))?.let { return it }
        repeat(maxSwipes) {
            swipeDownContent()
            clearA11yCache()
            device.findObject(By.textContains(part))?.let { return it }
        }
        repeat(maxSwipes * 2) {
            swipeUpContent()
            clearA11yCache()
            device.findObject(By.textContains(part))?.let { return it }
        }
        return waitTextContains(part, SHORT_TIMEOUT_MS)
    }

    fun scrollToDescContains(
        part: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        clearA11yCache()
        device.findObject(By.descContains(part))?.let { return it }
        repeat(maxSwipes) {
            swipeDownContent()
            clearA11yCache()
            device.findObject(By.descContains(part))?.let { return it }
        }
        repeat(maxSwipes * 2) {
            swipeUpContent()
            clearA11yCache()
            device.findObject(By.descContains(part))?.let { return it }
        }
        return waitDescContains(part, SHORT_TIMEOUT_MS)
    }

    /**
     * Locates a Compose `OutlinedTextField` / `LabeledTextField` /
     * `SearchBarInputField` by its visible label or placeholder text and sets its
     * value via Accessibility `ACTION_SET_TEXT` without opening the soft IME.
     */
    fun setFieldByLabel(
        label: String,
        value: String,
    ) {
        val field = findEditTextByLabel(label)
        assertNotNull("could not locate EditText for label '$label'", field)
        field!!.text = value
        SystemClock.sleep(SETTLE_MS)
    }

    fun findEditTextByLabel(label: String): UiObject2? {
        scrollToText(label)
        device.findObject(By.clazz(EDIT_TEXT_CLASS).hasDescendant(By.text(label)))?.let { return it }
        val fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS)).orEmpty()
        fields.firstOrNull { it.text == label }?.let { return it }
        val labelObj = device.findObject(By.text(label)) ?: return null
        val labelBounds = labelObj.visibleBounds
        return fields
            .filter { field ->
                val b = field.visibleBounds
                kotlin.math.abs(b.centerY() - labelBounds.centerY()) < 220
            }.minByOrNull { field ->
                kotlin.math.abs(field.visibleBounds.centerY() - labelBounds.centerY())
            }
    }

    fun readClipboardText(context: Context = targetContext): String? {
        var text: String? = null
        instrumentation.runOnMainSync {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            text =
                clipboard.primaryClip
                    ?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)
                    ?.coerceToText(context)
                    ?.toString()
        }
        return text
    }

    fun clearClipboard(context: Context = targetContext) {
        instrumentation.runOnMainSync {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.clearPrimaryClip()
        }
    }
}
