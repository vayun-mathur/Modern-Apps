package com.vayunmathur.games.kart.platform

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.e2ee.PqcIdentity
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.KartDataStore
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.domain.GameInputLoop
import com.vayunmathur.games.kart.domain.KartRules
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.games.kart.domain.LapTracker
import com.vayunmathur.games.kart.domain.PlaceholderRace
import com.vayunmathur.games.kart.domain.RumbleDecider
import com.vayunmathur.games.kart.domain.TouchDriveState
import com.vayunmathur.games.kart.util.KartNative
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AchievementsManager
import com.vayunmathur.sdk.controller.ControllerContract
import com.vayunmathur.sdk.controller.ControllerInput
import com.vayunmathur.sdk.controller.ControllerKeys
import com.vayunmathur.sdk.controller.RumbleFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.security.GeneralSecurityException

private const val TAG = "KartViewModel"

/**
 * Owns the garage screen and the progress behind it.
 *
 * A single cup pointer: advancing writes `cup + 1` and leaves the lifetime
 * counters alone, so there is no cup list and no way back.
 */
class KartViewModel
    @JvmOverloads
    constructor(
        application: Application,
        private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ) : AndroidViewModel(application),
        KartGameActions {
        val dataStore = KartDataStore(application)

        private val kartAchievementsManager =
            KartAchievementsManager(
                context = application,
                json = loadAchievementsJson(application),
                dataStore = dataStore,
                ioScope = viewModelScope,
            )

        val achievementsManager: AchievementsManager = kartAchievementsManager

        private val _uiState = MutableStateFlow(KartUiState())
        val uiState: StateFlow<KartUiState> = _uiState.asStateFlow()

        private val exceptionHandler =
            CoroutineExceptionHandler { _, throwable ->
                Log.error(TAG, "Unhandled error in KartViewModel coroutine", throwable)
            }

        /**
         * The LAN lobby, backed by a real post-quantum identity.
         *
         * The identity loads off the main thread (keygen on first run touches the
         * native PQC library): until it lands, [KartHost] refuses handshakes
         * cleanly — the same posture the `{ null }` scaffold had, but only for
         * the cold-start window rather than forever. The identity lives in
         * [KartPairingStore] outside the backup set. LAN joins are open — no
         * pairing code is ever shown — but each session's channel is still
         * sealed to this identity, so the broadcast stays the only public part.
         */
        private val pairingStore = KartPairingStore(application)

        @Volatile
        private var pqcIdentity: PqcIdentity? = null

        private val kartHost =
            KartHost(
                context = application,
                publicBundle = { pqcIdentity?.publicBundle },
                unsealSecret = ::unsealSessionSecret,
                pairingStore = pairingStore,
                // The beacon names the cup on offer once it has loaded.
                trackName = { _uiState.value.cup?.name ?: "Sunset Oval" },
            )

        private val _racePhase =
            MutableStateFlow<RacePhase>(
                restoreSavedResults() ?: RacePhase.Lobby(kartHost.lobby.value),
            )

        /** Lobby → countdown → race → results. The garage reads this alongside [uiState]. */
        val racePhase: StateFlow<RacePhase> = _racePhase.asStateFlow()

        private var seatJob: Job? = null
        private var countdownJob: Job? = null
        private var tickJob: Job? = null
        private var race: PlaceholderRace? = null

        /**
         * Latest input sample per seat driven from this device (touch, gamepad).
         *
         * Local input must not depend on the LAN host: a solo race against the
         * bots has to drive even when the host is still starting or could not
         * bind at all. The tick loops merge this over the host's fan-in; both
         * carry the same [ControllerInput] shape.
         */
        private val localInputs = MutableStateFlow<Map<String, ControllerInput>>(emptyMap())

        /** This device's seat, so the HUD knows which kart is ours. Null until the race starts. */
        var localPlayerId: String? = savedStateHandle[KEY_LOCAL_PLAYER_ID]
            private set

        init {
            kartAchievementsManager.checkExistingAchievements()

            // Load (or mint) the PQC identity off the main thread. First run pays
            // keygen; every later start reads persisted keys. The lobby opens in
            // parallel: the host only reads the identity when a phone handshakes,
            // and until it lands handshakes are refused cleanly.
            viewModelScope.launch(Dispatchers.IO + exceptionHandler) {
                pqcIdentity = loadPqcIdentity()
            }
            viewModelScope.launch(Dispatchers.IO + exceptionHandler) {
                kartHost.start()
            }

            viewModelScope.launch(exceptionHandler) {
                kartHost.lobby.collectLatest { lobby ->
                    if (_racePhase.value is RacePhase.Lobby) {
                        _racePhase.value = RacePhase.Lobby(lobby)
                    }
                }
            }

            viewModelScope.launch(exceptionHandler) {
                combine(
                    dataStore.currentCup,
                    dataStore.racesWon,
                    dataStore.bestLapMs,
                ) { cup, won, bestLap ->
                    Session(cup, won, bestLap)
                }.collectLatest { session -> load(session) }
            }
        }

        private suspend fun loadPqcIdentity(): PqcIdentity? =
            try {
                // The prefix is a persisted key name, not a surface label: changing
                // it would mint a fresh identity and orphan every paired phone.
                PqcIdentity.loadOrCreate(pairingStore, prefix = "kartTv")
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.error(TAG, "Could not load PQC identity", e)
                null
            } catch (e: GeneralSecurityException) {
                Log.error(TAG, "PQC identity security failure", e)
                null
            } catch (e: IllegalStateException) {
                Log.error(TAG, "PQC identity initialization failed", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.error(TAG, "Invalid persisted PQC identity", e)
                null
            } catch (e: LinkageError) {
                Log.error(TAG, "Native PQC library unavailable", e)
                null
            }

        private fun unsealSessionSecret(sealed: ByteArray): ByteArray? {
            if (sealed.isEmpty() || sealed.size > LanSanitizer.MAX_SEALED_SECRET_BYTES) {
                Log.status(TAG, "rejecting out-of-bounds sealed secret (${sealed.size} bytes)")
                return null
            }
            val identity = pqcIdentity ?: return null
            return try {
                identity
                    .decrypt(sealed)
                    .takeIf { it.size == ControllerKeys.SECRET_BYTES }
            } catch (e: GeneralSecurityException) {
                Log.error(TAG, "Failed unsealing session secret", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.error(TAG, "Malformed sealed session secret", e)
                null
            } catch (e: IllegalStateException) {
                Log.error(TAG, "Session secret unsealing unavailable", e)
                null
            }
        }

        /** The stored inputs that decide which cup is on screen. */
        private data class Session(
            val cup: Int,
            val won: Int,
            val bestLap: Long,
        )

        private fun load(session: Session) {
            _uiState.value =
                KartUiState(
                    cup = KartRules.cupAt(session.cup),
                    progress =
                        KartProgress(
                            currentCup = session.cup,
                            racesWon = session.won,
                            bestLapMs = session.bestLap,
                        ),
                )
            // The cup name is the beacon's track label; refresh it now it exists.
            kartHost.refreshBeacon()
        }

        override fun startRace() {
            // The garage button starts the lobby countdown; the tick loop banks the cup clear when
            // the race finishes.
            if (_racePhase.value !is RacePhase.Lobby) return
            clearSavedResults()
            // Flip synchronously so a fast double-tap cannot launch a second countdown.
            _racePhase.value = RacePhase.Countdown(COUNTDOWN_SECONDS)
            // This device drives kart one; phones that joined the lobby take the rest.
            val seat = localPlayerId ?: "local-${System.currentTimeMillis()}"
            localPlayerId = seat
            savedStateHandle[KEY_LOCAL_PLAYER_ID] = seat
            ensureLocalSeat(seat)
            countdownJob?.cancel()
            countdownJob =
                viewModelScope.launch(exceptionHandler) {
                    for (count in COUNTDOWN_SECONDS downTo 1) {
                        _racePhase.value = RacePhase.Countdown(count)
                        delay(COUNTDOWN_STEP_MS)
                    }
                    beginRace(seat)
                }
        }

        /**
         * Seat this device with the host, waiting out host startup if a fast
         * Start tap beat it. The seat is what the lobby shows and what
         * [beginRace] snapshots; local inputs are recorded either way (see
         * [feedLocalInput]), so registering late beats never.
         */
        private fun ensureLocalSeat(seat: String) {
            val localName = getApplication<Application>().getString(R.string.driver_you)
            if (kartHost.host != null) {
                kartHost.host?.addLocalPlayer(seat, localName)
                return
            }
            seatJob?.cancel()
            seatJob =
                viewModelScope.launch(exceptionHandler) {
                    var waitedMs = 0L
                    while (kartHost.host == null && waitedMs < HOST_WAIT_TIMEOUT_MS) {
                        val phase = _racePhase.value
                        if (phase is RacePhase.Results || phase is RacePhase.Lobby) break
                        delay(HOST_WAIT_MS)
                        waitedMs += HOST_WAIT_MS
                    }
                    kartHost.host?.addLocalPlayer(seat, localName)
                }
        }

        /**
         * The held on-screen touch controls changed, for the local seat. This is
         * the phone's primary input; gamepads and network phones arrive through
         * the host instead.
         *
         * Encodes to the same [ControllerInput] shape every other source builds
         * and routes it through the same session, so the tick loop has exactly
         * one input path per seat to read.
         */
        override fun onTouchDrive(state: TouchDriveState) {
            if (_racePhase.value !is RacePhase.Racing) return
            val seat = localPlayerId ?: return
            feedLocalInput(state.toControllerInput(seat))
        }

        /**
         * Record one input sample from this device and mirror it into the host
         * fan-in when the host is up, so lobby seats and rumble keep working.
         * The race loop reads the merge, so a missing host never starves a
         * local seat.
         */
        private fun feedLocalInput(input: ControllerInput) {
            localInputs.value = localInputs.value + (input.playerId to input)
            kartHost.host?.onLocalInput(input)
        }

        /**
         * Feed one raw stick sample for the local seat.
         *
         * Builds the same [ControllerInput] shape every other source builds and routes it through the
         * same session, so the tick loop has exactly one input path per seat to read.
         */
        fun onLocalStick(
            playerId: String,
            x: Float,
            y: Float,
        ) {
            if (_racePhase.value !is RacePhase.Racing) return
            feedLocalInput(
                ControllerInput(
                    playerId = playerId,
                    seq = 0L,
                    axes = listOf(x, y, 0f, 0f, 0f, 0f),
                ),
            )
        }

        /** A gamepad took or freed a seat. Hot-plug mid-race changes the next race, never this one. */
        fun onGamepadSeat(
            playerId: String,
            name: String,
            present: Boolean,
        ) {
            val fallback = getApplication<Application>().getString(R.string.driver_gamepad)
            if (present) {
                val safeName = LanSanitizer.sanitizeDisplayName(name, fallback = fallback)
                kartHost.host?.addLocalPlayer(playerId, safeName)
            } else {
                kartHost.host?.removeLocalPlayer(playerId)
            }
        }

        /** One gamepad sample, already shaped as a [ControllerInput] by [GamepadDirect]. */
        fun onGamepadInput(input: ControllerInput) {
            if (_racePhase.value !is RacePhase.Racing) return
            feedLocalInput(input)
        }

        private fun beginRace(seat: String) {
            localInputs.value = emptyMap()
            val fallbackDriver = getApplication<Application>().getString(R.string.driver_you)
            val validSlots =
                kartHost
                    .latestLobby()
                    .slots
                    .filter { slot -> !slot.remote || LanSanitizer.isValidRemoteSeatId(slot.playerId) }
                    .distinctBy { it.playerId }
            val playerIds = validSlots.map { it.playerId }
            val seats =
                (if (seat in playerIds) playerIds else listOf(seat) + playerIds)
                    .take(ControllerContract.MAX_PLAYERS)
            val names =
                validSlots
                    .filter { it.playerId in seats }
                    .associate { slot ->
                        slot.playerId to LanSanitizer.sanitizeDisplayName(slot.displayName, fallback = fallbackDriver)
                    }
            if (KartNative.isAvailable) {
                beginNativeRace(seat, seats, names)
            } else {
                beginPlaceholderRace(seat, seats, names)
            }
        }

        /**
         * The native race: the Rust engine owns the sim (seats, AI, items, laps) and ticks itself on
         * its own render thread; this loop only feeds inputs and polls standings for the HUD.
         */
        private fun beginNativeRace(
            seat: String,
            seats: List<String>,
            names: Map<String, String>,
        ) {
            KartNative.startRace(seats)
            kartHost.host?.startRace()
            val itemLatch = mutableMapOf<String, Boolean>()
            val localSeats = localPlayerIds()
            var prevOrder: List<String> = emptyList()
            val lastBuzzMs = mutableMapOf<String, Long>()
            var prevLap = 0
            var lapState = LapTracker.State(lastIncrementMs = SystemClock.uptimeMillis())
            tickJob?.cancel()
            tickJob =
                viewModelScope.launch(exceptionHandler) {
                    while (isActive) {
                        delay(TICK_MS)
                        applyNativeInputs(seats, itemLatch)
                        val standings = parseNativeStandings(KartNative.getStandingsJson())
                        if (standings.isEmpty()) continue
                        val ordered = standings.sortedBy { it.place }
                        val order = ordered.map { it.player }
                        val nowMs = SystemClock.uptimeMillis()
                        val lap = ordered.firstOrNull { it.player == seat }?.lap ?: 0
                        lapState = LapTracker.onLapTick(prevLap, lap, nowMs, lapState)
                        prevLap = lap
                        if (standings.any { it.lap >= RACE_LAPS }) {
                            val winner = ordered.firstOrNull()?.player ?: seat
                            finishRace(
                                winner = winner,
                                order = order,
                                bestLapMs = lapState.times.bestLapMs,
                                names = names,
                            )
                            return@launch
                        }
                        buzzPlaceLosers(prevOrder, order, localSeats, lastBuzzMs)
                        prevOrder = order
                        _racePhase.value =
                            RacePhase.Racing(
                                order = order,
                                lapProgress = ordered.associate { it.player to it.progress },
                                playerLap = lap,
                                totalLaps = RACE_LAPS,
                                lastLapMs = lapState.times.lastLapMs,
                                bestLapMs = lapState.times.bestLapMs,
                                names = names,
                            )
                    }
                }
        }

        private fun applyNativeInputs(
            seats: List<String>,
            itemLatch: MutableMap<String, Boolean>,
        ) {
            val latest = kartHost.latestInputs() + localInputs.value
            seats.forEachIndexed { index, id ->
                val sample = latest[id] ?: return@forEachIndexed
                val control = GameInputLoop.normalize(sample)
                KartNative.onDriveInput(index, control.throttle, control.steering, control.brake)
                KartNative.setDrift(index, control.drift)
                // Rising edge per seat: holding item fires once (the engine
                // consumes the edge on its next step).
                val fire = control.itemUse && itemLatch[id] != true
                itemLatch[id] = control.itemUse
                if (fire) KartNative.useItem(index)
            }
        }

        private fun beginPlaceholderRace(
            seat: String,
            seats: List<String>,
            names: Map<String, String>,
        ) {
            val newRace = PlaceholderRace(playerIds = seats)
            race = newRace
            kartHost.host?.startRace()
            val localSeats = localPlayerIds()
            var prevOrder: List<String> = emptyList()
            val lastBuzzMs = mutableMapOf<String, Long>()
            var prevLap = 0
            var lapState = LapTracker.State(lastIncrementMs = SystemClock.uptimeMillis())
            tickJob?.cancel()
            tickJob =
                viewModelScope.launch(exceptionHandler) {
                    var lastMs = SystemClock.uptimeMillis()
                    while (isActive) {
                        delay(TICK_MS)
                        val nowMs = SystemClock.uptimeMillis()
                        val dt = ((nowMs - lastMs).coerceAtMost(MAX_TICK_DT_MS)) / 1_000f
                        lastMs = nowMs
                        applyPlaceholderInputs(newRace, seats)
                        newRace.tick(dt)
                        val lap = newRace.lapOf(seat)
                        lapState = LapTracker.onLapTick(prevLap, lap, nowMs, lapState)
                        prevLap = lap
                        val order = newRace.leaderboard()
                        if (newRace.finished) {
                            finishRace(
                                winner = newRace.winner() ?: order.firstOrNull() ?: seat,
                                order = order,
                                bestLapMs = lapState.times.bestLapMs,
                                names = names,
                            )
                            return@launch
                        }
                        buzzPlaceLosers(prevOrder, order, localSeats, lastBuzzMs)
                        prevOrder = order
                        _racePhase.value =
                            RacePhase.Racing(
                                order = order,
                                lapProgress = order.associateWith { newRace.lapProgress(it) },
                                playerLap = lap,
                                totalLaps = RACE_LAPS,
                                lastLapMs = lapState.times.lastLapMs,
                                bestLapMs = lapState.times.bestLapMs,
                                names = names,
                            )
                    }
                }
        }

        private fun applyPlaceholderInputs(
            targetRace: PlaceholderRace,
            seats: List<String>,
        ) {
            val latest = kartHost.latestInputs() + localInputs.value
            seats.forEachIndexed { index, id ->
                val sample = latest[id] ?: return@forEachIndexed
                val control = GameInputLoop.normalize(sample)
                targetRace.setControl(id, control)
                KartNative.onDriveInput(index, control.throttle, control.steering, control.brake)
                KartNative.setDrift(index, control.drift)
                if (control.itemUse) {
                    targetRace.useItem(id)
                    KartNative.useItem(index)
                }
            }
        }

        private fun finishRace(
            winner: String,
            order: List<String>,
            bestLapMs: Long?,
            names: Map<String, String> = emptyMap(),
        ) {
            tickJob?.cancel()
            tickJob = null
            localInputs.value = emptyMap()
            // Celebration buzz for every remote phone still on the grid.
            celebrate(order)
            kartHost.host?.endRace()
            achievementsManager.onAchievementUnlocked("first_race")
            if (winner == localPlayerId) achievementsManager.onAchievementUnlocked("first_win")
            // Finishing banks the next cup below, so a finish is a cup completion.
            achievementsManager.onAchievementUnlocked("cup_complete")
            val results = RacePhase.Results(winner = winner, order = order, names = names)
            saveResults(results)
            _racePhase.value = results
            val state = _uiState.value
            viewModelScope.launch(Dispatchers.IO + exceptionHandler) {
                KartRules.nextCup(state.progress.currentCup)?.let { dataStore.saveCup(it) }
                bankRaceStats(winner, localPlayerId, bestLapMs)
            }
            race = null
        }

        /**
         * Bank the lifetime counters for one finished race.
         *
         * [KartNative.isAvailable] is the gate: without the native engine the finish came from
         * the placeholder model, whose laps are model ticks rather than real lap times, so a
         * placeholder race writes nothing (no win, no best lap). A win is 1st place for the
         * local seat (see [KartRules.isPlayerWin]); [bestLapMs] is the local player's best lap
         * this race from `LapTracker`, already folded to include the final lap.
         */
        internal suspend fun bankRaceStats(
            winner: String,
            localPlayerId: String?,
            bestLapMs: Long?,
        ) {
            if (!KartNative.isAvailable) return
            dataStore.recordRaceResult(
                won = KartRules.isPlayerWin(winner, localPlayerId),
                bestLapMs = bestLapMs,
            )
        }

        /**
         * Buzz the remote phones whose place worsened since the last tick. Local seats (this device
         * plus gamepads) and AI karts are skipped before the host — its send no-ops for non-remote
         * slots anyway, but there is no reason to ask. Callers thread [prevOrder] through ticks and
         * let this update [lastBuzzMs] with who buzzed when.
         */
        private fun buzzPlaceLosers(
            prevOrder: List<String>,
            order: List<String>,
            localSeats: Set<String>,
            lastBuzzMs: MutableMap<String, Long>,
        ) {
            val nowMs = SystemClock.uptimeMillis()
            val buzz =
                RumbleDecider.decide(
                    prevOrder = prevOrder,
                    newOrder = order,
                    localPlayerIds = localSeats,
                    lastBuzzMs = lastBuzzMs,
                    nowMs = nowMs,
                )
            for (id in buzz) {
                kartHost.host?.rumble(id, RumbleFeedback(durationMs = RUMBLE_HIT_MS, highFreq = 1f))
                lastBuzzMs[id] = nowMs
            }
        }

        /** One short buzz to every remote phone on the grid, so the finish lands on all of them. */
        private fun celebrate(order: List<String>) {
            val locals = localPlayerIds()
            for (id in order) {
                if (id in locals || id.startsWith("ai-")) continue
                kartHost.host?.rumble(id, RumbleFeedback(durationMs = RUMBLE_FINISH_MS, highFreq = 1f))
            }
        }

        /** Every seat driven from this device: the touch seat plus any plugged-in gamepads. */
        private fun localPlayerIds(): Set<String> =
            kartHost
                .latestLobby()
                .slots
                .filter { !it.remote }
                .map { it.playerId }
                .toSet()

        private fun saveResults(results: RacePhase.Results) {
            savedStateHandle[KEY_RESULTS_WINNER] = results.winner
            savedStateHandle[KEY_RESULTS_ORDER] = ArrayList(results.order)
            savedStateHandle[KEY_RESULTS_NAME_KEYS] = ArrayList(results.names.keys)
            savedStateHandle[KEY_RESULTS_NAME_VALUES] = ArrayList(results.names.values)
        }

        private fun clearSavedResults() {
            savedStateHandle.remove<String>(KEY_RESULTS_WINNER)
            savedStateHandle.remove<ArrayList<String>>(KEY_RESULTS_ORDER)
            savedStateHandle.remove<ArrayList<String>>(KEY_RESULTS_NAME_KEYS)
            savedStateHandle.remove<ArrayList<String>>(KEY_RESULTS_NAME_VALUES)
        }

        private fun restoreSavedResults(): RacePhase.Results? {
            val winner = savedStateHandle.get<String>(KEY_RESULTS_WINNER)?.takeIf { it.isNotBlank() } ?: return null
            val order =
                savedStateHandle
                    .get<ArrayList<String>>(KEY_RESULTS_ORDER)
                    ?.takeIf { it.isNotEmpty() }
                    ?: return null
            val keys = savedStateHandle.get<ArrayList<String>>(KEY_RESULTS_NAME_KEYS).orEmpty()
            val values = savedStateHandle.get<ArrayList<String>>(KEY_RESULTS_NAME_VALUES).orEmpty()
            val names =
                keys
                    .zip(values)
                    .toMap()
            return RacePhase.Results(winner = winner, order = order, names = names)
        }

        /** Back to the lobby from results or an aborted countdown/race. Seats stay. */
        override fun backToLobby() {
            seatJob?.cancel()
            seatJob = null
            countdownJob?.cancel()
            countdownJob = null
            tickJob?.cancel()
            tickJob = null
            clearSavedResults()
            localInputs.value = emptyMap()
            if (_racePhase.value is RacePhase.Racing) {
                kartHost.host?.endRace()
            }
            race = null
            _racePhase.value = RacePhase.Lobby(kartHost.latestLobby())
        }

        override fun onCleared() {
            seatJob?.cancel()
            countdownJob?.cancel()
            tickJob?.cancel()
            kartHost.stop()
            kartAchievementsManager.release()
            super.onCleared()
        }

        /** Shared constants and helpers for KartViewModel. */
        companion object {
            /** Ticks per second for the placeholder race loop. */
            private const val TICK_MS = 50L

            /** Upper bound on a single placeholder simulation step to prevent teleporting after pauses. */
            private const val MAX_TICK_DT_MS = 250L

            /** Buzz length for a place-loss hit. */
            private const val RUMBLE_HIT_MS = 180

            /** Buzz length for the finish-line celebration. */
            private const val RUMBLE_FINISH_MS = 250

            /** Laps per race. Mirrors the placeholder's default. */
            private const val RACE_LAPS = 3

            /** Seconds of 3-2-1 before controls go live. */
            private const val COUNTDOWN_SECONDS = 3

            /** One countdown tick: a single second. */
            private const val COUNTDOWN_STEP_MS = 1_000L

            /** Poll step while waiting for the controller host to come up. */
            private const val HOST_WAIT_MS = 50L

            /** Cap on how long [ensureLocalSeat] waits for host startup before giving up. */
            private const val HOST_WAIT_TIMEOUT_MS = 10_000L

            private const val KEY_LOCAL_PLAYER_ID = "kart_local_player_id"
            private const val KEY_RESULTS_WINNER = "kart_results_winner"
            private const val KEY_RESULTS_ORDER = "kart_results_order"
            private const val KEY_RESULTS_NAME_KEYS = "kart_results_name_keys"
            private const val KEY_RESULTS_NAME_VALUES = "kart_results_name_values"

            private fun loadAchievementsJson(application: Application): String =
                try {
                    application.assets
                        .open("achievements.json")
                        .bufferedReader()
                        .use { it.readText() }
                } catch (e: IOException) {
                    Log.error(TAG, "Could not read achievements.json asset", e)
                    "[]"
                }
        }
    }

/**
 * One native standings row. Parsed by hand (not kotlinx.serialization): the engine emits a
 * fixed tiny shape and the game must never crash the tick on a malformed frame.
 */
internal data class NativeStanding(
    val player: String,
    val lap: Int,
    val progress: Float,
    val place: Int,
)

internal fun parseNativeStandings(json: String): List<NativeStanding> {
    val text = json.trim()
    if (!text.startsWith("[") || !text.endsWith("]")) return emptyList()
    val rows = text.removePrefix("[").removeSuffix("]").split("},")
    if (rows.size == 1 && rows[0].isBlank()) return emptyList()
    return rows.mapNotNull { row ->
        val obj = row.trim().removeSuffix("}").removePrefix("{")

        fun field(name: String): String? {
            val key = "\"$name\":"
            val at = obj.indexOf(key)
            if (at < 0) return null
            val rest = obj.substring(at + key.length).trim()
            return if (rest.startsWith("\"")) {
                rest.removePrefix("\"").substringBefore("\"")
            } else {
                rest.substringBefore(",").trim()
            }
        }
        val player = field("player")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val lap = field("lap")?.toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
        val progress =
            field("progress")
                ?.toFloatOrNull()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: return@mapNotNull null
        val place = field("place")?.toIntOrNull()?.takeIf { it >= 1 } ?: return@mapNotNull null
        NativeStanding(player, lap, progress, place)
    }
}
