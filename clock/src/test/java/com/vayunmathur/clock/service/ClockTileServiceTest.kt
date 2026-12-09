package com.vayunmathur.clock.service

import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import com.vayunmathur.library.weartiles.TileLayout
import com.vayunmathur.library.weartiles.TileSnapshot
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClockTileServiceTest {
    private val zone: ZoneId = ZoneId.of("UTC")

    // Fixed: 2026-01-05T06:00:00Z (a Monday).
    private val now: Long = LocalDateTime.of(2026, 1, 5, 6, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun launchActivityTargetsExportedMainActivity() {
        assertEquals("com.vayunmathur.clock.MainActivity", ClockTileService.LAUNCH_ACTIVITY_NAME)
    }

    @Test
    fun nextEnabledAlarmWins() {
        val alarms = listOf(
            WearClockAlarm(alarmId = 1, hour = 9, minute = 0, enabled = true, label = "Work"),
            WearClockAlarm(alarmId = 2, hour = 7, minute = 30, enabled = true, label = "Wake"),
            WearClockAlarm(alarmId = 3, hour = 6, minute = 30, enabled = false, label = "Off"),
        )
        val tile = clockTileSnapshot(alarms, now, zone)
        assertEquals("7:30 AM", tile.primary)
        assertEquals("Wake", tile.secondary)
        assertEquals(TileSnapshot.DEFAULT_FRESHNESS_MILLIS, tile.freshnessMillis)
        assertTrue(
            TileLayout.build(tile, "com.vayunmathur.clock", ClockTileService.LAUNCH_ACTIVITY_NAME)
                .toString()
                .contains("7:30 AM"),
        )
    }

    @Test
    fun noAlarmShowsNoAlarmsInsteadOfFrozenWallClock() {
        val tile = clockTileSnapshot(emptyList(), now, zone)
        assertEquals("No alarms", tile.primary)
        assertEquals("", tile.secondary)
    }

    @Test
    fun freshnessBoundsToAlarmTimeWhenWithinFifteenMinutes() {
        val soonAlarm = WearClockAlarm(alarmId = 4, hour = 6, minute = 5, enabled = true, label = "Soon")
        val tile = clockTileSnapshot(listOf(soonAlarm), now, zone)
        assertEquals("6:05 AM", tile.primary)
        assertEquals(5 * 60_000L, tile.freshnessMillis)
    }

    @Test
    fun dstFallBackOverlapUsesSecondOccurrenceToday() {
        val ny = ZoneId.of("America/New_York")
        // 2026-11-01 fall-back: 01:45 EDT (UTC-4) = 05:45Z; second 01:30 EST (UTC-5) = 06:30Z.
        val nowFallBack = ZonedDateTime.of(2026, 11, 1, 1, 45, 0, 0, ZoneOffset.ofHours(-4))
            .toInstant()
            .toEpochMilli()
        val expectedSecondPass = ZonedDateTime.of(2026, 11, 1, 1, 30, 0, 0, ZoneOffset.ofHours(-5))
            .toInstant()
            .toEpochMilli()
        val alarm = WearClockAlarm(alarmId = 5, hour = 1, minute = 30, enabled = true, label = "Overlap")

        assertEquals(expectedSecondPass, nextTriggerMillis(alarm, nowFallBack, ny))
    }
}
