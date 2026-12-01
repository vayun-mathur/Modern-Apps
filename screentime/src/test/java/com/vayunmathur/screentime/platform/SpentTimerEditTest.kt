package com.vayunmathur.screentime.platform

import android.app.Application
import android.app.usage.UsageStatsManager
import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.databases
import com.vayunmathur.screentime.FakeAndroidKeyStore
import com.vayunmathur.screentime.data.AppTimer
import com.vayunmathur.screentime.data.ScreenTimeDatabase
import com.vayunmathur.screentime.data.ScreenTimeRules
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowUsageStatsManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression: raising a spent timer's limit must give the app its remaining
 * budget back today. The spent mark was earned against the old limit (30 min
 * used of a 30-minute timer); editing to 60 minutes leaves 30 minutes, so the
 * mark must be re-evaluated - not kept until midnight with no observer armed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpentTimerEditTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val rules: ScreenTimeRules get() = ScreenTimeRules.get(app)

    @BeforeTest fun setUp() {
        FakeAndroidKeyStore.install()
        resetRulesSingleton()
        app.getSharedPreferences("screentime_spent", Context.MODE_PRIVATE)
            .edit().clear().apply()
        synchronized(databases) {
            runCatching { databases[ScreenTimeDatabase::class]?.close() }
            databases[ScreenTimeDatabase::class] =
                Room.inMemoryDatabaseBuilder(app, ScreenTimeDatabase::class.java)
                    .allowMainThreadQueries().build()
        }
    }

    @AfterTest fun tearDown() {
        resetRulesSingleton()
        synchronized(databases) {
            runCatching { databases[ScreenTimeDatabase::class]?.close() }
            databases.remove(ScreenTimeDatabase::class)
        }
        app.getSharedPreferences("screentime_spent", Context.MODE_PRIVATE)
            .edit().clear().apply()
    }

    private fun resetRulesSingleton() {
        runCatching {
            val field = ScreenTimeRules::class.java.getDeclaredField("instance")
            field.isAccessible = true
            field.set(null, null)
        }
    }

    private fun seedToday(pkg: String, foregroundMs: Long) {
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault())
            .toInstant().toEpochMilli()
        val stats = ShadowUsageStatsManager.UsageStatsBuilder.newBuilder()
            .setPackageName(pkg)
            .setFirstTimeStamp(start + 60_000L)
            .setLastTimeStamp(start + 3_600_000L)
            .setTotalTimeInForeground(foregroundMs)
            .build()
        val shadow = Shadows.shadowOf(app.getSystemService(UsageStatsManager::class.java))
        shadow.addUsageStats(UsageStatsManager.INTERVAL_DAILY, stats)
        shadow.addUsageStats(UsageStatsManager.INTERVAL_BEST, stats)
    }

    private fun await(desc: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 8_000L
        while (System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (runCatching { cond() }.getOrDefault(false)) return
            Thread.sleep(25L)
        }
        throw AssertionError("timed out: $desc")
    }

    @Test fun raisingSpentTimerAboveUsedUnspendsItAndRearmsObserver() {
        val pkg = "com.raised.app"
        // 30 minutes used today, spent against the 30-minute timer.
        seedToday(pkg, 30 * 60_000L)
        runBlocking { rules.upsert(AppTimer(pkg, 30)) }
        val spent = SpentState(app)
        spent.markSpent(pkg)
        assertTrue(spent.hasSpent(pkg))

        // The user raises the limit to 60 minutes: 30 minutes remain today.
        ScreenTimeViewModel(app).setTimer(pkg, 60)

        await("timer raised") {
            runBlocking { rules.timer(pkg) }?.dailyLimitMinutes == 60
        }
        await("spent mark re-evaluated against the new limit") {
            !spent.hasSpent(pkg)
        }
        assertFalse(spent.hasSpent(pkg))
        // Registration must have re-armed for the remaining 30 minutes rather
        // than the timer staying excluded as spent with no observer.
        val shadow = Shadows.shadowOf(app.getSystemService(UsageStatsManager::class.java))
        await("observer re-armed for the raised timer") {
            shadow.registeredAppUsageObservers.isNotEmpty()
        }
        assertTrue(shadow.registeredAppUsageObservers.isNotEmpty())
    }
}
