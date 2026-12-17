package com.vayunmathur.calendar.data
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import com.vayunmathur.library.log.Log
import kotlinx.datetime.TimeZone

/** An on-device calendar from the calendar provider: identity, display colour, access level, and visibility. */
data class Calendar(
    val id: Long,
    val accountName: String,
    val displayName: String,
    val color: Int,
    val accessLevel: Int,
    val visible: Boolean
) {
    val canModify: Boolean
        get() = accessLevel >= CalendarContract.Calendars.CAL_ACCESS_EDITOR

    /** Provider queries that load [Calendar] rows. */
    companion object {
        /** Account that owns every calendar this app creates locally (no sync account). */
        const val LOCAL_ACCOUNT_NAME = "Offline Calendar"

        /** Colour of the automatically created default calendar (Material Blue 500). */
        const val DEFAULT_CALENDAR_COLOR = 0xFF2196F3.toInt()

        /** True when [calendars] offers nowhere to save a new event. */
        fun needsDefaultCalendar(calendars: List<Calendar>): Boolean =
            calendars.none { it.canModify }

        /**
         * Inserts one local calendar into the provider and returns its id, or
         * `null` when the provider refuses (missing permission, provider error).
         */
        fun insertLocalCalendar(
            context: Context,
            accountName: String,
            displayName: String,
            colorInt: Int,
            visible: Boolean,
            accessLevel: Int,
        ): Long? {
            // To insert calendars with custom account fields we need to use the sync adapter flag
            val uri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                .build()
            val values = ContentValues().apply {
                put(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
                put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                put(CalendarContract.Calendars.OWNER_ACCOUNT, accountName)
                put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, displayName)
                put(CalendarContract.Calendars.NAME, displayName)
                put(CalendarContract.Calendars.CALENDAR_COLOR, colorInt)
                put(CalendarContract.Calendars.VISIBLE, if (visible) 1 else 0)
                put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, accessLevel)
                put(CalendarContract.Calendars.SYNC_EVENTS, 1)
                put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.currentSystemDefault().id)
            }
            return try {
                context.contentResolver.insert(uri, values)?.lastPathSegment?.toLongOrNull()
            } catch (expected: Exception) {
                Log.error("Calendar", "Error creating local calendar", expected)
                null
            }
        }

        /**
         * Returns the provider's calendars, first creating a visible local
         * calendar named [defaultDisplayName] when none of them is writable —
         * a fresh device (or one whose calendars are all read-only, e.g.
         * holiday calendars) otherwise has nowhere for a new event to go and
         * saves silently land in a non-existent calendar. Returns `null` only
         * when the calendar list itself could not be read, so callers do not
         * create a duplicate on top of a provider error.
         */
        fun ensureWritableCalendars(context: Context, defaultDisplayName: String): List<Calendar>? {
            val existing = queryAllCalendarsOrNull(context) ?: return null
            if (!needsDefaultCalendar(existing)) return existing
            insertLocalCalendar(
                context = context,
                accountName = LOCAL_ACCOUNT_NAME,
                displayName = defaultDisplayName,
                colorInt = DEFAULT_CALENDAR_COLOR,
                visible = true,
                accessLevel = CalendarContract.Calendars.CAL_ACCESS_OWNER,
            ) ?: return existing
            return queryAllCalendarsOrNull(context) ?: existing
        }

        fun getAllCalendars(context: Context): List<Calendar> =
            queryAllCalendarsOrNull(context) ?: emptyList()

        /**
         * Returns all calendars from the provider, or `null` when the provider
         * returned a null cursor or threw (missing permission, locked storage,
         * provider crash) so callers can distinguish errors from a legitimately
         * empty calendar list.
         */
        fun queryAllCalendarsOrNull(context: Context): List<Calendar>? {
            val list = mutableListOf<Calendar>()
            val uri = CalendarContract.Calendars.CONTENT_URI
            val projection = arrayOf(
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.ACCOUNT_NAME,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.CALENDAR_COLOR,
                CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                CalendarContract.Calendars.VISIBLE
            )
            return try {
                val cursor = context.contentResolver.query(uri, projection, null, null, null)
                    ?: return null
                cursor.use {
                    while (it.moveToNext()) {
                        try {
                            list.add(readCalendarRow(it))
                        } catch (expected: Exception) {
                            Log.error("Calendar", "Error constructing calendar from cursor", expected)
                        }
                    }
                }
                list
            } catch (expected: Exception) {
                Log.error("Calendar", "Error querying calendars", expected)
                null
            }
        }

        private fun readCalendarRow(c: android.database.Cursor): Calendar {
            val id = c.getLong(c.getColumnIndexOrThrow(CalendarContract.Calendars._ID))
            val account = c.getString(
                c.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_NAME),
            ) ?: ""
            val display = c.getString(
                c.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME),
            ) ?: ""
            val color = c.getInt(c.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_COLOR))
            val access = c.getInt(
                c.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),
            )
            val visible = c.getInt(c.getColumnIndexOrThrow(CalendarContract.Calendars.VISIBLE)) == 1
            return Calendar(id, account, display, color, access, visible)
        }
    }
}
