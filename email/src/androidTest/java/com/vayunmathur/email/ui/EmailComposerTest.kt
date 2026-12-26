package com.vayunmathur.email.ui

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * EML viewer E2E journey:
 * - VIEW an external `.eml` served via `MediaStore.Downloads` (`content://media/...`,
 *   accepted by `EmailIntentContract.parseEmlView`) renders parsed subject, sender,
 *   body, and Forward action without requiring an account.
 * - With a seeded account, tapping Forward from the EML viewer opens Composer
 *   pre-filled with `"Fwd: Journey hello"` and the message body.
 * - Launching VIEW with the app's own `FileProvider` authority is rejected by
 *   `EmailIntentContract` and never renders internal files.
 */
@RunWith(AndroidJUnit4::class)
class EmailComposerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private var insertedEmlUri: Uri? = null

    @Before
    fun setUp() {
        EmailTestHarness.grantAllRequestedPermissions(instrumentation, targetContext)
        EmailTestHarness.resetAppState(targetContext)
    }

    @After
    fun tearDown() {
        insertedEmlUri?.let { uri ->
            runCatching { targetContext.contentResolver.delete(uri, null, null) }
            insertedEmlUri = null
        }
        EmailTestHarness.resetAppState(targetContext)
    }

    @Test
    fun viewEml_showsContentWithForwardAction() {
        val uri = insertExternalEml(TEST_EML)
        launchEmlView(uri)

        assertNotNull(
            "eml subject never rendered; the viewer may have failed to parse",
            device.wait(Until.findObject(By.text(EML_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "eml sender never rendered",
            device.wait(Until.findObject(By.text(EML_FROM)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "eml body never rendered",
            device.wait(Until.findObject(By.textContains(EML_BODY_SNIPPET)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "forward action missing from the viewer",
            device.wait(Until.findObject(By.desc(EmailTestHarness.FORWARD_DESC)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun viewEml_withSeededAccount_forwardOpensPrefilledComposer() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        val uri = insertExternalEml(TEST_EML)
        launchEmlView(uri)

        assertNotNull(
            "eml subject never rendered",
            device.wait(Until.findObject(By.text(EML_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.FORWARD_DESC)

        assertNotNull(
            "composer never opened from EML Forward action",
            device.wait(Until.findObject(By.text(EmailTestHarness.COMPOSE_TITLE)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "forwarded subject not prefilled in composer",
            device.wait(Until.findObject(By.text("Fwd: $EML_SUBJECT")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "forwarded body not prefilled in composer",
            device.wait(Until.findObject(By.textContains(EML_BODY_SNIPPET)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun viewEml_ownFileProviderUri_isRejectedByIntentContract() {
        val dir = File(targetContext.cacheDir, "eml_attachments").apply { mkdirs() }
        val internalEml = File(dir, "blocked_internal.eml")
        internalEml.writeText(TEST_EML)
        val ownUri = FileProvider.getUriForFile(targetContext, "$packageName.fileprovider", internalEml)
        launchEmlView(ownUri)

        // Rejected by EmailIntentContract: app falls through to Add Account gate.
        assertNotNull(
            "rejected own FileProvider URI did not stay on Add Account gate",
            device.wait(
                Until.findObject(By.text(EmailTestHarness.ADD_ACCOUNT_TITLE)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNull(
            "own FileProvider EML must not be rendered",
            device.findObject(By.text(EML_SUBJECT)),
        )
        internalEml.delete()
        assertEquals(packageName, device.currentPackageName)
    }

    private fun insertExternalEml(content: String): Uri {
        val values =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "e2e_journey.eml")
                put(MediaStore.Downloads.MIME_TYPE, "message/rfc822")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        val resolver = targetContext.contentResolver
        val uri =
            requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) {
                "failed to insert EML into MediaStore.Downloads"
            }
        insertedEmlUri = uri
        resolver.openOutputStream(uri)?.use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
        } ?: error("failed to open output stream for $uri")
        val ready = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        resolver.update(uri, ready, null, null)
        return uri
    }

    private fun launchEmlView(uri: Uri) {
        val intent =
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "message/rfc822")
                .setClassName(packageName, "$packageName.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(
                Until.findObject(By.text(EmailTestHarness.PERMISSION_GATE_TITLE)),
                EmailTestHarness.GATE_TIMEOUT_MS,
            ),
        )
    }

    private companion object {
        private const val ACCOUNT_EMAIL = "eml.viewer@example.com"
        private const val EML_FROM = "journey@example.com"
        private const val EML_SUBJECT = "Journey hello"
        private const val EML_BODY_SNIPPET = "Hello from the journey test"
        private const val TEST_EML =
            "From: journey@example.com\n" +
                "To: me@example.com\n" +
                "Subject: Journey hello\n" +
                "Date: Wed, 21 Oct 2026 12:00:00 +0000\n" +
                "Content-Type: text/plain; charset=utf-8\n" +
                "\n" +
                "Hello from the journey test.\n"
    }
}
