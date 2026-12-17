package com.vayunmathur.calendar.intents

import android.content.ContentValues
import android.provider.CalendarContract
import androidx.glance.appwidget.updateAll
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.sync.WearCalendarSync
import com.vayunmathur.calendar.widget.CalendarGlanceWidget
import com.vayunmathur.calendar.widget.CalendarMonthGlanceWidget
import com.vayunmathur.library.intents.calendar.EventData
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.TimeZone
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

/**
 * Assistant write intent: validates event data, inserts it into the first visible
 * writable calendar, and refreshes the widgets.
 */
@OptIn(InternalSerializationApi::class)
class InsertIntent : AssistantIntent<EventData, Unit>(serializer<EventData>(), serializer<Unit>()) {

    override suspend fun performCalculation(input: EventData) {
        // Exported endpoint: invalid input is rejected (caller gets RESULT_CANCELED)
        // instead of writing a corrupt row to the provider.
        val validated = CalendarIntentContract.validateInsertEventData(input)
        // No synthetic fallback id: inserting into a non-existent calendar either
        // fails or lands in the wrong account. Only a visible, writable calendar
        // is acceptable; a device that has none gets the same automatically
        // created default calendar as the UI, and the call is rejected only
        // when the calendar list itself cannot be read or created.
        val calendar = Calendar.ensureWritableCalendars(this, getString(R.string.default_calendar_name))
            ?.firstOrNull { it.visible && it.canModify }
            ?: throw IllegalArgumentException("No writable, visible calendar available")
        val values = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, validated.start)
            put(CalendarContract.Events.DTEND, validated.end)
            put(CalendarContract.Events.TITLE, validated.title)
            put(CalendarContract.Events.EVENT_LOCATION, validated.location)
            put(CalendarContract.Events.CALENDAR_ID, calendar.id)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.currentSystemDefault().id)
        }
        contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: throw IllegalStateException("Calendar provider rejected the insert")
        refreshWidgetsBestEffort()
        WearCalendarSync.get(this).onCalendarChanged()
    }

    private suspend fun refreshWidgetsBestEffort() {
        try {
            CalendarGlanceWidget().updateAll(this)
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            Log.error(TAG, "Agenda widget refresh failed after insert", expected)
        }
        try {
            CalendarMonthGlanceWidget().updateAll(this)
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            Log.error(TAG, "Month widget refresh failed after insert", expected)
        }
    }

    private companion object {
        const val TAG = "InsertIntent"
    }
}
