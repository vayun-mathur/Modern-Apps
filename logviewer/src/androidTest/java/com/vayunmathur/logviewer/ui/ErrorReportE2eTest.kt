package com.vayunmathur.logviewer.ui

import android.app.ApplicationErrorReport
import android.content.ComponentName
import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.intents.ErrorReportActivity
import com.vayunmathur.logviewer.intents.LogViewerIntents
import com.vayunmathur.logviewer.platform.LogViewerViewModel
import com.vayunmathur.logviewer.provider.BlobProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for `ErrorReportActivity` flows:
 * - App crash (`ACTION_APP_ERROR` + `TYPE_CRASH` + `EXTRA_TEXT` + multi-line scrolling)
 * - Native crash tombstone body (register stripping, keeping signal/abort/backtrace)
 * - ANR report (`ACTION_APP_ERROR` + `TYPE_ANR`)
 * - System crash report (`ACTION_ERROR_REPORT` + `EXTRA_SHOW_REPORT_BUTTON` -> Copy + tracker)
 * - Crash -> app-log jump (`Show log` -> `LogcatActivity` -> Back)
 * - Error state (`EXTRA_PREFER_TEXT_TOMBSTONE` path-traversal rejection -> `ErrorState`)
 * - Save failure `StackTraceDialog` / `StackTraceSidePanel` (Close + Copy to clipboard)
 */
@RunWith(AndroidJUnit4::class)
class ErrorReportE2eTest {
    @Test
    fun appError_javaCrash_rendersHeaderStackTraceExtraTextAndScrolls() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val expectedTitle =
            LogViewerE2eHarness.str(
                R.string.error_report_title,
                LogViewerE2eHarness.str(R.string.app_name),
            )
        val longTrace =
            buildString {
                append("java.lang.RuntimeException: LV_JAVA_CRASH_HEAD\n")
                for (i in 1..60) {
                    append("\tat com.example.Sample.frame$i(Sample.kt:$i)\n")
                }
                append("\tat com.example.Sample.LV_JAVA_CRASH_TAIL(Sample.kt:999)\n")
            }

        LogViewerE2eHarness.grantAllRequestedPermissions()

        val intent =
            appErrorIntent(crashReport(packageName, longTrace))
                .putExtra(Intent.EXTRA_TEXT, "senderNote: LV_EXTRA_NOTE_101")

        ActivityScenario.launch<ErrorReportActivity>(intent).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, expectedTitle)
            // ErrorReport opens at top (scrollToBottom = false): header and head frame are visible.
            LogViewerE2eHarness.waitTextContains(device, "type: crash")
            LogViewerE2eHarness.waitTextContains(device, "senderNote: LV_EXTRA_NOTE_101")
            LogViewerE2eHarness.waitTextContains(device, "LV_JAVA_CRASH_HEAD")

            // Bottom bar offers Show log (sourcePackage present), not Report or More info.
            LogViewerE2eHarness.waitText(device, LogViewerE2eHarness.str(R.string.action_show_log))
            assertNull(
                "Report button should be hidden when EXTRA_SHOW_REPORT_BUTTON is false",
                device.wait(Until.findObject(By.text(LogViewerE2eHarness.str(R.string.action_report))), 500L),
            )
            assertNull(
                "More info should be hidden without a matching /data/tombstones file",
                device.wait(Until.findObject(By.text(LogViewerE2eHarness.str(R.string.action_more_info))), 500L),
            )

            // Scroll to the tail of the 60-frame trace and confirm it renders.
            LogViewerE2eHarness.scrollUntilTextContains(device, "LV_JAVA_CRASH_TAIL", maxSwipes = 12)
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun appError_nativeCrashTombstone_stripsRegistersKeepsSignalAbortAndBacktrace() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val expectedTitle =
            LogViewerE2eHarness.str(
                R.string.error_report_title,
                LogViewerE2eHarness.str(R.string.app_name),
            )
        val nativeTrace =
            buildString {
                append("*** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***\n")
                append("Build fingerprint: 'deterministic/test/build:16/TEST/1:user/release-keys'\n")
                append("Timestamp: 2026-01-01 00:00:00+0000\n")
                append("Process uptime: 4s\n")
                append("signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0\n")
                append("Abort message: 'LV_NATIVE_ABORT_303'\n")
                append("    x0 0000000000000000 x1 1111111111111111\n")
                append("memory near x0: LV_STRIPPED_REGISTER_DUMP\n")
                append("backtrace:\n")
                append("      #00 pc 00001234  /system/lib64/libc.so (LV_BACKTRACE_FRAME_0)\n")
                append("      #01 pc 00005678  /app/libsample.so (LV_BACKTRACE_FRAME_1)\n")
            }

        LogViewerE2eHarness.grantAllRequestedPermissions()

        ActivityScenario.launch<ErrorReportActivity>(appErrorIntent(crashReport(packageName, nativeTrace))).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, expectedTitle)
            LogViewerE2eHarness.waitTextContains(device, "signal 11 (SIGSEGV)")
            LogViewerE2eHarness.waitTextContains(device, "LV_NATIVE_ABORT_303")
            LogViewerE2eHarness.waitTextContains(device, "backtrace:")
            LogViewerE2eHarness.waitTextContains(device, "LV_BACKTRACE_FRAME_0")
            assertNull(
                "register dump before backtrace should have been stripped",
                device.wait(Until.findObject(By.textContains("LV_STRIPPED_REGISTER_DUMP")), 800L),
            )
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun appError_anrReport_rendersAnrHeaderAndDump() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val expectedTitle =
            LogViewerE2eHarness.str(
                R.string.error_report_title,
                LogViewerE2eHarness.str(R.string.app_name),
            )
        val report =
            ApplicationErrorReport().apply {
                type = ApplicationErrorReport.TYPE_ANR
                this.packageName = packageName
                processName = packageName
                anrInfo =
                    ApplicationErrorReport.AnrInfo().apply {
                        activity = "com.vayunmathur.logviewer.SampleAnrActivity"
                        cause = "LV_ANR_CAUSE_TIMEOUT_404"
                        info = "LV_ANR_EXTRA_INFO_404"
                    }
            }

        LogViewerE2eHarness.grantAllRequestedPermissions()

        ActivityScenario.launch<ErrorReportActivity>(appErrorIntent(report)).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, expectedTitle)
            LogViewerE2eHarness.waitTextContains(device, "type: ANR")
            LogViewerE2eHarness.waitTextContains(device, "AnrInfo dump:")
            LogViewerE2eHarness.waitTextContains(device, "LV_ANR_CAUSE_TIMEOUT_404")
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun systemCrash_withReportButton_copiesToClipboard() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val reportLabel = LogViewerE2eHarness.str(R.string.action_report)
        val showLogLabel = LogViewerE2eHarness.str(R.string.action_show_log)

        LogViewerE2eHarness.grantAllRequestedPermissions()
        LogViewerE2eHarness.clearClipboard()

        val intent =
            LogViewerE2eHarness.errorReportIntent(
                message = "FATAL EXCEPTION IN SYSTEM PROCESS\nLV_SYSTEM_CRASH_505",
                title = "System server crash",
                errorType = "system_server_crash",
                showReportButton = true,
                sourcePackage = packageName,
            )

        ActivityScenario.launch<ErrorReportActivity>(intent).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, "System server crash")
            LogViewerE2eHarness.waitTextContains(device, "type: system_server_crash")
            LogViewerE2eHarness.waitTextContains(device, "LV_SYSTEM_CRASH_505")
            LogViewerE2eHarness.waitText(device, reportLabel)
            LogViewerE2eHarness.waitText(device, showLogLabel)

            // Tapping Report copies the report first, then attempts ACTION_VIEW to the issue tracker.
            LogViewerE2eHarness.clickText(device, reportLabel)
            device.wait(
                Until.hasObject(By.text(LogViewerE2eHarness.str(R.string.error_no_app_opens_issue_tracker))),
                1_500L,
            )
            // Return focus to Log Viewer before reading ClipboardManager (API 29+ focus gate).
            LogViewerE2eHarness.returnToPackage(device, packageName)
            LogViewerE2eHarness.waitText(device, "System server crash")

            val clip = LogViewerE2eHarness.waitClipboardContains("LV_SYSTEM_CRASH_505")
            assertTrue("expected type: system_server_crash in clipboard", clip.contains("type: system_server_crash"))
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun errorReport_showLog_jumpsToAppLogcatAndBackReturns() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val appName = LogViewerE2eHarness.str(R.string.app_name)
        val reportTitle = LogViewerE2eHarness.str(R.string.error_report_title, appName)
        val appLogTitle = LogViewerE2eHarness.str(R.string.app_log_title, appName)

        LogViewerE2eHarness.grantAllRequestedPermissions()

        val intent =
            LogViewerE2eHarness.errorReportIntent(
                message = "java.lang.AssertionError: LV_JUMP_TO_LOG_606",
                errorType = "crash",
                sourcePackage = packageName,
            )

        ActivityScenario.launch<ErrorReportActivity>(intent).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, reportTitle)
            LogViewerE2eHarness.clickText(device, LogViewerE2eHarness.str(R.string.action_show_log))

            // LogcatActivity opens scoped to the crashed app's package.
            LogViewerE2eHarness.waitText(device, appLogTitle)
            LogViewerE2eHarness.waitDesc(device, LogViewerE2eHarness.DESC_SEARCH)

            // Back returns to the originating error report.
            device.pressBack()
            LogViewerE2eHarness.waitText(device, reportTitle)
            LogViewerE2eHarness.waitTextContains(device, "LV_JUMP_TO_LOG_606")
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun errorReport_disallowedTombstonePath_showsErrorStateAndStaysOpen() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val errorMessage = LogViewerE2eHarness.str(R.string.toast_unable_to_show_more_info)

        LogViewerE2eHarness.grantAllRequestedPermissions()

        // Path traversal outside /data/tombstones with EXTRA_PREFER_TEXT_TOMBSTONE must be
        // rejected and rendered as ErrorState without closing the window or showing the Share FAB.
        val intent =
            Intent(LogViewerIntents.ACTION_ERROR_REPORT)
                .setComponent(ComponentName(packageName, ErrorReportActivity::class.java.name))
                .putExtra(LogViewerIntents.EXTRA_PREFER_TEXT_TOMBSTONE, true)
                .putExtra(LogViewerIntents.EXTRA_TEXT_TOMBSTONE_FILE_PATH, "/data/tombstones/../system/build.prop")
                .putExtra(LogViewerIntents.EXTRA_TEXT_TOMBSTONE_LAST_MODIFIED_TIME, 1_700_000_000_000L)

        ActivityScenario.launch<ErrorReportActivity>(intent).use {
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, errorMessage)
            assertNull(
                "Share FAB must not appear in unavailable error state",
                device.wait(Until.findObject(By.desc(LogViewerE2eHarness.DESC_SHARE)), 800L),
            )
            assertEquals(packageName, device.currentPackageName)
        }
    }

    @Test
    fun errorReport_saveFailure_showsStackTraceDialog_closeAndCopy() {
        val device = LogViewerE2eHarness.device()
        val packageName = LogViewerE2eHarness.packageName()
        val dialogTitle = LogViewerE2eHarness.str(R.string.unable_to_save_file)
        val closeLabel = LogViewerE2eHarness.str(R.string.close)
        val copyLabel = LogViewerE2eHarness.str(R.string.copy)
        val copiedMessage = LogViewerE2eHarness.str(R.string.copied_to_clipboard)

        LogViewerE2eHarness.grantAllRequestedPermissions()
        LogViewerE2eHarness.clearClipboard()

        // A real BlobProvider URI rejects write mode ("w") with SecurityException, exercising
        // the full ViewModel.save() -> StackTraceDialog / StackTraceSidePanel UI path.
        val readOnlyUri =
            BlobProvider.getUri("lv_readonly_save_target.txt") { out ->
                out.write("seed".toByteArray(Charsets.UTF_8))
            }
        val intent =
            LogViewerE2eHarness.errorReportIntent(
                message = "LV_SAVE_FAILURE_BASE_707",
                title = "Save Failure Report",
                errorType = "crash",
            )

        ActivityScenario.launch<ErrorReportActivity>(intent).use { scenario ->
            LogViewerE2eHarness.assertGateAbsent(device)
            LogViewerE2eHarness.waitText(device, "Save Failure Report")

            // Trigger save failure -> StackTraceDialog appears; Close dismisses without copying.
            scenario.onActivity { activity ->
                ViewModelProvider(activity)[LogViewerViewModel::class.java].save(readOnlyUri)
            }
            LogViewerE2eHarness.waitText(device, dialogTitle)
            LogViewerE2eHarness.waitTextContains(device, "SecurityException")
            LogViewerE2eHarness.clickText(device, closeLabel)
            LogViewerE2eHarness.waitTextGone(device, dialogTitle)

            // Trigger again -> Copy places the stack trace on ClipboardManager and dismisses.
            scenario.onActivity { activity ->
                ViewModelProvider(activity)[LogViewerViewModel::class.java].save(readOnlyUri)
            }
            LogViewerE2eHarness.waitText(device, dialogTitle)
            LogViewerE2eHarness.clickText(device, copyLabel)
            LogViewerE2eHarness.waitTextGone(device, dialogTitle)
            LogViewerE2eHarness.waitText(device, copiedMessage)

            val clip = LogViewerE2eHarness.waitClipboardContains("SecurityException")
            assertTrue("expected read-only reason in copied trace", clip.contains("read-only"))
            assertEquals(packageName, device.currentPackageName)
        }
    }

    private fun appErrorIntent(report: ApplicationErrorReport): Intent =
        Intent(Intent.ACTION_APP_ERROR)
            .setComponent(ComponentName(LogViewerE2eHarness.packageName(), ErrorReportActivity::class.java.name))
            .putExtra(Intent.EXTRA_BUG_REPORT, report)

    private fun crashReport(
        pkg: String,
        stackTrace: String,
    ): ApplicationErrorReport =
        ApplicationErrorReport().apply {
            type = ApplicationErrorReport.TYPE_CRASH
            packageName = pkg
            processName = pkg
            crashInfo =
                ApplicationErrorReport.CrashInfo().apply {
                    this.stackTrace = stackTrace
                    throwClassName = "java.lang.RuntimeException"
                    throwFileName = "Sample.kt"
                    throwLineNumber = 1
                    throwMethodName = "frame1"
                }
        }
}
