package com.vayunmathur.clock.service

import android.content.Context
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import com.vayunmathur.clock.data.WearClockStore
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Wear Tile for Clock: the next enabled alarm, or the time when none is set. */
class ClockTileService : MaTileService() {
    override val launchActivityName: String = "com.vayunmathur.clock.ui.WearMainActivity"

    override fun loadSnapshot(context: Context): TileSnapshot {
        val alarms = WearClockStore.get(context).state.value.snapshot.alarms
        return clockTileSnapshot(alarms, System.currentTimeMillis(), ZoneId.systemDefault())
    }

    override fun previewSnapshot(): TileSnapshot =
        TileSnapshot(appName = "Clock", primary = "7:30 AM", secondary = "Next alarm")
}

/** Pure next-alarm mapping; [nowMillis] is injected so tests stay deterministic. */
fun clockTileSnapshot(alarms: List<WearClockAlarm>, nowMillis: Long, zone: ZoneId): TileSnapshot {
    val next = alarms.filter { it.enabled }
        .mapNotNull { alarm -> nextTriggerMillis(alarm, nowMillis, zone)?.let { it to alarm } }
        .minByOrNull { it.first }
    val timeFormat = DateTimeFormatter.ofPattern("h:mm a")
    return if (next == null) {
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone)
        TileSnapshot(appName = "Clock", primary = now.format(timeFormat), secondary = "No alarms")
    } else {
        val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(next.first), zone)
        val label = next.second.label.ifEmpty { "Alarm" }
        TileSnapshot(appName = "Clock", primary = at.format(timeFormat), secondary = label)
    }
}

/** Next fire time for [alarm] after [nowMillis]; weekday bit 0 = Sunday, 0 mask = one-shot. */
fun nextTriggerMillis(alarm: WearClockAlarm, nowMillis: Long, zone: ZoneId): Long? {
    val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone)
    for (dayOffset in 0..7) {
        val date = now.toLocalDate().plusDays(dayOffset.toLong())
        if (alarm.daysMask != 0) {
            val bit = date.dayOfWeek.value % 7
            if (alarm.daysMask and (1 shl bit) == 0) continue
        }
        val candidate = date.atTime(alarm.hour, alarm.minute).atZone(zone).toInstant().toEpochMilli()
        if (candidate > nowMillis) return candidate
        if (alarm.daysMask == 0 && dayOffset > 0) return null
    }
    return null
}
