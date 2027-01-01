package com.vayunmathur.library.util

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.intents.notes.NoteData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class IntentLauncherTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    class RecordingActivity : ComponentActivity() {
        var startedCount: Int = 0
        var throwOnStart: RuntimeException? = null

        override fun startActivity(intent: Intent) {
            startedCount++
            throwOnStart?.let { throw it }
        }
    }

    @Test
    fun resolveTargetStatusDistinguishesMissingAppOutdatedAppAndAvailable() {
        val pkg = "com.vayunmathur.notes"
        val cls = "com.vayunmathur.notes.intents.InsertIntent"
        val pm = context.packageManager
        val shadowPm = Shadows.shadowOf(pm)

        assertEquals(
            IntentTargetStatus.APP_NOT_INSTALLED,
            IntentLauncher.resolveTargetStatus(pm, pkg, cls),
        )

        shadowPm.installPackage(PackageInfo().apply { packageName = pkg })
        assertEquals(
            IntentTargetStatus.ACTIVITY_MISSING,
            IntentLauncher.resolveTargetStatus(pm, pkg, cls),
        )

        shadowPm.addActivityIfNotPresent(ComponentName(pkg, cls))
        assertEquals(
            IntentTargetStatus.AVAILABLE,
            IntentLauncher.resolveTargetStatus(pm, pkg, cls),
        )
    }

    @Test
    fun launchReturnsMissingPackageImmediatelyWithoutCallingStartActivity() =
        runBlocking {
            val activity = Robolectric.buildActivity(RecordingActivity::class.java).create().get()
            val launcher = IntentLauncher(activity)

            val output =
                launcher.launch(
                    context,
                    "com.vayunmathur.notes",
                    "com.vayunmathur.notes.intents.InsertIntent",
                    NoteData.serializer(),
                    NoteData("Title", "Body"),
                )

            assertEquals(IntentLauncher.missingPackageResult("com.vayunmathur.notes"), output)
            assertEquals(0, activity.startedCount)
        }

    @Test
    fun launchReturnsMissingActivityImmediatelyWhenCompanionNeedsUpdate() =
        runBlocking {
            val pkg = "com.vayunmathur.notes"
            val cls = "com.vayunmathur.notes.intents.InsertIntent"
            Shadows.shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = pkg })
            val activity = Robolectric.buildActivity(RecordingActivity::class.java).create().get()
            val launcher = IntentLauncher(activity)

            val output =
                launcher.launch(
                    context,
                    pkg,
                    cls,
                    NoteData.serializer(),
                    NoteData("Title", "Body"),
                )

            assertEquals(IntentLauncher.missingActivityResult(pkg, cls), output)
            assertEquals(0, activity.startedCount)
        }

    @Test
    fun launchConvertsActivityNotFoundExceptionToCleanUnavailableResult() =
        runBlocking {
            val pkg = "com.vayunmathur.notes"
            val cls = "com.vayunmathur.notes.intents.InsertIntent"
            Shadows.shadowOf(context.packageManager).addActivityIfNotPresent(ComponentName(pkg, cls))

            val activity = Robolectric.buildActivity(RecordingActivity::class.java).create().get()
            activity.throwOnStart =
                ActivityNotFoundException(
                    "Unable to find explicit activity class {$pkg/$cls}; " +
                        "have you declared this activity in your AndroidManifest.xml?",
                )
            val launcher = IntentLauncher(activity)

            val deferred =
                CoroutineScope(Dispatchers.Default).async {
                    launcher.launch(
                        context,
                        pkg,
                        cls,
                        NoteData.serializer(),
                        NoteData("Title", "Body"),
                    )
                }
            val deadline = System.currentTimeMillis() + 5_000
            while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertTrue(deferred.isCompleted)
            assertEquals(IntentLauncher.missingActivityResult(pkg, cls), deferred.await())
            assertEquals(1, activity.startedCount)
        }
}
