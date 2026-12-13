package com.vayunmathur.clock.platform

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockPrefs
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.clock.intents.ClockIntentContract
import com.vayunmathur.clock.intents.ValidatedClockIntent
import com.vayunmathur.clock.ui.components.sendTimerNotification
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.datetime.LocalTime
import java.io.DataInputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * ViewModel for the Clock app.
 *
 * Owns:
 *  - city → timezone map (lazily loaded once from assets/cities.bin off the main thread)
 *  - a shared 100ms wall-clock tick (paused while no UI subscribes)
 *  - stopwatch run state, lap list, and derived counting time
 *  - inbound AlarmClock.ACTION_* intent dispatch (set alarm / set timer / show alarms)
 *  - alarm and timer DAOs for persistence
 */
class ClockViewModel internal constructor(
    application: Application,
    private val repository: ClockRepository,
    private val alarmsSource: () -> Flow<List<Alarm>>,
    private val timersSource: () -> Flow<List<Timer>>,
    private val worldClockCitiesSource: () -> Flow<List<String>>,
    private val citiesLoader: suspend () -> Map<String, String>,
) : AndroidViewModel(application),
    StopwatchActions {
    constructor(
        application: Application,
        repository: ClockRepository,
    ) : this(
        application = application,
        repository = repository,
        alarmsSource = { repository.alarms },
        timersSource = { repository.timers },
        worldClockCitiesSource = {
            val dataStore = ClockPrefs.get(application).dataStore
            flow {
                WorldClockCities.migrate(dataStore)
                emitAll(WorldClockCities.flow(dataStore))
            }
        },
        citiesLoader = { loadCitiesFromAssets(application) },
    )

    private val prefs = ClockPrefs.get(application)
    private val ds = prefs.dataStore
    private val ioScope = viewModelScope + Dispatchers.IO

    /**
     * Build a new [Alarm] pre-filled with the user's default ringtone, vibrate,
     * snooze and gradual-volume preferences (set on the alarm settings page).
     */
    fun buildDefaultAlarm(
        time: LocalTime,
        name: String,
        days: Int,
    ): Alarm =
        Alarm(
            time = time,
            name = name,
            enabled = true,
            days = days,
            ringtoneUri = prefs.defaultRingtone(),
            vibrate = prefs.defaultVibrate(),
            snoozeMinutes = prefs.defaultSnoozeMinutes(),
            gradualVolumeSeconds = prefs.defaultGradualVolumeSeconds(),
        )

    private suspend fun buildDefaultAlarmAwait(
        time: LocalTime,
        name: String,
        days: Int,
    ): Alarm =
        Alarm(
            time = time,
            name = name,
            enabled = true,
            days = days,
            ringtoneUri = prefs.defaultRingtoneAwait(),
            vibrate = prefs.defaultVibrateAwait(),
            snoozeMinutes = prefs.defaultSnoozeMinutesAwait(),
            gradualVolumeSeconds = prefs.defaultGradualVolumeSecondsAwait(),
        )

    // --- Database-backed lists -----------------------------------------------

    private val loadedLock = Any()
    private var loadedCities = false
    private var loadedWorldClockCities = false

    private val _hasLoadedAlarms = MutableStateFlow(false)

    /** Flips true once [alarms] has emitted its initial snapshot (even when empty). */
    val hasLoadedAlarms: StateFlow<Boolean> = _hasLoadedAlarms.asStateFlow()

    private val _hasLoadedTimers = MutableStateFlow(false)

    /** Flips true once [timers] has emitted its initial snapshot (even when empty). */
    val hasLoadedTimers: StateFlow<Boolean> = _hasLoadedTimers.asStateFlow()

    private val _hasLoadedWorldClock = MutableStateFlow(false)

    /**
     * Flips true once both [worldClockCities] and [cities] (`assets/cities.bin`) have emitted
     * their initial values, so the World Clock tab never flashes an empty state while timezone
     * resolution is still pending.
     */
    val hasLoadedWorldClock: StateFlow<Boolean> = _hasLoadedWorldClock.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * Flips true once initial alarms, timers, and world-clock city data have all
     * emitted at least once (even when empty). Kept for callers that wait on every
     * source; startup navigation gates per tab via [readinessForTab].
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    /**
     * Returns the readiness flow for [startTab]: [hasLoadedAlarms] for [Route.Alarm],
     * [hasLoadedTimers] for [Route.Timer], [hasLoadedWorldClock] for [Route.WorldClock],
     * and an immediately-true flow for tabs that need no initial load.
     */
    fun readinessForTab(startTab: Route): StateFlow<Boolean> =
        when (startTab) {
            Route.Alarm -> hasLoadedAlarms
            Route.Timer -> hasLoadedTimers
            Route.WorldClock -> hasLoadedWorldClock
            else -> ALWAYS_READY
        }

    /** Whether [startTab]'s initial data sources have emitted. */
    fun isReadyForTab(startTab: Route): Boolean = readinessForTab(startTab).value

    private fun updateHasLoadedLocked() {
        if (loadedCities && loadedWorldClockCities) {
            _hasLoadedWorldClock.value = true
        }
        if (_hasLoadedAlarms.value && _hasLoadedTimers.value && _hasLoadedWorldClock.value) {
            _hasLoaded.value = true
        }
    }

    val timers: StateFlow<List<Timer>> =
        flow {
            timersSource().collect { list ->
                emit(list)
                synchronized(loadedLock) {
                    if (!_hasLoadedTimers.value) {
                        _hasLoadedTimers.value = true
                        updateHasLoadedLocked()
                    }
                }
            }
        }.stateIn(
            ioScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            emptyList(),
        )

    val alarms: StateFlow<List<Alarm>> =
        flow {
            alarmsSource().collect { list ->
                emit(list)
                synchronized(loadedLock) {
                    if (!_hasLoadedAlarms.value) {
                        _hasLoadedAlarms.value = true
                        updateHasLoadedLocked()
                    }
                }
            }
        }.stateIn(
            ioScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            emptyList(),
        )

    val worldClockCities: StateFlow<List<String>> =
        flow {
            worldClockCitiesSource().collect { list ->
                emit(list)
                synchronized(loadedLock) {
                    if (!loadedWorldClockCities) {
                        loadedWorldClockCities = true
                        updateHasLoadedLocked()
                    }
                }
            }
        }.stateIn(
            ioScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            emptyList(),
        )

    // Room throws undocumented RuntimeExceptions on IO/SQLite failures.
    @Suppress("TooGenericExceptionCaught")
    private fun launchDbWrite(
        actionName: String,
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Clock DB $actionName failed", e)
                AppMessages.show(getApplication<Application>().getString(R.string.error_save_failed))
            }
        }
    }

    fun upsert(
        timer: Timer,
        andThen: (Long) -> Unit = {},
    ) {
        launchDbWrite("upsert timer") {
            val id = repository.upsertTimer(timer)
            andThen(id)
        }
    }

    fun upsert(
        alarm: Alarm,
        andThen: (Long) -> Unit = {},
    ) {
        launchDbWrite("upsert alarm") {
            val id = repository.upsertAlarm(alarm)
            andThen(id)
        }
    }

    fun delete(timer: Timer) {
        launchDbWrite("delete timer") {
            repository.deleteTimer(timer)
        }
    }

    fun delete(alarm: Alarm) {
        launchDbWrite("delete alarm") {
            repository.deleteAlarm(alarm)
        }
    }

    // --- City → timezone map ---------------------------------------------------

    private val citiesLoadStarted = AtomicBoolean(false)

    /** Lazily-loaded mapping of city name → IANA timezone ID. Null until loaded. */
    val cities: StateFlow<Map<String, String>?> =
        flow {
            emit(citiesLoader())
            synchronized(loadedLock) {
                loadedCities = true
                updateHasLoadedLocked()
            }
        }.stateIn(
            ioScope,
            SharingStarted.Lazily,
            null,
        )

    /**
     * Triggers asynchronous loading of `assets/cities.bin` on [Dispatchers.IO] if it
     * has not already started. Safe to call repeatedly from any thread.
     */
    fun ensureCitiesLoaded() {
        if (!citiesLoadStarted.compareAndSet(false, true)) return
        ioScope.launch {
            cities.first { it != null }
        }
    }

    // --- Shared wall-clock tick -----------------------------------------------

    private val tick =
        flow {
            while (true) {
                emit(Clock.System.now())
                delay(TICK_MS)
            }
        }

    /**
     * Wall-clock time at [TICK_MS], for the stopwatch only. Pauses when nothing collects.
     *
     * Private on purpose. This is 100ms because the stopwatch renders centiseconds, and it used to
     * be shared with the clock and timer tabs - which show seconds and minutes, and so recomposed
     * ten times a second to redraw a label that changes once a second, or once a minute. Screens
     * that need a displayable clock should use `rememberClock` from `:library:ui`, which lets them
     * pick their own period and hands back a getter so the tick reaches only the labels that show
     * it.
     */
    private val now: StateFlow<Instant> =
        tick.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            Clock.System.now(),
        )

    // --- Stopwatch state ------------------------------------------------------

    private val _stopwatchRunning = MutableStateFlow(false)
    val stopwatchRunning: StateFlow<Boolean> = _stopwatchRunning.asStateFlow()

    private val stopwatchTotal = MutableStateFlow(Duration.ZERO)
    private val stopwatchStart = MutableStateFlow(Clock.System.now())

    /** Monotonic anchor paired with [stopwatchStart]; null = none stored / unusable. */
    private val stopwatchStartMono = MutableStateFlow<Long?>(null)

    private val _lapTimes = MutableStateFlow<List<Duration>>(emptyList())
    val lapTimes: StateFlow<List<Duration>> = _lapTimes.asStateFlow()

    private fun loadStopwatchState() {
        // Observe, don't just read once: the notification actions are the
        // stopwatch's control plane (see clock/AGENTS.md) and write these
        // same keys. A one-shot load left a living ViewModel showing — and
        // then persisting over — stale totals after a notification pause,
        // lap or stop. Our own persistStopwatchState writes flow back as
        // the identical values, so this converges instead of fighting.
        viewModelScope.launch {
            combine(
                ds.booleanFlow(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, false),
                ds.longFlow(StopwatchActionReceiver.KEY_STOPWATCH_TOTAL, 0L),
                ds.longFlow(StopwatchActionReceiver.KEY_STOPWATCH_START, 0L),
                ds.longFlow(StopwatchActionReceiver.KEY_STOPWATCH_START_MONO, 0L),
                // stringFlow uses mapNotNull and never emits when unset; seed with
                // the current value (or "") so combine never stalls on a fresh install.
                ds.stringFlow(StopwatchActionReceiver.KEY_STOPWATCH_LAPS).onStart {
                    emit(ds.getStringAwait(StopwatchActionReceiver.KEY_STOPWATCH_LAPS).orEmpty())
                },
            ) { isRunning, rawTotalMs, startMs, startMonoMs, lapsStr ->
                val totalMs = ClockPrefs.sanitizeNonNegativeMillis(rawTotalMs)
                val storedMono = startMonoMs.takeIf { it > 0L }
                val wallNowMs = Clock.System.now().toEpochMilliseconds()
                val monoNowMs = DualTimeBase.elapsedRealtimeMs()
                // Reboot detection: the stored monotonic anchor is ahead of
                // the (reset) monotonic clock, so it can never measure this
                // run again. Bank the wall-base elapsed into the total and
                // re-anchor both bases at now; counting then stays monotonic
                // instead of falling back to the jumpable wall clock until
                // uptime happens to pass the pre-reboot anchor.
                val rebased =
                    isRunning &&
                        startMs > 0L &&
                        storedMono != null &&
                        !DualTimeBase.isMonotonicUsable(storedMono, monoNowMs)
                if (rebased) {
                    stopwatchTotal.value =
                        DualTimeBase
                            .stopwatchElapsedMs(
                                totalMs,
                                startMs,
                                storedMono,
                                wallNowMs,
                                monoNowMs,
                            ).milliseconds
                    stopwatchStart.value = Instant.fromEpochMilliseconds(wallNowMs)
                    stopwatchStartMono.value = monoNowMs
                } else {
                    stopwatchTotal.value = totalMs.milliseconds
                    stopwatchStart.value =
                        if (startMs > 0) Instant.fromEpochMilliseconds(startMs) else Clock.System.now()
                    stopwatchStartMono.value = storedMono
                }
                _stopwatchRunning.value = isRunning
                _lapTimes.value = ClockPrefs.parseStopwatchLapsMs(lapsStr).map { it.milliseconds }
                if (rebased) persistStopwatchState()
            }.collect {}
        }
    }

    /**
     * Writes stopwatch state on a single-threaded dispatcher, in call
     * order, from a snapshot taken at call time. Persisting straight on
     * Dispatchers.IO read the flows inside the coroutine, so a persist
     * launched by an earlier toggle could execute after a later one and
     * write its (by then stale) snapshot over the newer state — the
     * race the stopwatch test's sleeps used to mask.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val persistDispatcher = Dispatchers.IO.limitedParallelism(1)

    private fun persistStopwatchState(updateNotification: Boolean = true) {
        val ctx = getApplication<Application>()
        val running = _stopwatchRunning.value
        val totalMs = stopwatchTotal.value.inWholeMilliseconds
        val startMs = stopwatchStart.value.toEpochMilliseconds()
        val startMonoMs = stopwatchStartMono.value ?: 0L
        val lapsStr = _lapTimes.value.joinToString(",") { it.inWholeMilliseconds.toString() }
        viewModelScope.launch(persistDispatcher) {
            if (!running && totalMs == 0L) {
                // Reset: stop first so the collector never observes running=true with zeroed anchors.
                ds.setBoolean(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, false)
                ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_TOTAL, 0L)
                ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_START, startMs)
                ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_START_MONO, startMonoMs)
                ds.setString(StopwatchActionReceiver.KEY_STOPWATCH_LAPS, lapsStr)
            } else {
                // Write anchors, total and laps before flipping running so intermediate
                // combine emissions never flash 00:00 or jump with a stale start anchor.
                ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_START, startMs)
                ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_START_MONO, startMonoMs)
                ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_TOTAL, totalMs)
                ds.setString(StopwatchActionReceiver.KEY_STOPWATCH_LAPS, lapsStr)
                ds.setBoolean(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, running)
            }
            if (updateNotification) {
                StopwatchNotificationHelper.updateNotificationAwait(ctx)
            }
        }
    }

    /**
     * Elapsed time the stopwatch should display. When running this includes the
     * live delta since the last start. Re-emits on every tick while a screen is
     * subscribed and pauses otherwise.
     */
    val stopwatchCountingTime: StateFlow<Duration> =
        combine(
            _stopwatchRunning,
            stopwatchTotal,
            stopwatchStart,
            stopwatchStartMono,
            now,
        ) { running, total, start, startMono, instant ->
            if (running) {
                DualTimeBase
                    .stopwatchElapsedMs(
                        total.inWholeMilliseconds,
                        start.toEpochMilliseconds(),
                        startMono,
                        instant.toEpochMilliseconds(),
                        DualTimeBase.elapsedRealtimeMs(),
                    ).milliseconds
            } else {
                total
            }
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            Duration.ZERO,
        )

    override fun toggleStopwatch() {
        val wallNow = Clock.System.now()
        val monoNow = DualTimeBase.elapsedRealtimeMs()
        if (_stopwatchRunning.value) {
            stopwatchTotal.value =
                DualTimeBase
                    .stopwatchElapsedMs(
                        stopwatchTotal.value.inWholeMilliseconds,
                        stopwatchStart.value.toEpochMilliseconds(),
                        stopwatchStartMono.value,
                        wallNow.toEpochMilliseconds(),
                        monoNow,
                    ).milliseconds
            // Re-anchor start to now alongside banking total so intermediate combine
            // emits before running=false lands add 0 instead of double-counting.
            stopwatchStart.value = wallNow
            stopwatchStartMono.value = monoNow
            _stopwatchRunning.value = false
        } else {
            stopwatchStart.value = wallNow
            stopwatchStartMono.value = monoNow
            _stopwatchRunning.value = true
        }
        persistStopwatchState()
    }

    override fun resetStopwatch() {
        _stopwatchRunning.value = false
        stopwatchTotal.value = Duration.ZERO
        stopwatchStartMono.value = null
        _lapTimes.value = emptyList()
        persistStopwatchState()
    }

    override fun addLap() {
        val currentElapsed =
            if (_stopwatchRunning.value) {
                DualTimeBase
                    .stopwatchElapsedMs(
                        stopwatchTotal.value.inWholeMilliseconds,
                        stopwatchStart.value.toEpochMilliseconds(),
                        stopwatchStartMono.value,
                        Clock.System.now().toEpochMilliseconds(),
                        DualTimeBase.elapsedRealtimeMs(),
                    ).milliseconds
            } else {
                stopwatchTotal.value
            }
        _lapTimes.update { it + currentElapsed }
        persistStopwatchState()
    }

    // --- Inbound AlarmClock intent dispatch ----------------------------------

    /**
     * Handle an inbound [android.provider.AlarmClock] action intent. Returns the initial
     * Route the UI should navigate to, or null if the intent was either unrelated or
     * fully handled in the background (skipUi).
     */
    fun handleIncomingIntent(intent: Intent?): Route? =
        when (val validated = ClockIntentContract.parseMainIntent(intent)) {
            is ValidatedClockIntent.SetAlarm -> handleSetAlarmIntent(validated)
            is ValidatedClockIntent.SetTimer -> handleSetTimerIntent(validated)
            ValidatedClockIntent.ShowAlarms -> Route.Alarm
            null -> null
        }

    private fun handleSetAlarmIntent(request: ValidatedClockIntent.SetAlarm): Route? {
        if (request.skipUi && request.hour != null && request.minutes != null) {
            val time = LocalTime(request.hour, request.minutes)
            val daysMask = ClockIntentContract.daysToBitmask(request.days)
            val ctx = getApplication<Application>()
            launchDbWrite("schedule intent alarm") {
                val alarm = buildDefaultAlarmAwait(time, request.message.orEmpty(), daysMask)
                val id = repository.upsertAlarm(alarm)
                AlarmScheduler.schedule(ctx, alarm.copy(id = id))
            }
            return null
        }
        return Route.NewAlarmDialog(
            hour = request.hour,
            minutes = request.minutes,
            message = request.message,
            days = request.days,
            skipUi = request.skipUi,
        )
    }

    private fun handleSetTimerIntent(request: ValidatedClockIntent.SetTimer): Route? {
        if (request.skipUi && request.lengthSeconds != null) {
            val duration = request.lengthSeconds.seconds
            val timer =
                Timer(
                    isRunning = true,
                    name = request.message.orEmpty(),
                    remainingStartTime = Clock.System.now(),
                    remainingLength = duration,
                    totalLength = duration,
                    remainingStartElapsedRealtime = DualTimeBase.elapsedRealtimeMs(),
                )
            val ctx = getApplication<Application>()
            launchDbWrite("schedule intent timer") {
                val id = repository.upsertTimer(timer)
                sendTimerNotification(ctx, timer.copy(id = id), true)
            }
            return null
        }
        return Route.NewTimerDialog(request.lengthSeconds, request.message)
    }

    // --- Init -----------------------------------------------------------------

    init {
        loadStopwatchState()
    }

    /** Tick timings and DataStore keys for alarm defaults. */
    companion object {
        private const val TAG = "ClockViewModel"
        private const val TICK_MS = 100L
        private const val STOP_TIMEOUT_MS = 5_000L
        private val ALWAYS_READY: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()

        const val KEY_DEFAULT_RINGTONE = ClockPrefs.KEY_DEFAULT_RINGTONE
        const val KEY_DEFAULT_VIBRATE = ClockPrefs.KEY_DEFAULT_VIBRATE
        const val KEY_DEFAULT_SNOOZE = ClockPrefs.KEY_DEFAULT_SNOOZE
        const val KEY_DEFAULT_GRADUAL = ClockPrefs.KEY_DEFAULT_GRADUAL

        private fun loadCitiesFromAssets(application: Application): Map<String, String> {
            // Broad catch is deliberate: a corrupt asset throws undocumented
            // RuntimeExceptions from the parser, not just IOException.
            @Suppress("TooGenericExceptionCaught")
            return try {
                application.assets.open("cities.bin").use { parseCitiesBin(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Failed to load cities.bin", e)
                emptyMap()
            }
        }

        /**
         * Parse the packed cities.bin asset into a name → timezone map.
         *
         * Format (all integers big-endian, see scripts/generate_cities_bin.py):
         *   magic "CTB1" | tzCount:i32 | tz[]{ len:u8, utf8 } |
         *   cityCount:i32 | city[]{ nameLen:u16, utf8, tzIndex:u16 }
         *
         * City records are stored in source order, so duplicate names resolve to
         * the last occurrence — identical to the previous CSV `associate` logic.
         */
        private fun parseCitiesBin(input: java.io.InputStream): Map<String, String> {
            val data = DataInputStream(input.buffered())
            val magic = ByteArray(4).also { data.readFully(it) }
            require(String(magic, Charsets.US_ASCII) == "CTB1") { "bad cities.bin magic" }

            val tzCount = data.readInt()
            val timezones =
                Array(tzCount) {
                    val bytes = ByteArray(data.readUnsignedByte())
                    data.readFully(bytes)
                    String(bytes, Charsets.UTF_8)
                }

            val cityCount = data.readInt()
            val map = LinkedHashMap<String, String>(cityCount)
            repeat(cityCount) {
                val name = ByteArray(data.readUnsignedShort())
                data.readFully(name)
                val tzIndex = data.readUnsignedShort()
                map[String(name, Charsets.UTF_8)] = timezones[tzIndex]
            }
            return map
        }
    }
}

/** Factory for [ClockViewModel] that injects the repository. */
class ClockViewModelFactory(
    private val application: Application,
    private val repository: ClockRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(ClockViewModel::class.java)) {
            "Unexpected ViewModel class: $modelClass"
        }
        return ClockViewModel(application, repository) as T
    }
}
