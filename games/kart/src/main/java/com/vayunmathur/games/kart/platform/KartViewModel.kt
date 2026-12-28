package com.vayunmathur.games.kart.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.e2ee.PqcIdentity
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.AiDifficulty
import com.vayunmathur.games.kart.data.CupTrophy
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.ItemRule
import com.vayunmathur.games.kart.data.KartDataStore
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.data.SpeedClass
import com.vayunmathur.games.kart.domain.GamepadMapper
import com.vayunmathur.games.kart.domain.KartRules
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.games.kart.domain.TouchDriveState
import com.vayunmathur.games.kart.util.KartNative
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AchievementsManager
import com.vayunmathur.sdk.controller.ControllerInput
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val TAG = "KartViewModel"

/** Owns garage setup, 4-mode race/series orchestration, LAN host, countdown, SFX, and persistence. */
@Suppress("TooManyFunctions")
class KartViewModel
    @JvmOverloads
    constructor(
        application: Application,
        private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ) : AndroidViewModel(application),
        KartGameActions {
        val dataStore = KartDataStore(application)
        private val audio = KartAudio()
        private val exceptionHandler = CoroutineExceptionHandler { _, t -> Log.error(TAG, "Unhandled error", t) }
        private val kartAchievementsManager =
            KartAchievementsManager(
                application,
                KartIdentityLoader.loadAchievementsJson(application),
                dataStore,
                viewModelScope,
            )
        val achievementsManager: AchievementsManager = kartAchievementsManager

        private val _uiState = MutableStateFlow(KartUiState())
        val uiState: StateFlow<KartUiState> = _uiState.asStateFlow()
        private val pairingStore = KartPairingStore(application)

        @Volatile
        private var pqcIdentity: PqcIdentity? = null

        @Volatile
        private var activeYuu: YuuDriverInfo? = null

        private val kartHost =
            KartHost(
                context = application,
                publicBundle = { pqcIdentity?.publicBundle },
                unsealSecret = { KartIdentityLoader.unsealSessionSecret(pqcIdentity, it) },
                pairingStore = pairingStore,
                trackName = { _uiState.value.selectedTrack?.name ?: _uiState.value.cup?.name ?: "Sunset Oval" },
            )

        private val _racePhase =
            MutableStateFlow<RacePhase>(
                KartSavedResults.restore(savedStateHandle) ?: RacePhase.Lobby(kartHost.lobby.value),
            )
        val racePhase: StateFlow<RacePhase> = _racePhase.asStateFlow()

        private val settings =
            KartLobbySettings(dataStore, viewModelScope, exceptionHandler, {
                _racePhase.value is RacePhase.Lobby
            }, { _uiState.value }) {
                audio.muted = it
            }

        private var seatJob: Job? = null
        private var countdownJob: Job? = null
        private val localInputs = MutableStateFlow<Map<String, ControllerInput>>(emptyMap())
        private var seriesCupId: Int = 0
        private var seriesRaceIndex: Int = 0
        private var seriesRaceCount: Int = 1
        private var seriesPoints: Map<String, Int> = emptyMap()
        private var gasAtThree: Boolean = false
        private var gasAtTwo: Boolean = false

        var localPlayerId: String? = savedStateHandle[KEY_LOCAL_PLAYER_ID]
            private set

        private val raceSession =
            KartRaceSession(
                scope = viewModelScope,
                exceptionHandler = exceptionHandler,
                audio = audio,
                latestInputs = { kartHost.latestInputs() + localInputs.value },
                localSeatsProvider = ::localPlayerIds,
                rumble = { id, fb -> kartHost.host?.rumble(id, fb) },
                onPhase = { _racePhase.value = it },
                onFinished = ::finishRace,
            )

        init {
            kartAchievementsManager.checkExistingAchievements()
            viewModelScope.launch(Dispatchers.IO + exceptionHandler) {
                KartAssets.loadBundledModels(application.assets)
                pqcIdentity = KartIdentityLoader.loadPqcIdentity(pairingStore)
            }
            viewModelScope.launch(Dispatchers.IO + exceptionHandler) {
                val yuu = KartIdentityLoader.loadActiveYuu(application)
                activeYuu = yuu
                if (yuu != null && yuu.name.isNotBlank()) {
                    _uiState.value = _uiState.value.copy(activeYuuName = yuu.name)
                }
            }
            viewModelScope.launch(Dispatchers.IO + exceptionHandler) { kartHost.start() }
            viewModelScope.launch(exceptionHandler) {
                kartHost.lobby.collectLatest { lobby ->
                    if (_racePhase.value is RacePhase.Lobby) _racePhase.value = RacePhase.Lobby(lobby)
                }
            }
            viewModelScope.launch(exceptionHandler) { dataStore.progress.collectLatest(::applyProgress) }
        }

        private fun applyProgress(progress: KartProgress) {
            audio.muted = progress.audioMuted
            val cup = KartRules.cupAt(progress.currentCup)
            val track =
                if (progress.gameMode.isBattle) {
                    KartRules.arenaAt(progress.selectedArena)
                } else {
                    KartRules.trackAt(progress.currentCup, progress.selectedTrack)
                }
            _uiState.value =
                KartUiState(
                    cup = cup,
                    progress = progress,
                    selectedTrack = track,
                    speedClass = progress.speedClass,
                    activeYuuName = activeYuu?.name?.takeIf { it.isNotBlank() },
                )
            kartHost.refreshBeacon()
        }

        override fun selectCup(cupIndex: Int) = settings.selectCup(cupIndex)

        override fun selectTrack(trackIndex: Int) = settings.selectTrack(trackIndex)

        override fun selectSpeedClass(speedClass: SpeedClass) = settings.selectSpeedClass(speedClass)

        override fun selectGameMode(mode: GameMode) = settings.selectGameMode(mode)

        override fun selectArena(arenaIndex: Int) = settings.selectArena(arenaIndex)

        override fun selectAiDifficulty(difficulty: AiDifficulty) = settings.selectAiDifficulty(difficulty)

        override fun selectItemRule(rule: ItemRule) = settings.selectItemRule(rule)

        override fun selectVsRaceCount(count: Int) = settings.selectVsRaceCount(count)

        override fun selectDriver(driverId: Int) = settings.selectDriver(driverId)

        override fun selectChassis(chassisId: Int) = settings.selectChassis(chassisId)

        override fun selectTires(tireId: Int) = settings.selectTires(tireId)

        override fun selectGlider(gliderId: Int) = settings.selectGlider(gliderId)

        override fun setAutoAccelerate(enabled: Boolean) = settings.setAutoAccelerate(enabled)

        override fun setSmartSteering(enabled: Boolean) = settings.setSmartSteering(enabled)

        override fun setAudioMuted(muted: Boolean) = settings.setAudioMuted(muted)

        override fun togglePause() = raceSession.togglePause()

        override fun startRace() {
            if (_racePhase.value !is RacePhase.Lobby) return
            val progress = _uiState.value.progress
            seriesCupId = KartRules.cupAt(progress.currentCup).id
            seriesRaceIndex = 0
            seriesPoints = emptyMap()
            seriesRaceCount =
                when (progress.gameMode) {
                    GameMode.GRAND_PRIX -> GRAND_PRIX_RACES
                    GameMode.VS_RACE -> progress.vsRaceCount.coerceIn(1, MAX_VS_RACES)
                    else -> 1
                }
            launchCountdown()
        }

        override fun nextSeriesRace() {
            val current = _racePhase.value as? RacePhase.Results ?: return
            if (!current.canAdvanceSeries) return
            seriesRaceIndex += 1
            launchCountdown()
        }

        private fun launchCountdown() {
            KartSavedResults.clear(savedStateHandle)
            gasAtThree = false
            gasAtTwo = false
            _racePhase.value = RacePhase.Countdown(COUNTDOWN_SECONDS)
            val seat = localPlayerId ?: "local-${System.currentTimeMillis()}"
            localPlayerId = seat
            savedStateHandle[KEY_LOCAL_PLAYER_ID] = seat
            ensureLocalSeat(seat)
            countdownJob?.cancel()
            countdownJob =
                viewModelScope.launch(exceptionHandler) {
                    for (count in COUNTDOWN_SECONDS downTo 1) {
                        _racePhase.value = RacePhase.Countdown(count, rocketChargeReady = count == 2)
                        audio.playCountdown(isGo = false)
                        delay(COUNTDOWN_STEP_MS)
                    }
                    audio.playCountdown(isGo = true)
                    beginRace(seat, KartRules.evaluateRocketStart(gasAtThree, gasAtTwo))
                }
        }

        override fun onTouchDrive(state: TouchDriveState) {
            val phase = _racePhase.value
            if (phase is RacePhase.Countdown) {
                recordCountdownGas(phase.secondsLeft, state.gas)
                return
            }
            if (phase !is RacePhase.Racing) return
            localPlayerId?.let { feedLocalInput(state.toControllerInput(it)) }
        }

        fun onLocalStick(
            playerId: String,
            x: Float,
            y: Float,
        ) {
            val phase = _racePhase.value
            if (phase is RacePhase.Countdown) {
                recordCountdownGas(phase.secondsLeft, y < -COUNTDOWN_GAS_THRESHOLD)
                return
            }
            if (phase !is RacePhase.Racing) return
            feedLocalInput(ControllerInput(playerId = playerId, seq = 0L, axes = listOf(x, y, 0f, 0f, 0f, 0f)))
        }

        fun onGamepadSeat(
            playerId: String,
            name: String,
            present: Boolean,
        ) {
            val fallback = getApplication<Application>().getString(R.string.driver_gamepad)
            if (present) {
                kartHost.host?.addLocalPlayer(playerId, LanSanitizer.sanitizeDisplayName(name, fallback = fallback))
            } else {
                kartHost.host?.removeLocalPlayer(playerId)
            }
        }

        fun onGamepadInput(input: ControllerInput) {
            val phase = _racePhase.value
            if (phase is RacePhase.Countdown) {
                recordCountdownGas(
                    phase.secondsLeft,
                    GamepadMapper.toKartControl(input).throttle > COUNTDOWN_GAS_THRESHOLD,
                )
                return
            }
            if (phase !is RacePhase.Racing) return
            feedLocalInput(input)
        }

        private fun recordCountdownGas(
            secondsLeft: Int,
            gasHeld: Boolean,
        ) {
            if (!gasHeld) return
            if (secondsLeft == COUNTDOWN_STALL_SECOND) gasAtThree = true
            if (secondsLeft == 2) gasAtTwo = true
        }

        private fun beginRace(
            seat: String,
            rocketTier: Int,
        ) {
            localInputs.value = emptyMap()
            val fallbackDriver = getApplication<Application>().getString(R.string.driver_you)
            val lobby = kartHost.latestLobby()
            val (seats, names) = KartIdentityLoader.snapshotGrid(lobby, seat, fallbackDriver)
            val progress = _uiState.value.progress
            val seatYuus = KartIdentityLoader.resolveSeatYuus(seats, lobby, seat, progress.build, activeYuu)
            val activeTrack = KartIdentityLoader.resolveActiveTrack(progress, seriesCupId, seriesRaceIndex)
            kartHost.host?.startRace()
            if (KartNative.isAvailable) {
                raceSession.startNative(
                    seat,
                    seats,
                    names,
                    progress,
                    activeTrack,
                    seriesRaceIndex,
                    seriesRaceCount,
                    rocketTier,
                    seatYuus,
                )
            } else {
                raceSession.startPlaceholder(
                    seat,
                    seats,
                    names,
                    progress,
                    activeTrack,
                    seriesRaceIndex,
                    seriesRaceCount,
                    rocketTier,
                )
            }
        }

        private fun finishRace(outcome: RaceFinishOutcome) {
            raceSession.cancel()
            localInputs.value = emptyMap()
            KartIdentityLoader.celebrate(kartHost, outcome.order, localPlayerIds())
            kartHost.host?.endRace()
            val won = KartRules.isPlayerWin(outcome.winner, localPlayerId)
            audio.playFinishFanfare(won)
            achievementsManager.onAchievementUnlocked("first_race")
            if (won) achievementsManager.onAchievementUnlocked("first_win")
            val progress = _uiState.value.progress
            val activeTrack = KartIdentityLoader.resolveActiveTrack(progress, seriesCupId, seriesRaceIndex)
            val summary =
                KartSeriesScoring.buildResults(
                    outcome,
                    progress,
                    activeTrack,
                    localPlayerId,
                    seriesPoints,
                    seriesRaceIndex,
                    seriesRaceCount,
                )
            seriesPoints = summary.updatedSeriesPoints
            if (summary.isSeriesEnd) achievementsManager.onAchievementUnlocked("cup_complete")
            KartSavedResults.save(savedStateHandle, summary.results)
            _racePhase.value = summary.results
            viewModelScope.launch(Dispatchers.IO + exceptionHandler) {
                if (summary.isSeriesEnd && progress.gameMode == GameMode.GRAND_PRIX) {
                    summary.cupAward?.takeIf { it.trophy != CupTrophy.NONE }?.let { award ->
                        dataStore.recordCupTrophy(seriesCupId, progress.speedClass, award.trophy, award.stars)
                    }
                    KartRules.nextCup(progress.currentCup)?.let { dataStore.saveCup(it) }
                }
                if (progress.gameMode == GameMode.TIME_TRIALS && KartNative.isAvailable) {
                    dataStore.recordTimeTrial(
                        activeTrack.id,
                        outcome.totalRaceMs,
                        outcome.bestLapMs,
                        outcome.recordedGhost,
                    )
                }
                bankRaceStats(outcome.winner, localPlayerId, outcome.bestLapMs)
            }
        }

        internal suspend fun bankRaceStats(
            winner: String,
            localPlayerId: String?,
            bestLapMs: Long?,
        ) {
            if (!KartNative.isAvailable) return
            dataStore.recordRaceResult(won = KartRules.isPlayerWin(winner, localPlayerId), bestLapMs = bestLapMs)
        }

        override fun backToLobby() {
            seatJob?.cancel()
            countdownJob?.cancel()
            raceSession.cancel()
            KartSavedResults.clear(savedStateHandle)
            localInputs.value = emptyMap()
            if (_racePhase.value is RacePhase.Racing) kartHost.host?.endRace()
            _racePhase.value = RacePhase.Lobby(kartHost.latestLobby())
        }

        override fun onCleared() {
            seatJob?.cancel()
            countdownJob?.cancel()
            raceSession.cancel()
            audio.release()
            kartHost.stop()
            kartAchievementsManager.release()
            super.onCleared()
        }

        private fun feedLocalInput(input: ControllerInput) {
            localInputs.value = localInputs.value + (input.playerId to input)
            kartHost.host?.onLocalInput(input)
        }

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

        private fun localPlayerIds(): Set<String> =
            kartHost
                .latestLobby()
                .slots
                .filter { !it.remote }
                .map { it.playerId }
                .toSet()

        /** Shared constants for [KartViewModel]. */
        companion object {
            private const val GRAND_PRIX_RACES = 4
            private const val MAX_VS_RACES = 4
            private const val COUNTDOWN_SECONDS = 3
            private const val COUNTDOWN_STALL_SECOND = 3
            private const val COUNTDOWN_GAS_THRESHOLD = 0.5f
            private const val COUNTDOWN_STEP_MS = 1_000L
            private const val HOST_WAIT_MS = 50L
            private const val HOST_WAIT_TIMEOUT_MS = 10_000L
            private const val KEY_LOCAL_PLAYER_ID = "kart_local_player_id"
        }
    }
