package com.vayunmathur.library.rageshake

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.log.CrashCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PostCrashPromptCollectorTest {
    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        PostCrashPrompt.resetForTest()
        File(app.filesDir, "rageshake_last_prompted.txt").delete()
        CrashCapture.lastCrashFile(app.filesDir).delete()
    }

    @Test
    fun isCrashOrAnrExitReasonClassifiesNonCrashReasonsAsFalse() {
        assertTrue(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_CRASH))
        assertTrue(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertTrue(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_ANR))

        assertFalse(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_PACKAGE_UPDATED))
        assertFalse(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE))
        assertFalse(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertFalse(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_USER_STOPPED))
        assertFalse(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_EXIT_SELF))
        assertFalse(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_SIGNALED))
        assertFalse(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertFalse(RageShakeCollectors.isCrashOrAnrExitReason(ApplicationExitInfo.REASON_OTHER))
    }

    @Test
    fun collectExitReasonsRecordsLatestExitAndPreservesFullDiagnosticHistory() {
        val am = app.getSystemService(ActivityManager::class.java)!!
        val shadowAm = Shadows.shadowOf(am)
        // Older crash followed by newer force-stop (USER_REQUESTED).
        shadowAm.addApplicationExitInfo(exitInfo(ApplicationExitInfo.REASON_CRASH, T_CRASH))
        shadowAm.addApplicationExitInfo(exitInfo(ApplicationExitInfo.REASON_USER_REQUESTED, T_NON_CRASH_EXIT))

        val snapshot = RageShakeCollectors.collectExitReasons(app)
        assertTrue("Zip diagnostic report should still flag historical crashes", snapshot.hasCrashOrAnr)
        assertEquals(T_CRASH, snapshot.latestCrashOrAnrMillis)
        assertTrue(snapshot.text.contains("reason=CRASH"))
        assertTrue(snapshot.text.contains("reason=USER_REQUESTED"))
        assertEquals(ApplicationExitInfo.REASON_USER_REQUESTED, snapshot.latestExitReason)
        assertEquals(T_NON_CRASH_EXIT, snapshot.latestExitTimestampMillis)
        assertFalse(snapshot.latestExitWasCrashOrAnr)
    }

    @Test
    fun checkUnseenCrashSuppressesPriorCrashFollowedByUpdateForceStopOrCleanExit() {
        val nonCrashReasons =
            listOf(
                ApplicationExitInfo.REASON_PACKAGE_UPDATED,
                ApplicationExitInfo.REASON_USER_REQUESTED,
                ApplicationExitInfo.REASON_USER_STOPPED,
                ApplicationExitInfo.REASON_EXIT_SELF,
            )
        setLastUpdateTime(T_UPDATE_OLD)
        val am = app.getSystemService(ActivityManager::class.java)!!
        val shadowAm = Shadows.shadowOf(am)
        nonCrashReasons.forEachIndexed { index, reason ->
            setUp()
            val crashTs = T_CRASH + index * 100_000L
            val nonCrashTs = crashTs + 10_000L
            shadowAm.addApplicationExitInfo(exitInfo(ApplicationExitInfo.REASON_CRASH, crashTs))
            shadowAm.addApplicationExitInfo(exitInfo(reason, nonCrashTs))

            val snapshot = RageShakeCollectors.collectExitReasons(app)
            assertEquals(reason, snapshot.latestExitReason)
            assertFalse(snapshot.latestExitWasCrashOrAnr)
            assertFalse(
                "Prompt must be suppressed when latest exit reason=$reason",
                PostCrashPrompt.checkUnseenCrash(app),
            )
        }
    }

    @Test
    fun checkUnseenCrashSuppressesCrashFromBeforeApkUpdate() {
        setLastUpdateTime(T_UPDATE_NEW)
        val am = app.getSystemService(ActivityManager::class.java)!!
        Shadows.shadowOf(am).addApplicationExitInfo(exitInfo(ApplicationExitInfo.REASON_CRASH, T_CRASH))

        assertFalse(PostCrashPrompt.checkUnseenCrash(app))
    }

    @Test
    fun checkUnseenCrashPromptsForCrashAfterLastUpdateAndAfterForceStopIfJvmCrashIsNewer() {
        setLastUpdateTime(T_UPDATE_OLD)
        val am = app.getSystemService(ActivityManager::class.java)!!
        val shadowAm = Shadows.shadowOf(am)
        shadowAm.addApplicationExitInfo(exitInfo(ApplicationExitInfo.REASON_USER_REQUESTED, T_NON_CRASH_EXIT))

        val crashFile = CrashCapture.lastCrashFile(app.filesDir)
        crashFile.parentFile?.mkdirs()
        crashFile.writeText("java.lang.RuntimeException: boom")
        assertTrue(crashFile.setLastModified(T_NEWER_CRASH))

        assertTrue(PostCrashPrompt.checkUnseenCrash(app))
        PostCrashPrompt.resetForTest()
        assertFalse(PostCrashPrompt.checkUnseenCrash(app))
    }

    private fun setLastUpdateTime(timestampMillis: Long) {
        val pkgInfo = app.packageManager.getPackageInfo(app.packageName, 0)
        pkgInfo.lastUpdateTime = timestampMillis
        Shadows.shadowOf(app.packageManager).installPackage(pkgInfo)
    }

    private fun exitInfo(
        reason: Int,
        timestampMillis: Long,
    ): ApplicationExitInfo =
        ShadowActivityManager.ApplicationExitInfoBuilder
            .newBuilder()
            .setReason(reason)
            .setTimestamp(timestampMillis)
            .build()

    private companion object {
        const val T_UPDATE_OLD = 1_700_000_000_000L
        const val T_CRASH = 1_700_000_010_000L
        const val T_NON_CRASH_EXIT = 1_700_000_020_000L
        const val T_NEWER_CRASH = 1_700_000_030_000L
        const val T_UPDATE_NEW = 1_700_000_050_000L
    }
}
