package com.vayunmathur.clock.service

import android.content.Context
import android.text.format.DateFormat
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.ArmedSnoozeRecord
import com.vayunmathur.clock.domain.formatWearAlarmTime
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import com.vayunmathur.library.wearlink.clock.nextWearAlarmTriggerMillis
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot
import kotlinx.datetime.toKotlinTimeZone
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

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
        val persisted = WearClockStore.get(context).state.value
        val snapshot = persisted.snapshot
        if (snapshot.generatedAtMillis == 0L && persisted.armedSnoozes.isEmpty()) {
            return TileSnapshot.empty("Clock")
        }
        val firedOneShotIds = persisted.firedOneShotIdsFor(snapshot.generatedAtMillis)
        return clockTileSnapshot(
            alarms = snapshot.alarms.filterNot { it.daysMask == 0 && it.alarmId in firedOneShotIds },
            nowMillis = System.currentTimeMillis(),
            zone = ZoneId.systemDefault(),
            is24Hour = DateFormat.is24HourFormat(context),
            armedSnoozes = persisted.armedSnoozes,
        )
    }

    override fun previewSnapshot(): TileSnapshot =
        TileSnapshot(appName = "Clock", primary = "7:30 AM", secondary = "Next alarm")

    /** Launch activity constant for the Wear tile tap target. */
    companion object {
        const val LAUNCH_ACTIVITY_NAME: String = "com.vayunmathur.clock.MainActivity"
    }
}

/** Pure next-alarm mapping; [nowMillis] is injected so tests stay deterministic. */
fun clockTileSnapshot(
    alarms: List<WearClockAlarm>,
    nowMillis: Long,
    zone: ZoneId,
    is24Hour: Boolean = false,
    armedSnoozes: List<ArmedSnoozeRecord> = emptyList(),
): TileSnapshot {
    val alarmCandidates =
        alarms
            .filter { it.enabled }
            .mapNotNull { alarm ->
                nextTriggerMillis(alarm, nowMillis, zone)?.let { it to alarm.label.ifEmpty { "Alarm" } }
            }
    val snoozeCandidates =
        armedSnoozes
            .filter { it.triggerMillis > nowMillis }
            .map { it.triggerMillis to it.label.ifEmpty { "Alarm" } }
    val next =
        (alarmCandidates + snoozeCandidates).minByOrNull { it.first }
            ?: return TileSnapshot(appName = "Clock", primary = "No alarms")
    val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(next.first), zone)
    val label = next.second
    val freshnessMillis =
        (next.first - nowMillis).coerceIn(
            MIN_FRESHNESS_MILLIS,
            TileSnapshot.DEFAULT_FRESHNESS_MILLIS,
        )
    return TileSnapshot(
        appName = "Clock",
        primary = formatWearAlarmTime(at.hour, at.minute, is24Hour),
        secondary = label,
        freshnessMillis = freshnessMillis,
    )
}

/** Next fire time for [alarm] after [nowMillis]; weekday bit 0 = Sunday, 0 mask = one-shot. */
fun nextTriggerMillis(
    alarm: WearClockAlarm,
    nowMillis: Long,
    zone: ZoneId,
): Long? =
    nextWearAlarmTriggerMillis(
        hour = alarm.hour,
        minute = alarm.minute,
        daysMask = alarm.daysMask,
        nowMillis = nowMillis,
        timeZone = zone.toKotlinTimeZone(),
    )
