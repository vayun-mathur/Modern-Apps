package com.vayunmathur.securemail.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.securemail.data.MailConfig
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.MailIdentity
import com.vayunmathur.securemail.data.MailRepository
import com.vayunmathur.securemail.data.OutboxMessage
import com.vayunmathur.securemail.data.StoredMessage
import com.vayunmathur.securemail.network.MailSocket
import com.vayunmathur.securemail.platform.IntentState
import com.vayunmathur.securemail.platform.crypto.KeyManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared deterministic UiAutomator harness for `:securemail` instrumentation E2E tests.
 *
 * Uses UiDevice polling (no Espresso/compose-test idle sync) and deterministic fixtures
 * (fixed timestamps, IDs, and key metadata; zero network dependency) so every test is
 * offline-reliable on a headless `Medium_Phone` emulator.
 */
internal class SecureMailE2eHarness {
    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    val targetContext: Context get() = instrumentation.targetContext
    val packageName: String get() = targetContext.packageName
    val repo: MailRepository get() = MailRepository.get(targetContext)

    fun grantAllPermissions() {
        val ua = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
                // Non-runtime or non-grantable permission; gate assertion reports any real blocker.
            } catch (_: IOException) {
                // Shell pipe failed; subsequent assertions surface any missing permission.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                ua.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop absent on this API level.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    fun resetAllState() =
        runBlocking {
            IntentState.navigationRoute = null
            MailSocket.stop()
            KeyManager(targetContext).clear()
            MailConfig(targetContext).clear()
            repo.identityDao().deleteAll()
            repo.messageDao().deleteAllMessages()
            repo.outboxDao().deleteAll()
            repo.keyDao().deleteAll()
        }

    fun seedUnlockedAccount(includeAlias: Boolean = false) =
        runBlocking {
            KeyManager(targetContext).clear()
            MailConfig(targetContext).setIdentity(PRIMARY_ADDRESS, PRIMARY_PUBLIC_ARMOR, PRIMARY_FINGERPRINT)
            repo.identityDao().upsert(
                MailIdentity(
                    address = PRIMARY_ADDRESS,
                    label = "",
                    publicArmor = PRIMARY_PUBLIC_ARMOR,
                    fingerprintHex = PRIMARY_FINGERPRINT,
                    secretArmor = PRIMARY_SECRET_ARMOR,
                    isPrimary = true,
                    disabled = false,
                    createdMillis = BASE_TIME_MS,
                ),
            )
            if (includeAlias) {
                repo.identityDao().upsert(
                    MailIdentity(
                        address = ALIAS_ADDRESS,
                        label = ALIAS_LABEL,
                        publicArmor = ALIAS_PUBLIC_ARMOR,
                        fingerprintHex = ALIAS_FINGERPRINT,
                        secretArmor = ALIAS_SECRET_ARMOR,
                        isPrimary = false,
                        disabled = false,
                        createdMillis = BASE_TIME_MS + 60_000L,
                    ),
                )
            }
        }

    fun seedLockedAccount() =
        runBlocking {
            KeyManager(targetContext).storeKeyPassphrase(TEST_PASSPHRASE)
            KeyManager(targetContext).storeOwnAddress(PRIMARY_ADDRESS)
            MailConfig(targetContext).setIdentity(PRIMARY_ADDRESS, PRIMARY_PUBLIC_ARMOR, PRIMARY_FINGERPRINT)
            repo.identityDao().upsert(
                MailIdentity(
                    address = PRIMARY_ADDRESS,
                    label = "",
                    publicArmor = PRIMARY_PUBLIC_ARMOR,
                    fingerprintHex = PRIMARY_FINGERPRINT,
                    secretArmor = PRIMARY_SECRET_ARMOR,
                    isPrimary = true,
                    disabled = false,
                    createdMillis = BASE_TIME_MS,
                ),
            )
        }

    fun launch() {
        grantAllPermissions()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertGateAbsent()
    }

    fun launchWithIntent(intent: Intent) {
        grantAllPermissions()
        intent.setPackage(packageName)
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertGateAbsent()
    }

    fun launchToInbox(includeAlias: Boolean = false) {
        seedUnlockedAccount(includeAlias = includeAlias)
        launch()
        val seen = waitAnyText("Inbox", "SecureMail locked", "Set up SecureMail")
        assertEquals("expected unlocked inbox after seeded identity, saw $seen", "Inbox", seen)
        waitDesc("Compose message")
    }

    fun assertGateAbsent() {
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_MS),
        )
    }

    fun assertForeground() {
        assertEquals(packageName, device.currentPackageName)
    }

    fun waitText(
        text: String,
        timeout: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(By.text(text))?.let { return it }
            SystemClock.sleep(150)
        }
        clearA11yCache()
        val obj = device.findObject(By.text(text))
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        text: String,
        timeout: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(By.textContains(text))?.let { return it }
            SystemClock.sleep(150)
        }
        clearA11yCache()
        val obj = device.findObject(By.textContains(text))
        assertNotNull("never appeared (contains): $text", obj)
        return obj!!
    }

    fun waitDesc(
        desc: String,
        timeout: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(By.pkg(packageName).desc(desc))?.let { return it }
            SystemClock.sleep(150)
        }
        clearA11yCache()
        val obj = device.findObject(By.pkg(packageName).desc(desc))
        assertNotNull("never appeared desc: $desc", obj)
        return obj!!
    }

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { instrumentation.uiAutomation.clearCache() }
        }
    }

    fun waitAnyText(
        vararg texts: String,
        timeout: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            for (candidate in texts) {
                if (device.findObject(By.text(candidate)) != null) return candidate
            }
            SystemClock.sleep(200)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun waitCondition(
        description: String,
        timeout: Long = TIMEOUT_MS,
        predicate: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (predicate()) return
            SystemClock.sleep(150)
        }
        clearA11yCache()
        assertTrue("timed out waiting for: $description", predicate())
    }

    fun assertTextAbsent(
        text: String,
        waitMs: Long = ABSENT_MS,
    ) {
        clearA11yCache()
        assertTrue(
            "unexpectedly present: $text",
            pollUntilAbsent(waitMs) { device.findObject(By.text(text)) == null },
        )
    }

    fun assertTextContainsAbsent(
        text: String,
        waitMs: Long = ABSENT_MS,
    ) {
        clearA11yCache()
        assertTrue(
            "unexpectedly present (contains): $text",
            pollUntilAbsent(waitMs) { device.findObject(By.textContains(text)) == null },
        )
    }

    private fun pollUntilAbsent(
        waitMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + waitMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (condition()) return true
            SystemClock.sleep(150)
        }
        clearA11yCache()
        return condition()
    }

    fun clickText(text: String) {
        val obj = waitText(text)
        val clickable = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.text(text))), 1_500L)
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        SystemClock.sleep(500)
    }

    fun clickTextContains(text: String) {
        val obj = waitTextContains(text)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(500)
    }

    fun longClickTextContains(text: String) {
        val obj = waitTextContains(text)
        obj.longClick()
        SystemClock.sleep(600)
    }

    fun clickDesc(desc: String) {
        waitDesc(desc).click()
        SystemClock.sleep(500)
    }

    /**
     * Clicks a bottom-navigation tab by label, preferring nodes in the bottom quarter of
     * the display so labels shared with top app bars (such as "Settings") never collide.
     */
    fun clickBottomTab(label: String) {
        val minY = (device.displayHeight * 0.72).toInt()
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            val matches =
                device
                    .findObjects(By.textContains(label))
                    .orEmpty()
                    .filter { it.visibleBounds.centerY() >= minY }
            val exact = matches.firstOrNull { it.text == label } ?: matches.firstOrNull()
            if (exact != null) {
                val bounds = exact.visibleBounds
                device.click(bounds.centerX(), bounds.centerY())
                SystemClock.sleep(500)
                return
            }
            SystemClock.sleep(200)
        }
        clickTextContains(label)
    }

    fun findButtonContainerByText(label: String): UiObject2 {
        waitText(label)
        val direct = device.findObject(By.text(label))
        var cursor: UiObject2? = direct
        while (cursor != null) {
            if (cursor.isClickable) return cursor
            cursor = cursor.parent
        }
        return direct ?: throw AssertionError("button container not found for: $label")
    }

    fun fillField(
        index: Int,
        value: String,
    ) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields)
        assertTrue("missing field $index of ${fields!!.size}", fields.size > index)
        fields[index].click()
        SystemClock.sleep(200)
        fields[index].setText(value)
        SystemClock.sleep(300)
    }

    fun submitFieldEnter(
        index: Int,
        value: String,
    ) {
        fillField(index, value)
        device.pressEnter()
        SystemClock.sleep(500)
    }

    /**
     * Scrolls to a Compose `OutlinedTextField` identified by its label text, focuses it,
     * and sets its value. Works even when the soft keyboard shifts field indices.
     */
    fun fillLabeledField(
        label: String,
        value: String,
    ) {
        val direct =
            device.findObject(By.clazz(EDIT_TEXT).hasDescendant(By.text(label)))
                ?: device.findObject(By.clazz(EDIT_TEXT).text(label))
        if (direct != null) {
            direct.click()
            SystemClock.sleep(200)
            direct.setText(value)
            SystemClock.sleep(300)
            return
        }
        val labelObj = scrollToText(label)
        val bounds = labelObj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(300)
        val focused = device.wait(Until.findObject(By.clazz(EDIT_TEXT).focused(true)), 3_000L)
        assertNotNull("could not focus field labeled: $label", focused)
        focused!!.setText(value)
        SystemClock.sleep(300)
    }

    /**
     * Exits ComposeScreen via Back to trigger `BackHandler` draft save, handling an open
     * soft keyboard cleanly (first Back hides IME if shown; second Back triggers BackHandler).
     */
    fun leaveComposerToSaveDraft() {
        device.pressBack()
        SystemClock.sleep(500)
        if (device.findObject(By.text("Discard")) != null || device.findObject(By.text("Send")) != null) {
            device.pressBack()
            SystemClock.sleep(500)
        }
    }

    fun swipeUp() {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * 0.50).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * 0.18).toInt(),
            18,
        )
        SystemClock.sleep(350)
    }

    fun swipeDown() {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * 0.30).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * 0.75).toInt(),
            18,
        )
        SystemClock.sleep(350)
    }

    fun scrollToText(
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        repeat(maxSwipes) {
            device.findObject(By.text(text))?.let { return it }
            swipeUp()
        }
        return waitText(text, 3_000L)
    }

    fun scrollToTextContains(
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        repeat(maxSwipes) {
            device.findObject(By.textContains(text))?.let { return it }
            swipeUp()
        }
        return waitTextContains(text, 3_000L)
    }

    fun swipeRowRight(textContains: String) {
        val obj = waitTextContains(textContains)
        val y = obj.visibleBounds.centerY()
        val startX = (device.displayWidth * 0.12f).toInt()
        val endX = (device.displayWidth * 0.88f).toInt()
        device.swipe(startX, y, endX, y, 20)
        SystemClock.sleep(600)
    }

    fun swipeRowLeft(textContains: String) {
        val obj = waitTextContains(textContains)
        val y = obj.visibleBounds.centerY()
        val startX = (device.displayWidth * 0.88f).toInt()
        val endX = (device.displayWidth * 0.12f).toInt()
        device.swipe(startX, y, endX, y, 20)
        SystemClock.sleep(600)
    }

    companion object {
        const val TIMEOUT_MS = 25_000L
        const val GATE_MS = 4_000L
        const val ABSENT_MS = 2_000L
        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"

        const val BASE_TIME_MS = 1_700_000_000_000L
        const val TEST_PASSPHRASE = "e2e-test-passphrase-2026"

        const val PRIMARY_ADDRESS = "e2e@maemail.org"
        const val PRIMARY_FINGERPRINT = "A1B2C3D4E5F600112233445566778899AABBCCDD"
        const val PRIMARY_PUBLIC_ARMOR =
            "-----BEGIN PGP PUBLIC KEY BLOCK-----\nE2E-PRIMARY-PUBLIC-KEY\n-----END PGP PUBLIC KEY BLOCK-----"
        const val PRIMARY_SECRET_ARMOR =
            "-----BEGIN PGP PRIVATE KEY BLOCK-----\nE2E-PRIMARY-SECRET-KEY\n-----END PGP PRIVATE KEY BLOCK-----"

        const val ALIAS_ADDRESS = "shop-1234@maemail.org"
        const val ALIAS_LABEL = "Shopping"
        const val ALIAS_FINGERPRINT = "FFEEDDCCBBAA99887766554433221100FFEEDDCC"
        const val ALIAS_PUBLIC_ARMOR =
            "-----BEGIN PGP PUBLIC KEY BLOCK-----\nE2E-ALIAS-PUBLIC-KEY\n-----END PGP PUBLIC KEY BLOCK-----"
        const val ALIAS_SECRET_ARMOR =
            "-----BEGIN PGP PRIVATE KEY BLOCK-----\nE2E-ALIAS-SECRET-KEY\n-----END PGP PRIVATE KEY BLOCK-----"

        const val SIGNER_FINGERPRINT = "11223344556677889900AABBCCDDEEFF11223344"
        const val SIGNER_FINGERPRINT_CHUNKED = "1122 3344 5566 7788 9900 AABB CCDD EEFF 1122 3344"

        const val SENDER_ALICE = "alice@example.org"
        const val SENDER_BOB = "bob@example.org"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )

        fun unencryptedMessage(
            id: String,
            subject: String,
            body: String = "Deterministic body for $id",
            from: String = SENDER_ALICE,
            folder: MailFolder = MailFolder.INBOX,
            isRead: Boolean = false,
            dateMillis: Long = BASE_TIME_MS,
            decryptedHtml: String? = null,
            deliveredTo: String? = null,
        ) = StoredMessage(
            id = id,
            from = from,
            toJson = deliveredTo ?: PRIMARY_ADDRESS,
            dateMillis = dateMillis,
            messageId = id,
            blobBase64 = "",
            decryptedBody = body,
            decryptedSubject = subject,
            verifiedSigner = null,
            unencrypted = true,
            isRead = isRead,
            folder = folder,
            decryptedHtml = decryptedHtml,
            deliveredTo = deliveredTo,
        )

        fun verifiedEncryptedMessage(
            id: String,
            subject: String,
            body: String = "Verified encrypted body for $id",
            from: String = SENDER_ALICE,
            folder: MailFolder = MailFolder.INBOX,
            isRead: Boolean = false,
            dateMillis: Long = BASE_TIME_MS + 10_000L,
            deliveredTo: String? = null,
        ) = StoredMessage(
            id = id,
            from = from,
            toJson = deliveredTo ?: PRIMARY_ADDRESS,
            dateMillis = dateMillis,
            messageId = id,
            blobBase64 = "",
            decryptedBody = body,
            decryptedSubject = subject,
            verifiedSigner = SIGNER_FINGERPRINT,
            unencrypted = false,
            isRead = isRead,
            folder = folder,
            deliveredTo = deliveredTo,
        )

        fun unverifiedEncryptedMessage(
            id: String,
            subject: String,
            body: String = "Unverified encrypted body for $id",
            from: String = SENDER_BOB,
            folder: MailFolder = MailFolder.INBOX,
            isRead: Boolean = false,
            dateMillis: Long = BASE_TIME_MS + 20_000L,
        ) = StoredMessage(
            id = id,
            from = from,
            toJson = PRIMARY_ADDRESS,
            dateMillis = dateMillis,
            messageId = id,
            blobBase64 = "",
            decryptedBody = body,
            decryptedSubject = subject,
            verifiedSigner = null,
            unencrypted = false,
            isRead = isRead,
            folder = folder,
        )

        fun lockedEncryptedMessage(
            id: String,
            from: String = "",
            dateMillis: Long = BASE_TIME_MS + 30_000L,
        ) = StoredMessage(
            id = id,
            from = from,
            toJson = PRIMARY_ADDRESS,
            dateMillis = dateMillis,
            messageId = id,
            blobBase64 = "AA==",
            decryptedBody = null,
            decryptedSubject = null,
            verifiedSigner = null,
            unencrypted = false,
            isRead = false,
            folder = MailFolder.INBOX,
        )

        fun sentMessage(
            id: String,
            subject: String,
            to: String = SENDER_BOB,
            body: String = "Sent body for $id",
            unencrypted: Boolean = false,
            dateMillis: Long = BASE_TIME_MS + 40_000L,
        ) = StoredMessage(
            id = id,
            from = PRIMARY_ADDRESS,
            toJson = to,
            dateMillis = dateMillis,
            messageId = id,
            blobBase64 = "",
            decryptedBody = body,
            decryptedSubject = subject,
            verifiedSigner = null,
            unencrypted = unencrypted,
            isRead = true,
            folder = MailFolder.SENT,
        )

        fun draftMessage(
            id: String,
            subject: String,
            body: String,
            to: List<String> = listOf(SENDER_BOB),
            dateMillis: Long = BASE_TIME_MS + 50_000L,
        ): StoredMessage {
            val toArray = to.joinToString(",") { "\"$it\"" }
            return StoredMessage(
                id = id,
                from = PRIMARY_ADDRESS,
                toJson = """{"to":[$toArray],"cc":[],"bcc":[]}""",
                dateMillis = dateMillis,
                messageId = id,
                blobBase64 = "",
                decryptedBody = body,
                decryptedSubject = subject,
                isRead = true,
                folder = MailFolder.DRAFTS,
            )
        }

        fun outboxEntry(
            to: String = SENDER_BOB,
            subject: String = "Queued Offline Subject",
            body: String = "Queued offline body",
            lastError: String? = "Relay offline",
            attemptCount: Int = 2,
            createdMillis: Long = BASE_TIME_MS + 60_000L,
        ) = OutboxMessage(
            toJson = to,
            subject = subject,
            body = body,
            createdMillis = createdMillis,
            lastError = lastError,
            attemptCount = attemptCount,
            fromAddress = PRIMARY_ADDRESS,
        )
    }
}
