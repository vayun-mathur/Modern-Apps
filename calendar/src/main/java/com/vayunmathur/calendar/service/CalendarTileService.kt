package com.vayunmathur.calendar.service

import android.content.Context
import android.text.format.DateFormat
import com.vayunmathur.calendar.data.WearCalendarStore
import com.vayunmathur.calendar.domain.wearAgenda
import com.vayunmathur.calendar.domain.wearEventDay
import com.vayunmathur.calendar.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot
import kotlinx.datetime.toKotlinTimeZone
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Wear Tile for Calendar: the next upcoming event from the wear snapshot. */
class CalendarTileService : MaTileService() {
    override val launchActivityName: String = LAUNCH_ACTIVITY_NAME

    override fun onCreate() {
        super.onCreate()
        WearLinkBridge.get(this)
    }

    override fun loadSnapshot(context: Context): TileSnapshot {
        WearLinkBridge.get(context)
        val snapshot = WearCalendarStore.get(context).snapshot.value
        return calendarTileSnapshot(
            snapshot = snapshot,
            nowMillis = System.currentTimeMillis(),
            zone = ZoneId.systemDefault(),
            is24Hour = DateFormat.is24HourFormat(context),
        )
    }

    override fun previewSnapshot(): TileSnapshot =
        TileSnapshot(appName = "Calendar", primary = "Team sync", secondary = "10:00 AM")

    /** Activity component constants for the Calendar Wear Tile. */
    companion object {
        const val LAUNCH_ACTIVITY_NAME: String = "com.vayunmathur.calendar.MainActivity"
    }
}

/** Pure next-event mapping; [nowMillis] is injected so tests stay deterministic. */
fun calendarTileSnapshot(
    snapshot: WearCalendarSnapshot,
    nowMillis: Long,
    zone: ZoneId,
    is24Hour: Boolean = false,
): TileSnapshot {
    if (snapshot.generatedAtMillis == 0L) return TileSnapshot.empty("Calendar")
    val ktZone = zone.toKotlinTimeZone()
    val agenda = wearAgenda(snapshot, nowMillis, ktZone)
    val candidates = agenda.today.ifEmpty { agenda.upcoming }
    val next = candidates.minWithOrNull(
        compareBy<WearCalendarEvent>(
            { wearEventDay(it, ktZone) },
            { if (it.allDay) 0 else 1 },
            { it.startMillis },
            { it.eventId },
        ),
    ) ?: return TileSnapshot(appName = "Calendar", primary = "No events", secondary = "Nothing coming up")
    val time = if (next.allDay) {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val eventDate = Instant.ofEpochMilli(next.startMillis).atZone(ZoneOffset.UTC).toLocalDate()
        if (eventDate.isAfter(today)) {
            "${eventDate.format(DateTimeFormatter.ofPattern("EEE"))} · All day"
        } else {
            "All day"
        }
    } else {
        val start = LocalDateTime.ofInstant(Instant.ofEpochMilli(next.startMillis), zone)
        val pattern = if (is24Hour) "EEE HH:mm" else "EEE h:mm a"
        start.format(DateTimeFormatter.ofPattern(pattern))
    }
    return TileSnapshot(appName = "Calendar", primary = next.title, secondary = time)
}
