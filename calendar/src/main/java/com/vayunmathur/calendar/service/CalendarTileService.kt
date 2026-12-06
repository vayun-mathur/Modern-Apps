package com.vayunmathur.calendar.service

import android.content.Context
import com.vayunmathur.calendar.data.WearCalendarStore
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Wear Tile for Calendar: the next upcoming event from the wear snapshot. */
class CalendarTileService : MaTileService() {
    override val launchActivityName: String = "com.vayunmathur.calendar.ui.WearMainActivity"

    override fun loadSnapshot(context: Context): TileSnapshot {
        val events = WearCalendarStore.get(context).snapshot.value.events
        return calendarTileSnapshot(events, System.currentTimeMillis(), ZoneId.systemDefault())
    }

    override fun previewSnapshot(): TileSnapshot =
        TileSnapshot(appName = "Calendar", primary = "Team sync", secondary = "10:00 AM")
}

/** Pure next-event mapping; [nowMillis] is injected so tests stay deterministic. */
fun calendarTileSnapshot(events: List<WearCalendarEvent>, nowMillis: Long, zone: ZoneId): TileSnapshot {
    val next = events.filter { it.endMillis >= nowMillis }.minByOrNull { it.startMillis }
        ?: return TileSnapshot(appName = "Calendar", primary = "No events", secondary = "Nothing coming up")
    val start = LocalDateTime.ofInstant(Instant.ofEpochMilli(next.startMillis), zone)
    val time = if (next.allDay) "All day" else start.format(DateTimeFormatter.ofPattern("EEE h:mm a"))
    return TileSnapshot(appName = "Calendar", primary = next.title, secondary = time)
}
