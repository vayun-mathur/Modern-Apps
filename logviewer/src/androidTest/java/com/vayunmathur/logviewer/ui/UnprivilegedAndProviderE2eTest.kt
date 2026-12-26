package com.vayunmathur.logviewer.ui

import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogDocument
import com.vayunmathur.logviewer.intents.ErrorReportActivity
import com.vayunmathur.logviewer.intents.LogViewerIntents
import com.vayunmathur.logviewer.intents.LogcatActivity
import com.vayunmathur.logviewer.provider.BlobProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.random.Random

/**
 * E2E coverage for unprivileged `READ_LOGS` behavior, invalid intent rejection,
 * and on-device `BlobProvider` `ContentProvider` guarantees:
 * - Unprivileged `LogcatActivity` launch without `READ_LOGS`: never assumes
 *   privileged system-wide logs are readable; asserts honest app-own/empty
 *   display OR clean silent exit, with no crash, permission gate, or hang.
 * - Invalid `ErrorReportActivity` and `LogcatActivity` intents finish cleanly.
 * - `BlobProvider` real `ContentResolver` pipe round-trip (gzip -> gunzip),
 *   URI-special display names, read-only enforcement, and size-cap rejections.
 */
@RunWith(AndroidJUnit4::class)
class UnprivilegedAndProviderE2eTest {
    @Test
    fun unprivilegedLogcat_withoutReadLogs_handlesRestrictedAccessHonestly() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val systemLogTitle = LogViewerE2eHarness.str(R.string.system_log_title)

        // Revoke READ_LOGS so we exercise the unprivileged path honestly.
        LogViewerE2eHarness.revokeReadLogsBestEffort()
        try {
            ActivityScenario.launch<LogcatActivity>(LogViewerE2eHarness.logcatIntent()).use { scenario ->
                val deadline = SystemClock.uptimeMillis() + LogViewerE2eHarness.TIMEOUT_MS
                var settledToViewer = false
                var settledToFinished = false
                while (SystemClock.uptimeMillis() < deadline) {
                    assertNull(
                        "unexpected permission gate under unprivileged logcat",
                        device.findObject(By.text(LogViewerE2eHarness.PERMISSION_GATE_TITLE)),
                    )
                    if (scenario.state == Lifecycle.State.DESTROYED) {
                        settledToFinished = true
                        break
                    }
                    if (device.hasObject(By.text(systemLogTitle))) {
                        settledToViewer = true
                        break
                    }
                    SystemClock.sleep(200L)
                }
                assertTrue(
                    "unprivileged LogcatActivity neither rendered '$systemLogTitle' nor finished cleanly " +
                        "(state=${scenario.state})",
                    settledToViewer || settledToFinished,
                )
                if (settledToViewer) {
                    // On emulators where unprivileged logcat exits 0 with app-own/empty lines,
                    // the viewer stays interactive without assuming privileged system-wide rows.
                    LogViewerE2eHarness.waitDesc(device, LogViewerE2eHarness.DESC_SHARE)
                    assertEquals(packageName, device.currentPackageName)
                }
            }
        } finally {
            LogViewerE2eHarness.grantAllRequestedPermissions()
        }
    }

    @Test
    fun invalidIntents_errorReportAndLogcat_finishCleanlyWithoutCrash() {
        val packageName = LogViewerE2eHarness.packageName()
        val errorComponent = ComponentName(packageName, ErrorReportActivity::class.java.name)
        val logcatComponent = ComponentName(packageName, LogcatActivity::class.java.name)

        LogViewerE2eHarness.grantAllRequestedPermissions()

        val invalidErrorIntents =
            listOf(
                Intent("com.vayunmathur.logviewer.UNKNOWN_ERROR_ACTION").setComponent(errorComponent),
                Intent(LogViewerIntents.ACTION_ERROR_REPORT).setComponent(errorComponent),
                Intent(LogViewerIntents.ACTION_ERROR_REPORT)
                    .setComponent(errorComponent)
                    .putExtra(LogViewerIntents.EXTRA_GZIPPED_MESSAGE, byteArrayOf(1, 2, 3, 4)),
                Intent(Intent.ACTION_APP_ERROR).setComponent(errorComponent),
            )
        for (intent in invalidErrorIntents) {
            ActivityScenario.launch<ErrorReportActivity>(intent).use { scenario ->
                LogViewerE2eHarness.waitDestroyed(scenario)
            }
        }

        val invalidLogcatIntents =
            listOf(
                Intent("com.vayunmathur.logviewer.UNKNOWN_LOGCAT_ACTION").setComponent(logcatComponent),
                Intent(LogViewerIntents.ACTION_PKG_LOGCAT).setComponent(logcatComponent),
                Intent(LogViewerIntents.ACTION_PKG_LOGCAT)
                    .setComponent(logcatComponent)
                    .putExtra(Intent.EXTRA_PACKAGE_NAME, "../bad pkg!"),
                Intent(LogViewerIntents.ACTION_PKG_LOGCAT)
                    .setComponent(logcatComponent)
                    .putExtra(Intent.EXTRA_PACKAGE_NAME, "com.example.uninstalled.logviewer.e2e"),
            )
        for (intent in invalidLogcatIntents) {
            ActivityScenario.launch<LogcatActivity>(intent).use { scenario ->
                LogViewerE2eHarness.waitDestroyed(scenario)
            }
        }
    }

    @Test
    fun blobProvider_roundTripsGzipPipeAndEnforcesReadOnlyAndSizeCaps() {
        val ctx = LogViewerE2eHarness.targetContext()
        val resolver = ctx.contentResolver
        val payload = "type: logcat\nline one deterministic\nline two deterministic\n"
        val specialName = "System log | a#b?c/d 0123456789ab.txt"

        val uri =
            BlobProvider.getUri(specialName) { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
            }

        assertEquals(LogDocument.MIME_TYPE, resolver.getType(uri))

        // Query reports the exact unfractured display name and uncompressed byte length.
        val expectedSize = payload.toByteArray(Charsets.UTF_8).size.toLong()
        val cursor = resolver.query(uri, null, null, null, null)
        assertNotNull("expected cursor for registered blob uri", cursor)
        requireNotNull(cursor).use {
            assertTrue(it.moveToFirst())
            val nameIdx = it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = it.getColumnIndexOrThrow(OpenableColumns.SIZE)
            assertEquals(specialName, it.getString(nameIdx))
            assertEquals(expectedSize, it.getLong(sizeIdx))
        }

        // Real ContentResolver.openInputStream streams decompressed bytes through openPipeHelper.
        val streamed =
            resolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        assertEquals(payload, streamed)

        // Read-only enforcement: write mode, insert, delete, and update are rejected or no-op.
        try {
            resolver.openFileDescriptor(uri, "w")?.close()
            fail("expected SecurityException for write mode on BlobProvider")
        } catch (_: SecurityException) {
            // Expected.
        }
        try {
            resolver.insert(uri, ContentValues())
            fail("expected UnsupportedOperationException for insert on BlobProvider")
        } catch (_: UnsupportedOperationException) {
            // Expected.
        }
        assertEquals(0, resolver.delete(uri, null, null))
        assertEquals(0, resolver.update(uri, ContentValues(), null, null))

        // Unknown URI returns null from query and FileNotFoundException from openInputStream.
        val unknownUri = Uri.parse("content://${ctx.packageName}.BlobProvider/missing_blob_999.txt")
        assertNull(resolver.query(unknownUri, null, null, null, null))
        try {
            resolver.openInputStream(unknownUri)?.close()
            fail("expected FileNotFoundException for unknown BlobProvider uri")
        } catch (_: FileNotFoundException) {
            // Expected.
        }

        // Uncompressed cap enforcement.
        try {
            BlobProvider.getUri("over_uncompressed.txt", maxUncompressedBytes = 16L) { out ->
                out.write("0123456789abcdef_overflow".toByteArray(Charsets.UTF_8))
            }
            fail("expected IOException when exceeding maxUncompressedBytes")
        } catch (_: IOException) {
            // Expected.
        }

        // Compressed cap enforcement using deterministic seeded incompressible bytes.
        val deterministicIncompressible = Random(42).nextBytes(2048)
        try {
            BlobProvider.getUri("over_compressed.txt", maxCompressedBytes = 128) { out ->
                out.write(deterministicIncompressible)
            }
            fail("expected IOException when exceeding maxCompressedBytes")
        } catch (_: IOException) {
            // Expected.
        }
    }
}
