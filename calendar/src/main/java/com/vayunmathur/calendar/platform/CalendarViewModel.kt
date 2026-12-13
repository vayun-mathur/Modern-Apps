package com.vayunmathur.calendar.platform
import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.provider.CalendarContract
import androidx.annotation.StringRes
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.CalendarPrefs
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.domain.writeIcs
import com.vayunmathur.calendar.ui.readSharedIcsEvents
import com.vayunmathur.calendar.widget.CalendarGlanceWidget
import com.vayunmathur.calendar.widget.CalendarMonthGlanceWidget
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Implements the screens' actions interfaces (see `CalendarUiContract`) so a binder can
 * hand itself straight to a stateless screen; the navigating members keep their no-op
 * defaults and are overridden per screen, since the ViewModel has no back stack.
 */
class CalendarViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle?,
) : AndroidViewModel(application), CalendarActions, EventActions, SettingsActions {

    constructor(application: Application) : this(application, null)

    // Serializes provider write + reload pairs (e.g. scoped recurring edits that issue two calls
    // back-to-back) so an earlier read cannot overwrite a later write's cached events/reminders.
    private val providerMutex = Mutex()
    private val eventsGeneration = AtomicLong(0)

    private val _events = MutableStateFlow<List<Event>>(emptyList())
    val events: StateFlow<List<Event>> = _events.asStateFlow()

    // True once a full event + reminder snapshot has landed (from startup background load or a mutation).
    private val _eventsLoaded = MutableStateFlow(false)
    val eventsLoaded: StateFlow<Boolean> = _eventsLoaded.asStateFlow()

    private val _calendars = MutableStateFlow<List<Calendar>>(emptyList())
    val calendars: StateFlow<List<Calendar>> = _calendars.asStateFlow()

    // map calendarId -> visible (whether to render events from that calendar)
    private val _calendarVisibility = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    val calendarVisibility: StateFlow<Map<Long, Boolean>> = _calendarVisibility.asStateFlow()

    // Explicit initial-load completion flag so Navigation holds Route.Loading until calendars
    // and visibility are ready, without waiting for the full historical event + reminder scan.
    private val _hasLoaded = MutableStateFlow(false)
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val _lastViewedDate = MutableStateFlow<LocalDate?>(null)
    val lastViewedDate: StateFlow<LocalDate?> = _lastViewedDate.asStateFlow()

    /** Calendar view layouts the user can pick, each with short and full label resources. */
    enum class CalendarLayout(@StringRes val shortNameRes: Int, @StringRes val prettyNameRes: Int) {
        Agenda(R.string.layout_short_agenda, R.string.layout_agenda),
        Day(R.string.layout_short_day, R.string.layout_day),
        WorkWeek(R.string.layout_short_work_week, R.string.layout_work_week),
        FullWeek(R.string.layout_short_full_week, R.string.layout_full_week),
        Month(R.string.layout_short_month, R.string.layout_month),
        MonthAgenda(R.string.layout_short_month_agenda, R.string.layout_month_agenda),
        WorkWeekSummary(R.string.layout_short_work_week_summary, R.string.layout_work_week_summary),
        FullWeekSummary(R.string.layout_short_full_week_summary, R.string.layout_full_week_summary),
        WorkWeekCompact(R.string.layout_short_work_week_compact, R.string.layout_work_week_compact),
        FullWeekCompact(R.string.layout_short_full_week_compact, R.string.layout_full_week_compact)
    }

    private val pendingLayoutWrites = AtomicInteger(0)
    private val pendingThemeWrites = AtomicInteger(0)

    private val _currentLayout = MutableStateFlow(
        CalendarPrefs.getLayoutName(application)
            ?.let { runCatching { CalendarLayout.valueOf(it) }.getOrNull() }
            ?: CalendarLayout.FullWeek
    )
    val currentLayout: StateFlow<CalendarLayout> = _currentLayout.asStateFlow()

    override fun setLayout(layout: CalendarLayout) {
        _currentLayout.value = layout
        pendingLayoutWrites.incrementAndGet()
        viewModelScope.launch {
            try {
                CalendarPrefs.setLayoutName(getApplication(), layout.name)
            } finally {
                pendingLayoutWrites.decrementAndGet()
            }
        }
    }

    /** Light/dark preference: follow the system, or force light or dark. */
    enum class ThemeMode(@StringRes val prettyNameRes: Int) {
        System(R.string.theme_system_default),
        Light(R.string.theme_light),
        Dark(R.string.theme_dark),
    }

    private val _themeMode = MutableStateFlow(
        CalendarPrefs.getThemeModeName(application)
            ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.System
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    override fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        pendingThemeWrites.incrementAndGet()
        viewModelScope.launch {
            try {
                CalendarPrefs.setThemeModeName(getApplication(), mode.name)
            } finally {
                pendingThemeWrites.decrementAndGet()
            }
        }
    }

    // The last calendar the user actively picked in the event calendar picker.
    // Used as the default selection when creating a new event.
    fun getDefaultCalendarId(): Long? = CalendarPrefs.getDefaultCalendarId(getApplication())

    fun setDefaultCalendar(id: Long) {
        viewModelScope.launch {
            CalendarPrefs.setDefaultCalendarId(getApplication(), id)
        }
    }

    /** Default reminders (minutes before start) applied to new events in calendar [calendarId]. */
    fun getDefaultReminders(calendarId: Long): List<Int> =
        CalendarPrefs.getDefaultReminders(getApplication(), calendarId)

    /**
     * Persist the per-calendar default reminders. When [applyToExisting] is true the same set is
     * written onto every event already in that calendar; otherwise only new events pick it up.
     */
    fun setDefaultReminders(calendarId: Long, minutes: List<Int>, applyToExisting: Boolean) {
        val normalized = minutes.distinct().sorted()
        viewModelScope.launch {
            CalendarPrefs.setDefaultReminders(getApplication(), calendarId, normalized)
            if (!applyToExisting) return@launch
            withContext(Dispatchers.IO) {
                providerMutex.withLock {
                    val app = getApplication<Application>()
                    val affected = _events.value.filter { it.calendarID == calendarId && it.id != null }
                    affected.forEach { ev ->
                        val evId = ev.id ?: return@forEach
                        app.contentResolver.writeReminders(evId, normalized)
                        try {
                            app.contentResolver.update(
                                CalendarContract.Events.CONTENT_URI,
                                ContentValues().apply {
                                    put(CalendarContract.Events.HAS_ALARM, if (normalized.isEmpty()) 0 else 1)
                                },
                                "${CalendarContract.Events._ID} = ?",
                                arrayOf(evId.toString()),
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (expected: Exception) {
                            Log.error("CalendarViewModel", "Error applying default reminders", expected)
                        }
                    }
                    reloadEventsLocked(app)
                    ReminderScheduler.reconcileAll(app, _events.value)
                    updateWidgets()
                }
            }
        }
    }

    fun setLastViewedDate(d: LocalDate?) {
        _lastViewedDate.value = d
    }

    // Currently selected/viewed date in the calendar UI. Starts at today on fresh
    // launch and restores from SavedStateHandle across process death.
    private val _selectedDate = MutableStateFlow(
        savedStateHandle?.get<Long>(KEY_SELECTED_DATE)
            ?.let { runCatching { LocalDate.fromEpochDays(it) }.getOrNull() }
            ?: Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date,
    )
    val selectedDate: StateFlow<LocalDate> = _selectedDate.asStateFlow()

    override fun setSelectedDate(date: LocalDate) {
        _selectedDate.value = date
        savedStateHandle?.set(KEY_SELECTED_DATE, date.toEpochDays())
    }

    // Parsed-ICS state for the import dialog. null = not yet parsed (or cleared);
    // empty list = parsed and found nothing; non-empty = parsed events ready to import.
    private val _parsedIcsEvents = MutableStateFlow<List<Event>?>(null)
    val parsedIcsEvents: StateFlow<List<Event>?> = _parsedIcsEvents.asStateFlow()

    /** Parses every [uris] off the main thread and exposes the result via [parsedIcsEvents]. */
    fun parseIcsUris(uris: List<Uri>) {
        if (uris.isEmpty()) {
            _parsedIcsEvents.value = emptyList()
            return
        }
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val allEvents = mutableListOf<Event>()
            uris.forEach { uri ->
                try {
                    allEvents.addAll(readSharedIcsEvents(app.contentResolver, uri))
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.error("CalendarViewModel", "Error parsing ICS file: $uri", expected)
                }
            }
            _parsedIcsEvents.value = allEvents
        }
    }

    /** Clears any parsed-ICS state held in the VM (called when the import dialog dismisses). */
    fun clearParsedIcs() {
        _parsedIcsEvents.value = null
    }

    /**
     * Inserts the previously parsed [events] into the calendar with id [calendarId].
     * Runs off the main thread; invokes [onDone] on the main thread when complete (or on failure).
     *
     * Events are inserted one by one rather than via `bulkInsert` because `bulkInsert`
     * returns only a count, not the new row ids — and reminders live in
     * `CalendarContract.Reminders`, which needs the event id. Each event's
     * [Event.reminders] (from VALARM triggers on the import path) are written
     * explicitly and `HAS_ALARM` is set, mirroring [upsertEvent].
     */
    fun importIcsEvents(
        events: List<Event>,
        calendarId: Long,
        onDone: () -> Unit = {},
    ) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val importFailed = withContext(Dispatchers.IO) {
                providerMutex.withLock {
                    try {
                        for (event in events) {
                            val newUri = app.contentResolver.insert(
                                CalendarContract.Events.CONTENT_URI,
                                event.toContentValues(calendarId).apply {
                                    put(
                                        CalendarContract.Events.HAS_ALARM,
                                        if (event.reminders.isEmpty()) 0 else 1,
                                    )
                                },
                            )
                            val newId = newUri?.lastPathSegment?.toLongOrNull()
                            if (newId != null && event.reminders.isNotEmpty()) {
                                app.contentResolver.writeReminders(newId, event.reminders)
                            }
                        }
                        reloadEventsLocked(app)
                        ReminderScheduler.reconcileAll(app, _events.value)
                        false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (expected: Exception) {
                        Log.error("CalendarViewModel", "Error importing events", expected)
                        true
                    }
                }
            }
            if (importFailed) {
                AppMessages.show(app.getString(R.string.import_ics_failed))
            }
            updateWidgets()
            onDone()
        }
    }

    /**
     * Writes the app's events to [uri] as RFC 5545. A [calendarId] limits the export to that one
     * calendar; without it every currently-visible calendar is included.
     */
    fun exportIcs(uri: Uri, calendarId: Long? = null) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                val visible = _calendarVisibility.value
                val events = loadAllEvents(app).filter { event ->
                    if (calendarId != null) event.calendarID == calendarId
                    else visible[event.calendarID] != false
                }
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.bufferedWriter().use { writer -> writeIcs(events, writer) }
                } ?: error("Could not open $uri for writing")
                app.getString(R.string.export_ics_success)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.error("CalendarViewModel", "Error exporting ICS to $uri", expected)
                app.getString(R.string.export_ics_failed_format, expected.message ?: expected.javaClass.simpleName)
            }
            withContext(Dispatchers.Main) { AppMessages.show(message) }
        }
    }

    private suspend fun loadAllEvents(app: Application): List<Event> =
        Event.queryAllEventsParallelOrNull(app) ?: emptyList()

    /** Reloads all events+reminders inside [providerMutex], advancing [eventsGeneration]. */
    private suspend fun reloadEventsLocked(app: Application) {
        eventsGeneration.incrementAndGet()
        _events.value = loadAllEvents(app)
        _eventsLoaded.value = true
    }

    /**
     * Loads a single event (with its reminders) directly by primary key so detail/editor screens
     * opened before the background full event scan finishes do not block or flash "not found".
     */
    suspend fun loadEventById(eventId: Long): Event? =
        withContext(Dispatchers.IO) {
            Event.queryEventByIdParallel(getApplication(), eventId)
        }

    fun loadData() {
        launchParallelLoad(updateWidgetsOnEvents = false)
    }

    private fun launchParallelLoad(updateWidgetsOnEvents: Boolean) {
        val app = getApplication<Application>()
        val generation = eventsGeneration.incrementAndGet()
        viewModelScope.launch(Dispatchers.IO) {
            // Start full events + reminders in parallel immediately, while allowing
            // Route.Loading -> Route.Calendar as soon as the lightweight calendars query finishes.
            val eventsJob = async { loadAllEvents(app) }
            try {
                val loaded = Calendar.getAllCalendars(app)
                _calendars.value = loaded
                // initialize visibility from provider's VISIBLE flag
                _calendarVisibility.value = loaded.associate { cal -> cal.id to cal.visible }
                _hasLoaded.value = true
            } catch (e: CancellationException) {
                eventsJob.cancel()
                throw e
            } catch (expected: Exception) {
                Log.error("CalendarViewModel", "Error loading calendar data", expected)
                _hasLoaded.value = true
            }
            applyLoadedEvents(generation, eventsJob, updateWidgetsOnEvents)
        }
    }

    private suspend fun applyLoadedEvents(
        generation: Long,
        eventsJob: Deferred<List<Event>>,
        updateWidgetsOnEvents: Boolean,
    ) {
        try {
            val loadedEvents = eventsJob.await()
            var applied = false
            providerMutex.withLock {
                if (eventsGeneration.get() == generation) {
                    _events.value = loadedEvents
                    _eventsLoaded.value = true
                    applied = true
                }
            }
            if (applied && updateWidgetsOnEvents) {
                updateWidgets()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            Log.error("CalendarViewModel", "Error loading calendar events", expected)
            providerMutex.withLock {
                if (eventsGeneration.get() == generation) {
                    _eventsLoaded.value = true
                }
            }
        }
    }

    init {
        val wearSync = com.vayunmathur.calendar.sync.WearCalendarSync.get(application)
        wearSync.start()
        // Calendar changes republish the wear snapshot (coalesced in the sync).
        viewModelScope.launch {
            events.collect { wearSync.onCalendarChanged() }
        }
        // Watch-originated deletes mutate the provider directly; refresh live UI state.
        viewModelScope.launch {
            wearSync.externalMutations.collect { reloadAll() }
        }
        loadData()
        viewModelScope.launch {
            CalendarPrefs.layoutNameFlow(application).collect { saved ->
                if (pendingLayoutWrites.get() == 0) {
                    runCatching { CalendarLayout.valueOf(saved) }.onSuccess { _currentLayout.value = it }
                }
            }
        }
        viewModelScope.launch {
            CalendarPrefs.themeModeNameFlow(application).collect { saved ->
                if (pendingThemeWrites.get() == 0) {
                    runCatching { ThemeMode.valueOf(saved) }.onSuccess { _themeMode.value = it }
                }
            }
        }
    }

    fun updateWidgets() {
        viewModelScope.launch {
            CalendarGlanceWidget().updateAll(getApplication())
            CalendarMonthGlanceWidget().updateAll(getApplication())
        }
    }

    /**
     * Loads calendar instances between [start] and [end] off the main thread, filtered to
     * visible calendars. Uses [Instance.calendarID] directly so startup renders immediately
     * without waiting for the full event scan, then reconciles against loaded events once
     * available to drop any stale sync-deleted rows.
     */
    override suspend fun visibleInstances(start: Instant, end: Instant): List<Instance> =
        withContext(Dispatchers.IO) {
            val app = getApplication<Application>()
            val visibility = _calendarVisibility.value
            val eventsById = if (_eventsLoaded.value) _events.value.associateBy { it.id } else null
            filterVisibleInstances(
                instances = Instance.getInstances(app, start, end),
                calendarVisibility = visibility,
                eventsById = eventsById,
            )
        }

    private suspend fun refreshCalendarsAndWidgets() {
        val app = getApplication<Application>()
        val loaded = Calendar.getAllCalendars(app)
        _calendars.value = loaded
        _calendarVisibility.value = loaded.associate { it.id to it.visible }
        updateWidgets()
        com.vayunmathur.calendar.sync.WearCalendarSync.get(app).onCalendarChanged()
    }

    /** Reload calendars and events from the provider (e.g. after holiday calendars change). */
    fun reloadAll() {
        launchParallelLoad(updateWidgetsOnEvents = true)
    }

    override fun setCalendarVisibility(calendarId: Long, visible: Boolean) {
        val app = getApplication<Application>()
        // write to the provider's Calendars.VISIBLE field for that calendar
        val values = ContentValues().apply { put(CalendarContract.Calendars.VISIBLE, if (visible) 1 else 0) }
        val uri = CalendarContract.Calendars.CONTENT_URI
        viewModelScope.launch(Dispatchers.IO) {
            providerMutex.withLock {
                try {
                    app.contentResolver.update(
                        uri,
                        values,
                        "${CalendarContract.Calendars._ID} = ?",
                        arrayOf(calendarId.toString()),
                    )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (expected: Exception) {
                        Log.error("CalendarViewModel", "Error setting calendar visibility", expected)
                        withContext(Dispatchers.Main) {
                            AppMessages.show(app.getString(R.string.calendar_update_failed))
                        }
                    }
                refreshCalendarsAndWidgets()
            }
        }
    }

    /**
     * Deletes the whole series for [eventId] from the provider.
     *
     * Imported and recurring events reported undeletable (#825): marking DELETED only asked
     * a sync adapter to delete later, which for a local calendar never comes. A real
     * `delete()` removes the row now; the DELETED-flag update stays as the fallback when
     * the provider refuses it.
     */
    override fun deleteEventSeries(eventId: Long) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = providerMutex.withLock {
                val count = try {
                    app.contentResolver.delete(
                        CalendarContract.Events.CONTENT_URI,
                        "${CalendarContract.Events._ID} = ?",
                        arrayOf(eventId.toString()),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.error("CalendarViewModel", "Error deleting event", expected)
                    0
                }
                if (count > 0) {
                    reloadEventsLocked(app)
                    ReminderScheduler.reconcileAll(app, _events.value)
                    updateWidgets()
                }
                count
            }
            if (deleted <= 0) {
                // The provider refused the delete (e.g. a read-only calendar it would not
                // remove): flag it instead so the row at least hides from our queries.
                upsertEvent(eventId, ContentValues().apply {
                    put(CalendarContract.Events.DELETED, 1)
                })
                withContext(Dispatchers.Main) {
                    AppMessages.show(app.getString(R.string.event_delete_failed))
                }
            }
        }
    }

    /**
     * Removes one occurrence starting at [instanceBeginTime] from the series for [eventId].
     *
     * RRULE occurrences are excluded via EXDATE; RDATE occurrences live in the event's own
     * date list instead, so those are stripped there. A non-series event has no occurrence
     * to cut out, so deleting its "instance" deletes the event.
     */
    override fun deleteEventInstance(eventId: Long, instanceBeginTime: Long) {
        val cached = _events.value.find { it.id == eventId }
        if (cached != null) {
            applyDeleteEventInstance(cached, eventId, instanceBeginTime)
            return
        }
        if (_eventsLoaded.value) return
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val event = Event.queryEventByIdParallel(app, eventId, includeReminders = false) ?: return@launch
            applyDeleteEventInstance(event, eventId, instanceBeginTime)
        }
    }

    private fun applyDeleteEventInstance(event: Event, eventId: Long, instanceBeginTime: Long) {
        if (!event.isRecurring) {
            deleteEventSeries(eventId)
            return
        }
        upsertEvent(eventId, buildDeleteOccurrenceValues(event, instanceBeginTime))
    }

    // Insert or update event using ContentValues. If eventId is null -> insert, otherwise update.
    // When [reminders] is non-null, the event's reminders are replaced with the given
    // minutes-before list (and HAS_ALARM is set accordingly). Runs off the main thread.
    fun upsertEvent(eventId: Long?, values: ContentValues, reminders: List<Int>? = null) {
        val app = getApplication<Application>()
        val uri = CalendarContract.Events.CONTENT_URI
        if (reminders != null) {
            values.put(CalendarContract.Events.HAS_ALARM, if (reminders.isEmpty()) 0 else 1)
        }
        viewModelScope.launch(Dispatchers.IO) {
            providerMutex.withLock {
                try {
                    if (eventId == null) {
                        val newUri = app.contentResolver.insert(uri, values)
                        val newId = newUri?.lastPathSegment?.toLongOrNull()
                        if (newId != null && reminders != null) app.contentResolver.writeReminders(newId, reminders)
                    } else {
                        app.contentResolver.update(
                            uri,
                            values,
                            "${CalendarContract.Events._ID} = ?",
                            arrayOf(eventId.toString()),
                        )
                        if (reminders != null) app.contentResolver.writeReminders(eventId, reminders)
                    }
                    reloadEventsLocked(app)
                    ReminderScheduler.reconcileAll(app, _events.value)
                    updateWidgets()
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.error("CalendarViewModel", "Error upserting event", expected)
                    withContext(Dispatchers.Main) {
                        AppMessages.show(app.getString(R.string.event_save_failed))
                    }
                }
            }
        }
    }


    // set the calendar color in the provider and refresh cached calendars
    fun setCalendarColor(calendarId: Long, colorInt: Int) {
        val app = getApplication<Application>()
        val values = ContentValues().apply { put(CalendarContract.Calendars.CALENDAR_COLOR, colorInt) }
        val uri = CalendarContract.Calendars.CONTENT_URI
        viewModelScope.launch(Dispatchers.IO) {
            providerMutex.withLock {
                try {
                    app.contentResolver.update(
                        uri,
                        values,
                        "${CalendarContract.Calendars._ID} = ?",
                        arrayOf(calendarId.toString()),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.error("CalendarViewModel", "Error setting calendar color", expected)
                    withContext(Dispatchers.Main) {
                        AppMessages.show(app.getString(R.string.calendar_update_failed))
                    }
                }
                refreshCalendarsAndWidgets()
            }
        }
    }

    // rename

    // rename a calendar's display name
    fun renameCalendar(calendarId: Long, newDisplayName: String) {
        val app = getApplication<Application>()
        val cal = calendars.value.find { it.id == calendarId }
        if (cal == null || !cal.canModify) {
            Log.error("CalendarViewModel", "Attempted to rename a readonly or non-existent calendar")
            return
        }
        val values = ContentValues().apply {
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, newDisplayName)
            put(CalendarContract.Calendars.NAME, newDisplayName)
        }
        val uri = CalendarContract.Calendars.CONTENT_URI
        viewModelScope.launch(Dispatchers.IO) {
            providerMutex.withLock {
                try {
                    app.contentResolver.update(
                        uri,
                        values,
                        "${CalendarContract.Calendars._ID} = ?",
                        arrayOf(calendarId.toString()),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.error("CalendarViewModel", "Error renaming calendar", expected)
                    withContext(Dispatchers.Main) {
                        AppMessages.show(app.getString(R.string.calendar_update_failed))
                    }
                }
                refreshCalendarsAndWidgets()
            }
        }
    }

    // delete a calendar and refresh caches
    fun deleteCalendar(calendarId: Long) {
        val app = getApplication<Application>()
        val cal = calendars.value.find { it.id == calendarId }
        if (cal == null || !cal.canModify) {
            Log.error("CalendarViewModel", "Attempted to delete a readonly or non-existent calendar")
            return
        }
        val uri = CalendarContract.Calendars.CONTENT_URI
        viewModelScope.launch(Dispatchers.IO) {
            providerMutex.withLock {
                try {
                    app.contentResolver.delete(
                        uri,
                        "${CalendarContract.Calendars._ID} = ?",
                        arrayOf(calendarId.toString()),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.error("CalendarViewModel", "Error deleting calendar", expected)
                    withContext(Dispatchers.Main) {
                        AppMessages.show(app.getString(R.string.calendar_update_failed))
                    }
                }
                // Deleting the calendar cascades to its events in the provider, so the
                // cached event list and the reminder alarms must be rebuilt like every
                // other event mutation: without this, an alarm armed for an event of the
                // deleted calendar stays tracked (and mirrored for locked boot) and
                // ReminderReceiver posts it even though the event no longer exists.
                reloadEventsLocked(app)
                ReminderScheduler.reconcileAll(app, _events.value)
                refreshCalendarsAndWidgets()
            }
        }
    }

    // create a new local/offline calendar in the provider and refresh caches
    // onComplete callback receives the new calendar ID (or null on failure) on main thread
    fun createLocalCalendar(
        accountName: String,
        displayName: String,
        colorInt: Int,
        visible: Boolean,
        accessLevel: Int,
        onComplete: ((Long?) -> Unit)? = null,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val newId = providerMutex.withLock {
                val app = getApplication<Application>()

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

                var createdId: Long? = null
                try {
                    val resultUri = app.contentResolver.insert(uri, values)
                    createdId = resultUri?.lastPathSegment?.toLongOrNull()
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.error("CalendarViewModel", "Error creating local calendar", expected)
                    withContext(Dispatchers.Main) {
                        AppMessages.show(app.getString(R.string.calendar_create_failed))
                    }
                }
                refreshCalendarsAndWidgets()
                createdId
            }
            withContext(Dispatchers.Main) {
                onComplete?.invoke(newId)
            }
        }
    }

    private companion object {
        const val KEY_SELECTED_DATE = "selected_date_epoch_days"
    }
}
