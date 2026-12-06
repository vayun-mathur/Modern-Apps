package com.vayunmathur.clock.service

import com.vayunmathur.library.weartiles.TileLayout
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClockTileServiceTest {
    private val zone: ZoneId = ZoneId.of("UTC")
    // Fixed: 2026-01-05T06:00:00Z (a Monday).
    private val now: Long = java.time.LocalDateTime.of(2026, 1, 5, 6, 0).atZone(zone).toInstant().toEpochMilli()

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
        assertTrue(TileLayout.build(tile, "com.vayunmathur.clock", "X").toString().contains("7:30 AM"))
    }

    @Test
    fun noAlarmShowsTime() {
        val tile = clockTileSnapshot(emptyList(), now, zone)
        assertEquals("6:00 AM", tile.primary)
        assertEquals("No alarms", tile.secondary)
    }
}
