package com.vayunmathur.clock.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.clock.MainActivity
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.library.wearlink.clock.WearClockSnapshot
import com.vayunmathur.library.wearlink.clock.WearWorldClock
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Verifies the watch Clock's four standalone, disconnected launcher entries
 * (Clock + World clock, Alarm, Timer, Stopwatch): manifest split between phone
 * (`src/main`) and watch (`src/watch`), distinct task affinities and icons,
 * independent activity launch/back behaviour, and `MainActivity` watch intent
 * forwarding.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class WearStandaloneLaunchersTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @get:Rule
    val rule = createComposeRule()

    @Before
    fun setUp() {
        WearClockStore.resetForTest()
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        WearClockStore.resetForTest()
    }

    @Test
    fun alarmRouteHasOnlyListAndDetail() {
        val detail: WearAlarmRoute = WearAlarmRoute.Detail(alarmId = 42L)
        assertTrue(detail is WearAlarmRoute.Detail)
        assertEquals(42L, detail.alarmId)
        assertNotEquals<WearAlarmRoute>(WearAlarmRoute.List, detail)
    }

    @Test
    fun phoneManifestHasSingleLauncherAndWatchOverlayHasFourDisconnectedLaunchers() {
        val clockDir = findClockModuleDir()
        val mainDoc = parseXml(File(clockDir, "src/main/AndroidManifest.xml"))
        val watchDoc = parseXml(File(clockDir, "src/watch/AndroidManifest.xml"))

        val mainLaunchers = launcherActivities(mainDoc)
        assertEquals(listOf(".MainActivity"), mainLaunchers.map { it.name })

        val watchLaunchers = launcherActivities(watchDoc)
        assertEquals(
            listOf(
                ".ui.WearMainActivity",
                ".ui.WearAlarmActivity",
                ".ui.WearTimerActivity",
                ".ui.WearStopwatchActivity",
            ),
            watchLaunchers.map { it.name },
        )
        // MainActivity must not carry LAUNCHER in the watch overlay.
        assertFalse(watchLaunchers.any { it.name == ".MainActivity" })

        // Every watch launcher entry must have its own distinct taskAffinity,
        // singleTask launchMode, distinct label, and distinct adaptive icon.
        val affinities = watchLaunchers.map { it.taskAffinity }.toSet()
        assertEquals(4, affinities.size, "Watch launchers must have 4 distinct taskAffinities")
        assertTrue(affinities.all { it.isNotBlank() })
        assertTrue(watchLaunchers.all { it.launchMode == "singleTask" })
        assertEquals(4, watchLaunchers.map { it.icon }.toSet().size)
        assertEquals(4, watchLaunchers.map { it.label }.toSet().size)
    }

    @Test
    fun clockActivityRendersClockAndWorldClockOnlyAndExitsOnBack() {
        WearClockStore.get(ctx).setSnapshot(
            WearClockSnapshot(
                generatedAtMillis = 1_000L,
                worldClocks = listOf(WearWorldClock("Tokyo", "Asia/Tokyo")),
            ),
        )
        ActivityScenario.launch(WearMainActivity::class.java).use { scenario ->
            assertEquals(0, rule.onAllNodesWithText("World clock").fetchSemanticsNodes().size)
            rule.onNodeWithText("Tokyo").assertExists()
            assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_alarms)).fetchSemanticsNodes().size)
            assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_timers)).fetchSemanticsNodes().size)
            assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_stopwatch)).fetchSemanticsNodes().size)
            scenario.onActivity { activity ->
                activity.onBackPressedDispatcher.onBackPressed()
                assertTrue(activity.isFinishing)
            }
        }
    }

    @Test
    fun alarmActivityIsStandaloneAndExitsFromRootOnBack() {
        ActivityScenario.launch(WearAlarmActivity::class.java).use { scenario ->
            rule.onNodeWithText(ctx.getString(R.string.wear_alarms)).assertExists()
            assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_timers)).fetchSemanticsNodes().size)
            assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_stopwatch)).fetchSemanticsNodes().size)
            scenario.onActivity { activity ->
                activity.onBackPressedDispatcher.onBackPressed()
                assertTrue(activity.isFinishing)
            }
        }
    }

    @Test
    fun timerActivityIsStandaloneAndExitsFromRootOnBack() {
        ActivityScenario.launch(WearTimerActivity::class.java).use { scenario ->
            rule.onNodeWithText(ctx.getString(R.string.wear_timers)).assertExists()
            assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_alarms)).fetchSemanticsNodes().size)
            assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_stopwatch)).fetchSemanticsNodes().size)
            scenario.onActivity { activity ->
                activity.onBackPressedDispatcher.onBackPressed()
                assertTrue(activity.isFinishing)
            }
        }
    }

    @Test
    fun stopwatchActivityIsStandaloneAndExitsFromRootOnBack() {
        ActivityScenario.launch(WearStopwatchActivity::class.java).use { scenario ->
            rule.onNodeWithText(ctx.getString(R.string.wear_start)).assertExists()
            assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_alarms)).fetchSemanticsNodes().size)
            assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_timers)).fetchSemanticsNodes().size)
            scenario.onActivity { activity ->
                activity.onBackPressedDispatcher.onBackPressed()
                assertTrue(activity.isFinishing)
            }
        }
    }

    @Test
    fun mainActivityRoutesWatchIntentsToMatchingStandaloneActivity() {
        shadowOf(ctx.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        val app = ApplicationProvider.getApplicationContext<Application>()

        fun launchAndCaptureTarget(intent: Intent): String? {
            val controller = Robolectric.buildActivity(MainActivity::class.java, intent).create()
            val activity = controller.get()
            assertTrue(activity.isFinishing)
            val launched = shadowOf(app).nextStartedActivity
            controller.destroy()
            return launched?.component?.className
        }

        assertEquals(
            WearMainActivity::class.java.name,
            launchAndCaptureTarget(Intent(Intent.ACTION_MAIN)),
        )
        assertEquals(
            WearAlarmActivity::class.java.name,
            launchAndCaptureTarget(Intent(AlarmClock.ACTION_SHOW_ALARMS)),
        )
        assertEquals(
            WearAlarmActivity::class.java.name,
            launchAndCaptureTarget(Intent(AlarmClock.ACTION_SET_ALARM)),
        )
        assertEquals(
            WearTimerActivity::class.java.name,
            launchAndCaptureTarget(Intent(AlarmClock.ACTION_SET_TIMER)),
        )
    }

    private data class LauncherEntry(
        val name: String,
        val label: String,
        val icon: String,
        val taskAffinity: String,
        val launchMode: String,
    )

    private fun launcherActivities(doc: org.w3c.dom.Document): List<LauncherEntry> {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val activities = doc.getElementsByTagName("activity")
        val out = mutableListOf<LauncherEntry>()
        for (i in 0 until activities.length) {
            val el = activities.item(i) as org.w3c.dom.Element
            val filters = el.getElementsByTagName("intent-filter")
            var isLauncher = false
            for (j in 0 until filters.length) {
                val f = filters.item(j) as org.w3c.dom.Element
                var hasMain = false
                var hasLauncher = false
                val actions = f.getElementsByTagName("action")
                for (k in 0 until actions.length) {
                    val a = actions.item(k) as org.w3c.dom.Element
                    if (a.getAttributeNS(androidNs, "name") == "android.intent.action.MAIN") hasMain = true
                }
                val cats = f.getElementsByTagName("category")
                for (k in 0 until cats.length) {
                    val c = cats.item(k) as org.w3c.dom.Element
                    if (c.getAttributeNS(androidNs, "name") == "android.intent.category.LAUNCHER") hasLauncher = true
                }
                if (hasMain && hasLauncher) isLauncher = true
            }
            if (isLauncher) {
                out +=
                    LauncherEntry(
                        name = el.getAttributeNS(androidNs, "name").orEmpty(),
                        label = el.getAttributeNS(androidNs, "label").orEmpty(),
                        icon = el.getAttributeNS(androidNs, "icon").orEmpty(),
                        taskAffinity = el.getAttributeNS(androidNs, "taskAffinity").orEmpty(),
                        launchMode = el.getAttributeNS(androidNs, "launchMode").orEmpty(),
                    )
            }
        }
        return out
    }

    private fun parseXml(file: File): org.w3c.dom.Document {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(file)
    }

    private fun findClockModuleDir(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        while (true) {
            if (File(dir, "src/main/AndroidManifest.xml").isFile && dir.name == "clock") return dir
            if (File(dir, "clock/src/main/AndroidManifest.xml").isFile) return File(dir, "clock")
            dir = dir.parentFile ?: fail("clock module dir not found from ${System.getProperty("user.dir")}")
        }
    }
}
