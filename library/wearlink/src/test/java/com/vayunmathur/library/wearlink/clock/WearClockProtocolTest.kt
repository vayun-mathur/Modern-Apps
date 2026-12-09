package com.vayunmathur.library.wearlink.clock

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearClockProtocolTest {

    private fun utcMillis(dateTime: LocalDateTime): Long =
        dateTime.toInstant(TimeZone.UTC).toEpochMilliseconds()

    @Test
    fun nextTriggerRejectsInvalidHourMinuteAndMask() {
        val now = utcMillis(LocalDateTime(2026, 1, 5, 6, 0))
        // Invalid hours must return null rather than throwing IllegalArgumentException.
        assertNull(nextWearAlarmTriggerMillis(-1, 0, 0, now, TimeZone.UTC))
        assertNull(nextWearAlarmTriggerMillis(24, 0, 0, now, TimeZone.UTC))
        assertNull(nextWearAlarmTriggerMillis(99, 30, 0, now, TimeZone.UTC))
        // Invalid minutes must return null rather than throwing.
        assertNull(nextWearAlarmTriggerMillis(7, -1, 0, now, TimeZone.UTC))
        assertNull(nextWearAlarmTriggerMillis(7, 60, 0, now, TimeZone.UTC))
        // Non-zero mask with no valid weekday bits (0..6) must return null, never a phantom 8-day trigger.
        assertNull(nextWearAlarmTriggerMillis(7, 30, 1 shl 7, now, TimeZone.UTC))
        assertNull(nextWearAlarmTriggerMillis(7, 30, 0xFF00, now, TimeZone.UTC))
        assertNull(nextWearAlarmTriggerMillis(7, 30, Int.MIN_VALUE, now, TimeZone.UTC))
    }

    @Test
    fun nextTriggerValidOneShotAndRecurringWork() {
        val mondayMorning = utcMillis(LocalDateTime(2026, 1, 5, 6, 0))
        assertEquals(
            utcMillis(LocalDateTime(2026, 1, 5, 7, 30)),
            nextWearAlarmTriggerMillis(7, 30, 0, mondayMorning, TimeZone.UTC),
        )
        // High junk bits alongside a valid weekday bit (Sunday = bit 0) still find Sunday.
        val mondayAfter = utcMillis(LocalDateTime(2026, 1, 5, 8, 0))
        assertEquals(
            utcMillis(LocalDateTime(2026, 1, 11, 7, 30)),
            nextWearAlarmTriggerMillis(7, 30, (1 shl 8) or (1 shl 0), mondayAfter, TimeZone.UTC),
        )
    }

    @Test
    fun buildSnapshotRespectsCaps() {
        val snapshot = buildWearClockSnapshot(
            alarms = (1L..60L).map { WearClockAlarm(alarmId = it, hour = 7, minute = 0, enabled = true) },
            worldClocks = (1..25).map { WearWorldClock("City $it", "UTC") },
            generatedAtMillis = 1_000L,
        )
        assertEquals(WearClockProtocol.MAX_ALARMS, snapshot.alarms.size)
        assertEquals(WearClockProtocol.MAX_WORLD_CLOCKS, snapshot.worldClocks.size)
        assertTrue(snapshot.truncated)
    }
}
