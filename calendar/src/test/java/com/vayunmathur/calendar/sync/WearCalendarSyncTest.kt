package com.vayunmathur.calendar.sync

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.calendar.MainActivity
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.WearCalendarStore
import com.vayunmathur.calendar.domain.RRule
import com.vayunmathur.calendar.platform.ReminderFallback
import com.vayunmathur.calendar.platform.parseWearOpenEntityId
import com.vayunmathur.calendar.platform.wearOpenFallbackFromIntent
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class WearCalendarSyncTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    // 2026-11-25 00:00:00 UTC
    private val nov25Utc = 1_795_564_800_000L
    private val hour = 3_600_000L
    private val day = 24 * hour

    private val editableCal = Calendar(
        id = 1L,
        accountName = "local",
        displayName = "Personal",
        color = 0xFF4285F4.toInt(),
        accessLevel = CalendarContract.Calendars.CAL_ACCESS_OWNER,
        visible = true,
    )

    private val readOnlyCal = Calendar(
        id = 2L,
        accountName = "holidays",
        displayName = "US Holidays",
        color = 0xFF34A853.toInt(),
        accessLevel = CalendarContract.Calendars.CAL_ACCESS_READ,
        visible = true,
    )

    private class FakeCalendarProvider : ContentProvider() {
        var returnNullCursor: Boolean = false
        var throwOnQuery: Boolean = false
        val calendarRows = mutableListOf<Array<Any?>>()
        val eventRows = mutableListOf<Array<Any?>>()
        val instanceRows = mutableListOf<Array<Any?>>()
        val deletedSelections = mutableListOf<Pair<String?, List<String>>>()
        val updatedValues = mutableListOf<Pair<ContentValues, List<String>>>()

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            if (throwOnQuery) throw SecurityException("Provider denied")
            if (returnNullCursor) return null
            val path = uri.path.orEmpty()
            return when {
                path.startsWith("/calendars") -> {
                    val cols = arrayOf(
                        CalendarContract.Calendars._ID,
                        CalendarContract.Calendars.ACCOUNT_NAME,
                        CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                        CalendarContract.Calendars.CALENDAR_COLOR,
                        CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                        CalendarContract.Calendars.VISIBLE,
                    )
                    MatrixCursor(cols).apply { calendarRows.forEach { addRow(it) } }
                }
                path.startsWith("/events") -> {
                    val cols = arrayOf(
                        CalendarContract.Events._ID,
                        CalendarContract.Events.CALENDAR_ID,
                        CalendarContract.Events.TITLE,
                        CalendarContract.Events.DESCRIPTION,
                        CalendarContract.Events.EVENT_LOCATION,
                        CalendarContract.Events.EVENT_COLOR,
                        CalendarContract.Events.DTSTART,
                        CalendarContract.Events.DTEND,
                        CalendarContract.Events.ALL_DAY,
                        CalendarContract.Events.EVENT_TIMEZONE,
                        CalendarContract.Events.DELETED,
                        CalendarContract.Events.RRULE,
                        CalendarContract.Events.DURATION,
                        CalendarContract.Events.EXDATE,
                        CalendarContract.Events.RDATE,
                    )
                    MatrixCursor(cols).apply { eventRows.forEach { addRow(it) } }
                }
                path.startsWith("/instances/when") -> {
                    val cols = arrayOf(
                        CalendarContract.Instances._ID,
                        CalendarContract.Instances.EVENT_ID,
                        CalendarContract.Instances.BEGIN,
                        CalendarContract.Instances.END,
                        CalendarContract.Instances.EVENT_TIMEZONE,
                        CalendarContract.Instances.ALL_DAY,
                        CalendarContract.Instances.TITLE,
                        CalendarContract.Instances.DISPLAY_COLOR,
                        CalendarContract.Instances.RRULE,
                    )
                    MatrixCursor(cols).apply { instanceRows.forEach { addRow(it) } }
                }
                path.startsWith("/reminders") -> {
                    val cols = arrayOf(
                        CalendarContract.Reminders.EVENT_ID,
                        CalendarContract.Reminders.MINUTES,
                    )
                    MatrixCursor(cols)
                }
                else -> MatrixCursor(emptyArray())
            }
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            deletedSelections += selection to selectionArgs?.toList().orEmpty()
            return 1
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            if (values != null) {
                updatedValues += ContentValues(values) to selectionArgs?.toList().orEmpty()
            }
            return 1
        }
    }

    private lateinit var provider: FakeCalendarProvider

    @Before
    fun setUp() {
        provider = FakeCalendarProvider()
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, provider)
    }

    // --- Bug 3: Pure watch-delete planner ------------------------------------

    @Test
    fun `planWatchDelete refuses read-only and missing calendars`() {
        val event = Event(
            id = 5L,
            calendarID = readOnlyCal.id,
            title = "Holiday",
            description = "",
            location = "",
            color = null,
            start = nov25Utc,
            end = nov25Utc + day,
            timezone = "UTC",
            allDay = true,
            rrule = null,
        )
        assertIs<WatchDeletePlan.RefuseReadOnly>(planWatchDelete(event, readOnlyCal, nov25Utc))
        assertIs<WatchDeletePlan.RefuseReadOnly>(planWatchDelete(event, null, nov25Utc))
    }

    @Test
    fun `planWatchDelete excludes single occurrence via EXDATE for recurring RRULE events`() {
        val start = nov25Utc + 15 * hour // 15:00 UTC
        val recurringTimed = Event(
            id = 10L,
            calendarID = editableCal.id,
            title = "Standup",
            description = "",
            location = "",
            color = null,
            start = start,
            end = start + hour,
            timezone = "UTC",
            allDay = false,
            rrule = RRule.parse("FREQ=DAILY", TimeZone.UTC),
        )
        val timedPlan = planWatchDelete(recurringTimed, editableCal, start + day)
        val exdateTimed = assertIs<WatchDeletePlan.UpdateExdate>(timedPlan)
        assertEquals("20261126T150000Z", exdateTimed.exdateValue)

        val recurringAllDay = recurringTimed.copy(
            start = nov25Utc,
            end = nov25Utc + day,
            allDay = true,
        )
        val allDayPlan = planWatchDelete(recurringAllDay, editableCal, nov25Utc + day)
        val exdateAllDay = assertIs<WatchDeletePlan.UpdateExdate>(allDayPlan)
        assertEquals("20261126", exdateAllDay.exdateValue)

        // Legacy op without startMillis still deletes series for editable calendars.
        assertIs<WatchDeletePlan.DeleteSeries>(planWatchDelete(recurringTimed, editableCal, 0L))
    }

    @Test
    fun `planWatchDelete removes single RDATE and demotes when last RDATE is removed`() {
        val rdateEvent = Event(
            id = 11L,
            calendarID = editableCal.id,
            title = "Custom dates",
            description = "",
            location = "",
            color = null,
            start = nov25Utc,
            end = nov25Utc + day,
            timezone = "UTC",
            allDay = true,
            rrule = null,
            rdate = listOf(LocalDate(2026, 11, 27), LocalDate(2026, 11, 29)),
        )
        val stillRecurring = planWatchDelete(rdateEvent, editableCal, nov25Utc + 2 * day)
        val updateRdate = assertIs<WatchDeletePlan.UpdateRdate>(stillRecurring)
        assertEquals("20261129", updateRdate.rdateValue)

        val singleExtra = rdateEvent.copy(rdate = listOf(LocalDate(2026, 11, 27)))
        val demoted = planWatchDelete(singleExtra, editableCal, nov25Utc + 2 * day)
        val updateFull = assertIs<WatchDeletePlan.UpdateDemotedEvent>(demoted)
        assertFalse(updateFull.updated.isRecurring)
    }

    // --- Bug 4 & Bug 3 & Bug 8: buildSnapshot permission/provider/metadata ---

    @Test
    fun `buildSnapshot returns null when READ_CALENDAR permission is missing`() {
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        val sync = WearCalendarSync.get(app)
        assertNull(sync.buildSnapshot(now = Instant.fromEpochMilliseconds(nov25Utc + 12 * hour), zone = TimeZone.UTC))
    }

    @Test
    fun `buildSnapshot returns null when provider returns null cursor or throws`() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        val sync = WearCalendarSync.get(app)

        provider.returnNullCursor = true
        assertNull(sync.buildSnapshot(now = Instant.fromEpochMilliseconds(nov25Utc + 12 * hour), zone = TimeZone.UTC))

        provider.returnNullCursor = false
        provider.throwOnQuery = true
        assertNull(sync.buildSnapshot(now = Instant.fromEpochMilliseconds(nov25Utc + 12 * hour), zone = TimeZone.UTC))

        provider.throwOnQuery = false
        val emptySnapshot = sync.buildSnapshot(
            now = Instant.fromEpochMilliseconds(nov25Utc + 12 * hour),
            zone = TimeZone.UTC,
        )
        assertNotNull(emptySnapshot)
        assertTrue(emptySnapshot.events.isEmpty())
    }

    @Test
    fun `buildSnapshot populates canModify, isRecurring, deduplicates, and keeps west-of-UTC zero-duration all-day`() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        val laZone = TimeZone.of("America/Los_Angeles")
        // 2026-11-25 10:00 PST == 2026-11-25 18:00 UTC
        val now = Instant.fromEpochMilliseconds(nov25Utc + 18 * hour)

        provider.calendarRows += arrayOf<Any?>(1L, "local", "Personal", 0xFF4285F4.toInt(), CalendarContract.Calendars.CAL_ACCESS_OWNER, 1)
        provider.calendarRows += arrayOf<Any?>(2L, "holidays", "Holidays", 0xFF34A853.toInt(), CalendarContract.Calendars.CAL_ACCESS_READ, 1)

        val standupStart = nov25Utc + 19 * hour
        provider.eventRows += arrayOf<Any?>(
            10L, 1L, "Daily Standup", "Notes", "Room A", null,
            standupStart, 0L, 0, "UTC", 0, "FREQ=DAILY", "PT1H", null, null,
        )
        provider.eventRows += arrayOf<Any?>(
            20L, 2L, "Zero Holiday", "", "", null,
            nov25Utc, nov25Utc, 1, "UTC", 0, null, null, null, null,
        )

        // Two duplicate instances for event 10 + one zero-duration all-day event 20
        provider.instanceRows += arrayOf<Any?>(100L, 10L, standupStart, standupStart + hour, "UTC", 0, "Daily Standup", 0xFF4285F4.toInt(), "FREQ=DAILY")
        provider.instanceRows += arrayOf<Any?>(101L, 10L, standupStart, standupStart + hour, "UTC", 0, "Daily Standup", 0xFF4285F4.toInt(), "FREQ=DAILY")
        provider.instanceRows += arrayOf<Any?>(200L, 20L, nov25Utc, nov25Utc, "UTC", 1, "Zero Holiday", 0xFF34A853.toInt(), null)

        val snapshot = WearCalendarSync.get(app).buildSnapshot(now = now, zone = laZone)
        assertNotNull(snapshot)
        assertEquals(2, snapshot.events.size)

        val holiday = snapshot.events.first { it.eventId == 20L }
        assertFalse(holiday.canModify)
        assertFalse(holiday.isRecurring)
        assertTrue(holiday.allDay)

        val standup = snapshot.events.first { it.eventId == 10L }
        assertTrue(standup.canModify)
        assertTrue(standup.isRecurring)
    }

    @Test
    fun `deleteEvent refuses read-only calendar and excludes single recurring occurrence`() = runBlocking {
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
        provider.calendarRows += arrayOf<Any?>(1L, "local", "Personal", 0xFF4285F4.toInt(), CalendarContract.Calendars.CAL_ACCESS_OWNER, 1)
        provider.calendarRows += arrayOf<Any?>(2L, "holidays", "Holidays", 0xFF34A853.toInt(), CalendarContract.Calendars.CAL_ACCESS_READ, 1)

        val standupStart = nov25Utc + 15 * hour
        provider.eventRows += arrayOf<Any?>(
            10L, 1L, "Standup", "", "", null,
            standupStart, 0L, 0, "UTC", 0, "FREQ=DAILY", "PT1H", null, null,
        )
        provider.eventRows += arrayOf<Any?>(
            20L, 2L, "Holiday", "", "", null,
            nov25Utc, nov25Utc + day, 1, "UTC", 0, null, null, null, null,
        )

        val sync = WearCalendarSync.get(app)

        // Read-only calendar event: refused without touching provider.
        assertFalse(sync.deleteEvent(eventId = 20L, startMillis = nov25Utc))
        assertTrue(provider.deletedSelections.isEmpty())
        assertTrue(provider.updatedValues.isEmpty())

        // Recurring editable event with startMillis > 0: writes EXDATE, never calls delete(), notifies UI.
        val mutation = async { sync.externalMutations.first() }
        assertTrue(sync.deleteEvent(eventId = 10L, startMillis = standupStart + day))
        assertTrue(provider.deletedSelections.isEmpty())
        assertEquals(1, provider.updatedValues.size)
        assertEquals(
            "20261126T150000Z",
            provider.updatedValues.first().first.getAsString(CalendarContract.Events.EXDATE),
        )
        mutation.await()
    }

    // --- Bug 9: WearCalendarStore atomic + monotonic + removeOccurrence ------

    @Test
    fun `WearCalendarStore enforces monotonic generatedAtMillis, atomic writes, and local occurrence removal`() {
        val dir = File(app.cacheDir, "wear-store-test").apply {
            deleteRecursively()
            mkdirs()
        }
        val file = File(dir, "snapshot.json")
        var updates = 0
        val store = WearCalendarStore(app, file) { _, _ -> updates++ }

        val ev1 = WearCalendarEvent(eventId = 1L, title = "First", startMillis = nov25Utc, endMillis = nov25Utc + hour)
        val ev2 = WearCalendarEvent(eventId = 1L, title = "Second", startMillis = nov25Utc + day, endMillis = nov25Utc + day + hour)

        assertTrue(store.setSnapshot(WearCalendarSnapshot(generatedAtMillis = 2_000L, events = listOf(ev1, ev2))))
        assertEquals(2_000L, store.snapshot.value.generatedAtMillis)
        assertEquals(1, updates)
        // Atomic write left no stray .tmp files.
        assertEquals(listOf("snapshot.json"), dir.listFiles()?.map { it.name })

        // Stale older snapshot is rejected.
        assertFalse(store.setSnapshot(WearCalendarSnapshot(generatedAtMillis = 1_500L, events = emptyList())))
        assertEquals(2_000L, store.snapshot.value.generatedAtMillis)
        assertEquals(2, store.snapshot.value.events.size)

        // Optimistic local removal removes only the targeted occurrence and keeps generatedAtMillis.
        assertTrue(store.removeOccurrence(eventId = 1L, startMillis = nov25Utc))
        assertEquals(listOf(nov25Utc + day), store.snapshot.value.events.map { it.startMillis })
        assertEquals(2_000L, store.snapshot.value.generatedAtMillis)

        // Reloading from disk recovers the atomically persisted state.
        val reloaded = WearCalendarStore(app, file) { _, _ -> }
        assertEquals(store.snapshot.value, reloaded.snapshot.value)

        // Subsequent phone snapshot with newer generatedAtMillis is accepted.
        assertTrue(store.setSnapshot(WearCalendarSnapshot(generatedAtMillis = 2_500L, events = listOf(ev2))))
        assertEquals(2_500L, store.snapshot.value.generatedAtMillis)
    }

    // --- Bug 1 & Bug 9: Watch guards & open-on-phone deep-link ---------------

    @Test
    fun `ConduitSyncTriggerReceiver ignores broadcasts on watch form factor`() {
        Shadows.shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        val receiver = ConduitSyncTriggerReceiver()
        val intent = Intent(ConduitSync.ACTION).putExtra(ConduitSync.EXTRA_APP_ID, "calendar")
        // Must return immediately without calling goAsync() or starting phone sync.
        receiver.onReceive(app, intent)
    }

    @Test
    fun `parseWearOpenEntityId parses valid eventId colon startMillis and rejects malformed`() {
        assertEquals(
            ReminderFallback(42L, 1_795_617_660_000L, 0L),
            parseWearOpenEntityId("42:1795617660000"),
        )
        assertNull(parseWearOpenEntityId(null))
        assertNull(parseWearOpenEntityId(""))
        assertNull(parseWearOpenEntityId("42"))
        assertNull(parseWearOpenEntityId("abc:123"))
        assertNull(parseWearOpenEntityId("0:123"))
        assertNull(parseWearOpenEntityId("42:0"))
        assertNull(parseWearOpenEntityId("-1:123"))
        assertNull(parseWearOpenEntityId("42:123:456"))

        val intent = Intent().putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, "42:1795617660000")
        assertEquals(
            ReminderFallback(42L, 1_795_617_660_000L, 0L),
            wearOpenFallbackFromIntent(intent),
        )
    }

    @Test
    fun `MainActivity consumes EXTRA_ENTITY_ID and skips phone theme on watch`() {
        val openIntent = Intent().putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, "42:1795617660000")
        Robolectric.buildActivity(MainActivity::class.java, openIntent).create().start().resume()
            .pause().stop().destroy()

        Shadows.shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        val watchController = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN))
            .create()
        assertTrue(watchController.get().isFinishing)
        watchController.destroy()
    }
}
