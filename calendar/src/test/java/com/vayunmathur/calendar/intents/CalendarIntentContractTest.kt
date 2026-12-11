package com.vayunmathur.calendar.intents

import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import com.vayunmathur.calendar.CalendarTestData
import com.vayunmathur.calendar.platform.ReminderScheduler
import com.vayunmathur.library.intents.calendar.EventData
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class CalendarIntentContractTest {
    @Test
    fun `time epoch accepts calendar authority and rejects foreign URIs`() {
        val ts = CalendarTestData.at(CalendarTestData.TODAY, 9)
        val valid =
            Intent(Intent.ACTION_VIEW).apply {
                data = Uri.parse("content://com.android.calendar/time/$ts")
            }
        assertTrue(CalendarIntentContract.isTimeEpochIntent(valid))
        assertEquals(CalendarTestData.TODAY, CalendarIntentContract.parseTimeJumpDate(valid, TimeZone.UTC))

        val foreignAuthority =
            Intent(Intent.ACTION_VIEW).apply {
                data = Uri.parse("content://com.evil.app/time/$ts")
            }
        assertFalse(CalendarIntentContract.isTimeEpochIntent(foreignAuthority))
        assertNull(CalendarIntentContract.parseTimeJumpDate(foreignAuthority, TimeZone.UTC))

        val hugeEpoch =
            Intent(Intent.ACTION_VIEW).apply {
                data = Uri.parse("content://com.android.calendar/time/${Long.MAX_VALUE}")
            }
        assertFalse(CalendarIntentContract.isTimeEpochIntent(hugeEpoch))
    }

    @Test
    fun `insert event route sanitizes text length and drops inverted end time`() {
        val start = CalendarTestData.at(CalendarTestData.TODAY, 10)
        val earlierEnd = CalendarTestData.at(CalendarTestData.TODAY, 9)
        val intent =
            Intent(Intent.ACTION_INSERT).apply {
                type = "vnd.android.cursor.dir/event"
                putExtra(CalendarContract.Events.TITLE, "A\u0000" + "x".repeat(600))
                putExtra(CalendarContract.Events.EVENT_LOCATION, "L".repeat(600))
                putExtra(CalendarContract.Events.DESCRIPTION, "D".repeat(12_000))
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, earlierEnd)
            }
        val route = CalendarIntentContract.parseInsertEventRoute(intent)
        assertEquals(CalendarIntentContract.MAX_TITLE_CHARS, route.title?.length)
        assertFalse(route.title.orEmpty().contains('\u0000'))
        assertEquals(CalendarIntentContract.MAX_LOCATION_CHARS, route.location?.length)
        assertEquals(CalendarIntentContract.MAX_DESCRIPTION_CHARS, route.description?.length)
        assertEquals(start, route.beginTime)
        assertNull(route.endTime)
    }

    @Test
    fun `instance extra validates decoded fields and rejects oversized payloads`() {
        val valid = CalendarTestData.instance()
        val parsed = CalendarIntentContract.parseInstanceExtra(Json.encodeToString(valid))
        assertNotNull(parsed)
        assertEquals(valid.eventID, parsed.eventID)

        val invalidEventId = valid.copy(eventID = 0L)
        assertNull(CalendarIntentContract.parseInstanceExtra(Json.encodeToString(invalidEventId)))

        val inverted = valid.copy(end = valid.begin - 1000L)
        assertNull(CalendarIntentContract.parseInstanceExtra(Json.encodeToString(inverted)))

        val oversized = " ".repeat(CalendarIntentContract.MAX_INSTANCE_JSON_CHARS + 1)
        assertNull(CalendarIntentContract.parseInstanceExtra(oversized))
    }

    @Test
    fun `reminder fallback extras reject non-positive ids`() {
        val valid =
            Intent().apply {
                putExtra(ReminderScheduler.EXTRA_EVENT_ID, 7L)
                putExtra(ReminderScheduler.EXTRA_INSTANCE_START, CalendarTestData.at(CalendarTestData.TODAY, 9))
                putExtra(ReminderScheduler.EXTRA_INSTANCE_END, CalendarTestData.at(CalendarTestData.TODAY, 10))
            }
        val fb = CalendarIntentContract.parseReminderFallbackExtras(valid)
        assertNotNull(fb)
        assertEquals(7L, fb.eventId)

        val bad =
            Intent().apply {
                putExtra(ReminderScheduler.EXTRA_EVENT_ID, 0L)
                putExtra(ReminderScheduler.EXTRA_INSTANCE_START, CalendarTestData.at(CalendarTestData.TODAY, 9))
            }
        assertNull(CalendarIntentContract.parseReminderFallbackExtras(bad))
    }

    @Test
    fun `import URI filter blocks non-file schemes and private app storage`() {
        val privateDir = "/data/user/0/com.vayunmathur.calendar"
        assertTrue(
            CalendarIntentContract.isAllowedImportUri(
                Uri.parse("content://com.android.providers.downloads/document/12"),
                privateDir,
            ),
        )
        assertTrue(
            CalendarIntentContract.isAllowedImportUri(
                Uri.parse("file:///sdcard/Download/invite.ics"),
                privateDir,
            ),
        )
        assertFalse(
            CalendarIntentContract.isAllowedImportUri(
                Uri.parse("https://example.com/calendar.ics"),
                privateDir,
            ),
        )
        assertFalse(
            CalendarIntentContract.isAllowedImportUri(
                Uri.parse("file://$privateDir/files/datastore_default.preferences_pb"),
                privateDir,
            ),
        )
        assertFalse(
            CalendarIntentContract.isAllowedImportUri(
                Uri.parse("file:///sdcard/../data/user/0/com.vayunmathur.calendar/shared_prefs/x.xml"),
                privateDir,
            ),
        )
    }

    @Test
    fun `validateInsertEventData trims caps and rejects invalid inputs`() {
        val start = CalendarTestData.at(LocalDate(2026, 6, 15), 14)
        val end = CalendarTestData.at(LocalDate(2026, 6, 15), 15)
        val clean =
            CalendarIntentContract.validateInsertEventData(
                EventData(
                    title = "  Team\u0000 Sync  ",
                    start = start,
                    end = end,
                    location = "  Room 4  ",
                ),
            )
        assertEquals("Team Sync", clean.title)
        assertEquals("Room 4", clean.location)

        assertFailsWith<IllegalArgumentException> {
            CalendarIntentContract.validateInsertEventData(
                EventData(title = "   ", start = start, end = end, location = ""),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            CalendarIntentContract.validateInsertEventData(
                EventData(title = "Inverted", start = end, end = start, location = ""),
            )
        }
    }
}
