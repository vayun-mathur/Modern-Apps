package com.vayunmathur.clock.service

import android.content.Context
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import com.vayunmathur.library.wearlink.clock.nextWearAlarmTriggerMillis
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot
import kotlinx.datetime.toKotlinTimeZone
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val MIN_FRESHNESS_MILLIS: Long = 1_000L

/** Wear Tile for Clock: the next enabled alarm, or "No alarms" when none is set. */
class ClockTileService : MaTileService() {
    override val launchActivityName: String = LAUNCH_ACTIVITY_NAME

    override fun onCreate() {
        super.onCreate()
        WearLinkBridge.get(this)
    }

    override fun loadSnapshot(context: Context): TileSnapshot {
        WearLinkBridge.get(context)
        val snapshot = WearClockStore.get(context).state.value.snapshot
        if (snapshot.generatedAtMillis == 0L) return TileSnapshot.empty("Clock")
        return clockTileSnapshot(snapshot.alarms, System.currentTimeMillis(), ZoneId.systemDefault())
    }

    override fun previewSnapshot(): TileSnapshot =
        TileSnapshot(appName = "Clock", primary = "7:30 AM", secondary = "Next alarm")

    companion object {
        const val LAUNCH_ACTIVITY_NAME: String = "com.vayunmathur.clock.MainActivity"
    }
}

/** Pure next-alarm mapping; [nowMillis] is injected so tests stay deterministic. */
fun clockTileSnapshot(alarms: List<WearClockAlarm>, nowMillis: Long, zone: ZoneId): TileSnapshot {
    val next = alarms.filter { it.enabled }
        .map { alarm -> nextTriggerMillis(alarm, nowMillis, zone) to alarm }
        .minByOrNull { it.first }
        ?: return TileSnapshot(appName = "Clock", primary = "No alarms")
    val timeFormat = DateTimeFormatter.ofPattern("h:mm a")
    val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(next.first), zone)
    val label = next.second.label.ifEmpty { "Alarm" }
    val freshnessMillis = (next.first - nowMillis).coerceIn(
        MIN_FRESHNESS_MILLIS,
        TileSnapshot.DEFAULT_FRESHNESS_MILLIS,
    )
    return TileSnapshot(
        appName = "Clock",
        primary = at.format(timeFormat),
        secondary = label,
        freshnessMillis = freshnessMillis,
    )
}

/** Next fire time for [alarm] after [nowMillis]; weekday bit 0 = Sunday, 0 mask = one-shot. */
fun nextTriggerMillis(alarm: WearClockAlarm, nowMillis: Long, zone: ZoneId): Long =
    nextWearAlarmTriggerMillis(
        hour = alarm.hour,
        minute = alarm.minute,
        daysMask = alarm.daysMask,
        nowMillis = nowMillis,
        timeZone = zone.toKotlinTimeZone(),
    )
