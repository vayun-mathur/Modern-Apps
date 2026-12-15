package com.vayunmathur.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.wear.compose.material.MaterialTheme
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot

/** Round watch, 454x454px class (227dp at 320dpi). */
private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

/** Fixed preview instant: 2026-11-25 14:41 UTC. */
private const val FIXED_NOW_MILLIS = 1795617660000L

private val fixtureEvents = listOf(
    WearCalendarEvent(eventId = 1, title = "Design review", location = "Room 4", description = "Bring the latest mockups.", calendarName = "Work", color = 0xFF4285F4.toInt(), startMillis = FIXED_NOW_MILLIS + 3_600_000L, endMillis = FIXED_NOW_MILLIS + 7_200_000L),
    WearCalendarEvent(eventId = 4, title = "Team standup", location = "", calendarName = "Work", color = 0xFF34A853.toInt(), startMillis = FIXED_NOW_MILLIS + 10_800_000L, endMillis = FIXED_NOW_MILLIS + 12_600_000L),
    WearCalendarEvent(eventId = 2, title = "Dentist", location = "High Street", calendarName = "Personal", color = 0xFFEA4335.toInt(), startMillis = FIXED_NOW_MILLIS + 86_400_000L, endMillis = FIXED_NOW_MILLIS + 90_000_000L),
    WearCalendarEvent(eventId = 3, title = "Public holiday", calendarName = "Holidays", color = 0xFFFBBC04.toInt(), startMillis = FIXED_NOW_MILLIS + 172_800_000L, endMillis = FIXED_NOW_MILLIS + 259_200_000L, allDay = true),
)

/**
 * Store listing images for `:calendar` — every top-level screen (agenda, event detail).
 * `./gradlew :calendar:metadata` copies renders into `metadata_data/photos/calendar/wear/`.
 */
class WearMetadataPreviews {

    @PreviewTest
    @Preview(name = "1-agenda-round", device = ROUND, group = "wear")
    @Composable
    fun Preview1AgendaRound() {
        RoundPreview {
            WearAgendaContent(
                snapshot = WearCalendarSnapshot(generatedAtMillis = FIXED_NOW_MILLIS, events = fixtureEvents),
                nowMillis = FIXED_NOW_MILLIS,
                onOpenEvent = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-event-round", device = ROUND, group = "wear")
    @Composable
    fun Preview2EventRound() {
        RoundPreview { WearEventContent(event = fixtureEvents[0]) }
    }

    @PreviewTest
    @Preview(name = "3-agenda-empty-round", device = ROUND, group = "wear")
    @Composable
    fun Preview3AgendaEmptyRound() {
        RoundPreview {
            WearAgendaContent(
                snapshot = WearCalendarSnapshot(generatedAtMillis = FIXED_NOW_MILLIS, events = emptyList()),
                nowMillis = FIXED_NOW_MILLIS,
                onOpenEvent = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "90-wear-agenda-tomorrow", device = ROUND, group = "translate")
    @Composable
    fun Preview90WearAgendaTomorrow() {
        RoundPreview {
            WearAgendaContent(
                snapshot = WearCalendarSnapshot(
                    generatedAtMillis = FIXED_NOW_MILLIS,
                    events = listOf(fixtureEvents[2]),
                ),
                nowMillis = FIXED_NOW_MILLIS,
                onOpenEvent = {},
            )
        }
    }
}

/** Round-watch framing: clip Layoutlib's rectangular canvas to the watch shape. */
@Composable
private fun RoundPreview(content: @Composable () -> Unit) {
    PreviewStringCapture {
        MaterialTheme {
            Box(Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colors.background)) { content() }
        }
    }
}
