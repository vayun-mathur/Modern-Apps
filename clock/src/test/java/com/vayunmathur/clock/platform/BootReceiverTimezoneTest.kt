package com.vayunmathur.clock.platform

// FIXTURE RELATIVE-TIME EXCEPTION: the seeded alarm is derived from the wall clock the receiver and scheduler read internally (System.currentTimeMillis), so the re-armed trigger lands in the future in the new zone; a fixed past instant would change the next-trigger branch under test.

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import com.vayunmathur.library.wearlink.clock.WearClockSnapshot
import com.vayunmathur.library.wearlink.clock.nextWearAlarmTriggerMillis
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Instant

/**
 * Regression tests for the wear timezone bug: a synced alarm is armed as an
 * absolute epoch instant computed in the watch's then-current zone, and
 * nothing re-armed it when that zone (or the wall clock) changed, so a
 * 07:00 alarm armed in America/Denver (14:00Z) rang at 09:00 local after
 * the watch moved to America/New_York instead of 07:00 (12:00Z). The
 * phone's BootReceiver re-arms on these broadcasts; the watch's only
 * listened for boot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BootReceiverTimezoneTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private var previousDefaultZone: java.util.TimeZone? = null

    @Before
    fun setUp() {
        previousDefaultZone = java.util.TimeZone.getDefault()
        // The merged single APK gates WearBootReceiver on the watch feature;
        // this test runs as the watch.
        shadowOf(ctx.packageManager)
            .setSystemFeature(android.content.pm.PackageManager.FEATURE_WATCH, true)
    }

    @After
    fun tearDown() {
        previousDefaultZone?.let { java.util.TimeZone.setDefault(it) }
    }

    /**
     * Seeds the store with one enabled alarm two hours from now in New York,
     * moves the watch's default zone there, and returns the trigger a
     * correct re-arm must arm (07:00-style wall time in the new zone).
     */
    private fun seedAlarmInNewYork(alarmId: Long): Long {
        val newYork = TimeZone.of("America/New_York")
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York"))
        val nowMillis = System.currentTimeMillis()
        val target = Instant.fromEpochMilliseconds(nowMillis + 2 * 3_600_000L)
            .toLocalDateTime(newYork)
        val alarm = WearClockAlarm(
            alarmId = alarmId,
            label = "Wake",
            hour = target.hour,
            minute = target.minute,
            daysMask = 0,
            enabled = true,
        )
        val store = WearClockStore.get(ctx)
        store.setSnapshot(
            WearClockSnapshot(generatedAtMillis = 1_000L, alarms = listOf(alarm)),
        )
        store.setArming(emptyList(), emptyList())
        return requireNotNull(
            nextWearAlarmTriggerMillis(
                target.hour, target.minute, 0, nowMillis, newYork,
            ),
        )
    }

    private fun scheduledTriggerMillis(): Long? {
        val shadow = shadowOf(ctx.getSystemService(AlarmManager::class.java))
        return shadow.scheduledAlarms.firstOrNull()?.triggerAtMs
    }

    @Test
    fun timezoneChangeRearmsSyncedAlarmInNewZone() {
        val expected = seedAlarmInNewYork(alarmId = 7_301L)
        WearBootReceiver().onReceive(ctx, Intent(Intent.ACTION_TIMEZONE_CHANGED))
        val trigger = scheduledTriggerMillis()
        assertNotNull(trigger, "timezone change should re-arm the synced alarm")
        assertEquals(expected, trigger)
        // The arming proof the UI renders from must carry the new trigger.
        val armed = WearClockStore.get(ctx).state.value.armedRecords
        assertEquals(listOf(expected), armed.map { it.nextTriggerMillis })
    }

    @Test
    fun packageReplacedRearmsSyncedAlarmInNewZone() {
        // Unarchive/update fires MY_PACKAGE_REPLACED, never a boot
        // broadcast, and AlarmManager is wiped: the watch must take the
        // full boot restore path, not the timezone-only one.
        val expected = seedAlarmInNewYork(alarmId = 7_303L)
        WearBootReceiver().onReceive(ctx, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        val trigger = scheduledTriggerMillis()
        assertNotNull(trigger, "package replaced should re-arm the synced alarm")
        assertEquals(expected, trigger)
    }

    @Test
    fun timeSetRearmsSyncedAlarmInNewZone() {
        val expected = seedAlarmInNewYork(alarmId = 7_302L)
        WearBootReceiver().onReceive(ctx, Intent(Intent.ACTION_TIME_CHANGED))
        val trigger = scheduledTriggerMillis()
        assertNotNull(trigger, "wall-clock change should re-arm the synced alarm")
        assertEquals(expected, trigger)
    }
}
