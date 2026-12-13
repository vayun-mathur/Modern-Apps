package com.vayunmathur.calendar.platform

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.CalendarContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.calendar.FakeCalendarData
import com.vayunmathur.calendar.Route
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.ui.CalendarScreen
import com.vayunmathur.calendar.ui.EventScreen
import com.vayunmathur.calendar.ui.resolveInstanceColor
import com.vayunmathur.calendar.ui.resolveInstanceTitle
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import com.vayunmathur.calendar.CalendarTestData as D

@RunWith(RobolectricTestRunner::class)
class CalendarStartupPerformanceTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        FakeCalendarData.reset()
        FakeCalendarData.register()
    }

    private fun awaitCondition(
        maxSteps: Int = 300,
        condition: () -> Boolean,
    ) {
        var step = 0
        while (!condition() && step < maxSteps) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
            step++
        }
    }

    private fun registerProvider(provider: ContentProvider) {
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, provider)
    }

    private fun matrixCursor(
        cols: Array<out String>?,
        rows: List<Map<String, Any?>>,
    ): Cursor {
        val projection = cols ?: emptyArray()
        val cursor = MatrixCursor(projection)
        for (row in rows) {
            cursor.addRow(projection.map { row[it] })
        }
        return cursor
    }

    private fun readOnlyProvider(
        onQuery: (
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ) -> Cursor,
    ): ContentProvider =
        object : ContentProvider() {
            override fun onCreate(): Boolean = true

            override fun getType(uri: Uri): String? = null

            override fun insert(
                uri: Uri,
                values: ContentValues?,
            ): Uri? = null

            override fun delete(
                uri: Uri,
                selection: String?,
                selectionArgs: Array<out String>?,
            ): Int = 0

            override fun update(
                uri: Uri,
                values: ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?,
            ): Int = 0

            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor = onQuery(uri, projection, selection, selectionArgs)
        }

    @Test
    fun `hasLoaded and visibleInstances succeed while full event scan is still blocked`() =
        runBlocking {
            val visibleEvent = D.event(id = 10, calendar = D.PERSONAL, title = "FastVisible")
            val hiddenEvent = D.event(id = 20, calendar = D.READONLY, title = "FastHidden")
            val orphanInstance =
                D.instance(
                    id = 303,
                    eventID = 999,
                    title = "OrphanWithCalId",
                    calendarID = D.PERSONAL.id,
                )

            val calRows =
                listOf(
                    FakeCalendarData.calendarRow(D.PERSONAL),
                    FakeCalendarData.calendarRow(D.READONLY),
                )
            val eventRows =
                listOf(
                    FakeCalendarData.eventRow(visibleEvent),
                    FakeCalendarData.eventRow(hiddenEvent),
                )
            val instanceRows =
                listOf(
                    FakeCalendarData.instanceRow(D.instance(visibleEvent, id = 301)),
                    FakeCalendarData.instanceRow(D.instance(hiddenEvent, id = 302)),
                    FakeCalendarData.instanceRow(orphanInstance),
                )

            val fullEventsEntered = CountDownLatch(1)
            val releaseFullEvents = CountDownLatch(1)

            registerProvider(
                readOnlyProvider { uri, projection, _, selectionArgs ->
                    when (uri.pathSegments.firstOrNull()) {
                        "calendars" -> matrixCursor(projection, calRows)
                        "instances" -> matrixCursor(projection, instanceRows)
                        "reminders" -> matrixCursor(projection, emptyList())
                        "events" -> {
                            if (selectionArgs == null) {
                                fullEventsEntered.countDown()
                                releaseFullEvents.await(5, TimeUnit.SECONDS)
                            }
                            matrixCursor(projection, eventRows)
                        }
                        else -> matrixCursor(projection, emptyList())
                    }
                },
            )

            val vm = CalendarViewModel(app)
            try {
                assertTrue(fullEventsEntered.await(5, TimeUnit.SECONDS), "Full event scan did not start in parallel")
                awaitCondition { vm.hasLoaded.value }
                // Startup must already be ready for Route.Calendar even while events are blocked.
                assertTrue(vm.hasLoaded.value)
                assertFalse(vm.eventsLoaded.value)
                assertEquals(2, vm.calendars.value.size)
                assertEquals(true, vm.calendarVisibility.value[D.PERSONAL.id])
                assertEquals(false, vm.calendarVisibility.value[D.READONLY.id])

                val start = Instant.fromEpochMilliseconds(D.at(D.TODAY, 0))
                val end = Instant.fromEpochMilliseconds(D.at(D.TODAY.plus(DatePeriod(days = 2)), 0))
                val earlyVisible = vm.visibleInstances(start, end)
                // Visible calendar instances show immediately; hidden calendar instances are filtered out.
                assertEquals(
                    listOf("FastVisible", "OrphanWithCalId"),
                    earlyVisible.map { it.eventTitle },
                )
                assertEquals(D.PERSONAL.id, earlyVisible[0].calendarID)
            } finally {
                releaseFullEvents.countDown()
            }

            awaitCondition { vm.eventsLoaded.value }
            assertTrue(vm.eventsLoaded.value)
            assertEquals(2, vm.events.value.size)

            // Once full events finish loading, visibleInstances reconciles against live events and drops orphans.
            val start = Instant.fromEpochMilliseconds(D.at(D.TODAY, 0))
            val end = Instant.fromEpochMilliseconds(D.at(D.TODAY.plus(DatePeriod(days = 2)), 0))
            val reconciled = vm.visibleInstances(start, end)
            assertEquals(listOf("FastVisible"), reconciled.map { it.eventTitle })
        }

    @Test
    fun `queryAllEventsParallelOrNull queries events and reminders concurrently and can skip reminders`() =
        runBlocking {
            val ev = D.event(id = 10, title = "ParallelEvent")
            val eventRows = listOf(FakeCalendarData.eventRow(ev))
            val reminderRows =
                listOf(
                    mapOf(CalendarContract.Reminders.EVENT_ID to 10L, CalendarContract.Reminders.MINUTES to 30),
                    mapOf(CalendarContract.Reminders.EVENT_ID to 10L, CalendarContract.Reminders.MINUTES to 5),
                )
            val barrier = CyclicBarrier(2)
            val reminderQueries = AtomicInteger(0)

            registerProvider(
                readOnlyProvider { uri, projection, selection, _ ->
                    when (uri.pathSegments.firstOrNull()) {
                        "events" -> {
                            if (selection != null && !barrier.isBroken) {
                                runCatching { barrier.await(5, TimeUnit.SECONDS) }
                            }
                            matrixCursor(projection, eventRows)
                        }
                        "reminders" -> {
                            reminderQueries.incrementAndGet()
                            barrier.await(5, TimeUnit.SECONDS)
                            matrixCursor(projection, reminderRows)
                        }
                        else -> matrixCursor(projection, emptyList())
                    }
                },
            )

            // If events and reminders ran sequentially, the 2-party CyclicBarrier would time out and break.
            val withReminders = Event.queryAllEventsParallelOrNull(app, includeReminders = true)
            assertFalse(barrier.isBroken, "Events and reminders did not run concurrently")
            assertNotNull(withReminders)
            assertEquals(1, withReminders.size)
            assertEquals(listOf(5, 30), withReminders[0].reminders)
            assertEquals(1, reminderQueries.get())

            // Re-register with a fresh provider to prove includeReminders = false never hits Reminders.
            reminderQueries.set(0)
            registerProvider(
                readOnlyProvider { uri, projection, _, _ ->
                    when (uri.pathSegments.firstOrNull()) {
                        "events" -> matrixCursor(projection, eventRows)
                        "reminders" -> {
                            reminderQueries.incrementAndGet()
                            matrixCursor(projection, reminderRows)
                        }
                        else -> matrixCursor(projection, emptyList())
                    }
                },
            )
            val withoutReminders = Event.queryAllEventsParallelOrNull(app, includeReminders = false)
            assertNotNull(withoutReminders)
            assertEquals(emptyList(), withoutReminders[0].reminders)
            assertEquals(0, reminderQueries.get())
        }

    @Test
    fun `queryEventByIdParallel fetches single event with its reminders and ignores deleted or missing`() =
        runBlocking {
            val target = D.event(id = 42, title = "SingleTarget", location = "Room 42")
            val other = D.event(id = 43, title = "OtherEvent")
            val deleted = D.event(id = 44, title = "DeletedEvent")
            FakeCalendarData.events =
                listOf(
                    FakeCalendarData.eventRow(target),
                    FakeCalendarData.eventRow(other),
                    FakeCalendarData.eventRow(deleted, deleted = 1),
                )
            FakeCalendarData.reminders =
                listOf(
                    mapOf(CalendarContract.Reminders.EVENT_ID to 42L, CalendarContract.Reminders.MINUTES to 15),
                    mapOf(CalendarContract.Reminders.EVENT_ID to 43L, CalendarContract.Reminders.MINUTES to 60),
                    mapOf(CalendarContract.Reminders.EVENT_ID to 42L, CalendarContract.Reminders.MINUTES to 5),
                )

            val loaded = Event.queryEventByIdParallel(app, 42L)
            assertNotNull(loaded)
            assertEquals("SingleTarget", loaded.title)
            assertEquals("Room 42", loaded.location)
            assertEquals(listOf(5, 15), loaded.reminders)
            assertNull(Event.queryEventByIdParallel(app, 44L))
            assertNull(Event.queryEventByIdParallel(app, 999L))
        }

    @Test
    fun `stale startup event load does not overwrite newer mutation`() {
        val oldEvent = D.event(id = 1, title = "StaleStartupEvent")
        val newEvent = D.event(id = 2, title = "FreshMutationEvent")

        val firstScanEntered = CountDownLatch(1)
        val releaseFirstScan = CountDownLatch(1)
        val fullScanCount = AtomicInteger(0)
        val currentEventRows = AtomicReference(listOf(FakeCalendarData.eventRow(oldEvent)))

        registerProvider(
            object : ContentProvider() {
                override fun onCreate(): Boolean = true

                override fun getType(uri: Uri): String? = null

                override fun delete(
                    uri: Uri,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                ): Int = 0

                override fun update(
                    uri: Uri,
                    values: ContentValues?,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                ): Int = 0

                override fun insert(
                    uri: Uri,
                    values: ContentValues?,
                ): Uri {
                    if (uri.pathSegments.firstOrNull() == "events") {
                        currentEventRows.set(listOf(FakeCalendarData.eventRow(newEvent)))
                    }
                    return Uri.withAppendedPath(uri, "2")
                }

                override fun query(
                    uri: Uri,
                    projection: Array<out String>?,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                    sortOrder: String?,
                ): Cursor =
                    when (uri.pathSegments.firstOrNull()) {
                        "calendars" -> matrixCursor(projection, listOf(FakeCalendarData.calendarRow(D.PERSONAL)))
                        "reminders" -> matrixCursor(projection, emptyList())
                        "events" -> {
                            val snapshot = currentEventRows.get()
                            if (fullScanCount.incrementAndGet() == 1) {
                                firstScanEntered.countDown()
                                releaseFirstScan.await(5, TimeUnit.SECONDS)
                            }
                            matrixCursor(projection, snapshot)
                        }
                        else -> matrixCursor(projection, emptyList())
                    }
            },
        )

        val vm = CalendarViewModel(app)
        try {
            assertTrue(firstScanEntered.await(5, TimeUnit.SECONDS))
            awaitCondition { vm.hasLoaded.value }
            // Perform a mutation while the initial slow scan is still blocked.
            vm.upsertEvent(null, newEvent.toContentValues(D.PERSONAL.id))
            awaitCondition { vm.events.value.any { it.title == "FreshMutationEvent" } }
        } finally {
            releaseFirstScan.countDown()
        }

        // Give the stale startup coroutine plenty of time to finish; it must NOT overwrite FreshMutationEvent.
        Thread.sleep(100)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("FreshMutationEvent"), vm.events.value.map { it.title })
    }

    @Test
    fun `filterVisibleInstances handles pre-load calendarID and post-load event reconciliation`() {
        val visibleEv = D.event(id = 10, calendar = D.PERSONAL, title = "Shown")
        val hiddenEv = D.event(id = 20, calendar = D.READONLY, title = "Hidden")
        val instVisible = D.instance(visibleEv, id = 101)
        val instHidden = D.instance(hiddenEv, id = 102)
        val instOrphan = D.instance(id = 103, eventID = 999, title = "Orphan", calendarID = D.PERSONAL.id)
        val instNoCalId = D.instance(id = 104, eventID = 10, title = "NoCalId", calendarID = null)

        val vis = mapOf(D.PERSONAL.id to true, D.READONLY.id to false)
        val all = listOf(instVisible, instHidden, instOrphan, instNoCalId)

        // Pre-eventsLoaded (eventsById == null): filters by Instance.calendarID directly.
        val preLoad = filterVisibleInstances(all, vis, eventsById = null)
        assertEquals(listOf(101L, 103L), preLoad.map { it.id })

        // Post-eventsLoaded: drops orphan, keeps legacy no-calId row via event.calendarID.
        val eventsById = mapOf<Long?, Event>(10L to visibleEv, 20L to hiddenEv)
        val postLoad = filterVisibleInstances(all, vis, eventsById = eventsById)
        assertEquals(listOf(101L, 104L), postLoad.map { it.id })
    }

    @Test
    fun `resolveInstanceTitle and resolveInstanceColor fall back cleanly when full event not yet loaded`() {
        val ev = D.event(id = 10, calendar = D.PERSONAL, title = "FromEvent", color = 0xFF112233.toInt())
        val inst = D.instance(ev).copy(eventTitle = "FromInstance", color = 0xFF445566.toInt())
        val calendars = mapOf(D.PERSONAL.id to D.PERSONAL)

        // When event is loaded, prefer event fields.
        assertEquals("FromEvent", resolveInstanceTitle(inst, ev))
        assertEquals(0xFF112233.toInt(), resolveInstanceColor(inst, ev, calendars))

        // When event is null, fall back to instance title and DISPLAY_COLOR.
        assertEquals("FromInstance", resolveInstanceTitle(inst, null))
        assertEquals(0xFF445566.toInt(), resolveInstanceColor(inst, null, calendars))

        // When instance color is 0 and event is null, fall back to calendar color, then grey.
        val zeroColorInst = inst.copy(color = 0)
        assertEquals(D.PERSONAL.color, resolveInstanceColor(zeroColorInst, null, calendars))
        assertEquals(0xFF808080.toInt(), resolveInstanceColor(zeroColorInst, null, emptyMap()))
    }

    @Test
    fun `home views render visible instances immediately even when full events list is empty`() {
        val inst =
            D.instance(
                id = 501,
                eventID = 50,
                title = "InstantHomeEvent",
                calendarID = D.PERSONAL.id,
            )
        val actions =
            object : CalendarActions {
                override suspend fun visibleInstances(
                    start: Instant,
                    end: Instant,
                ): List<Instance> = listOf(inst)
            }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CalendarScreen(
                state =
                    CalendarUiState(
                        layout = CalendarViewModel.CalendarLayout.Agenda,
                        dateViewing = D.TODAY,
                        today = D.TODAY,
                        events = emptyList(),
                        calendars = mapOf(D.PERSONAL.id to D.PERSONAL),
                        calendarVisibility = mapOf(D.PERSONAL.id to true),
                    ),
                actions = actions,
            )
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithText("InstantHomeEvent").assertIsDisplayed()
    }

    @Test
    fun `EventScreen resolves single event directly while background full scan is blocked`() {
        val detailEvent =
            D.event(
                id = 77,
                calendar = D.PERSONAL,
                title = "DeepLinkEvent",
                location = "Fast Room",
            )
        val detailInstance = D.instance(detailEvent, id = 777)
        val releaseFullScan = CountDownLatch(1)

        registerProvider(
            readOnlyProvider { uri, projection, _, selectionArgs ->
                when (uri.pathSegments.firstOrNull()) {
                    "calendars" -> matrixCursor(projection, listOf(FakeCalendarData.calendarRow(D.PERSONAL)))
                    "reminders" ->
                        matrixCursor(
                            projection,
                            listOf(
                                mapOf(
                                    CalendarContract.Reminders.EVENT_ID to 77L,
                                    CalendarContract.Reminders.MINUTES to 10,
                                ),
                            ),
                        )
                    "events" -> {
                        if (selectionArgs == null) {
                            releaseFullScan.await(5, TimeUnit.SECONDS)
                        }
                        matrixCursor(projection, listOf(FakeCalendarData.eventRow(detailEvent)))
                    }
                    else -> matrixCursor(projection, emptyList())
                }
            },
        )

        val vm = CalendarViewModel(app)
        try {
            awaitCondition { vm.hasLoaded.value }
            assertFalse(vm.eventsLoaded.value)

            val stack = NavBackStack<Route>(arrayOf(Route.Calendar, Route.Event(detailInstance)))
            rule.setContent { EventScreen(vm, detailInstance, stack) }
            rule.waitUntil(5_000) {
                rule.onNodeWithText("DeepLinkEvent").let {
                    runCatching {
                        it.assertIsDisplayed()
                        true
                    }.getOrDefault(false)
                }
            }
            rule.onNodeWithText("DeepLinkEvent").assertIsDisplayed()
            rule.onNodeWithText("Fast Room").assertIsDisplayed()
            rule.onNodeWithText("Event not found").assertDoesNotExist()
        } finally {
            releaseFullScan.countDown()
        }
    }
}
