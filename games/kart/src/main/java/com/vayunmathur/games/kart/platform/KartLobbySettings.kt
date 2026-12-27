package com.vayunmathur.games.kart.platform

import com.vayunmathur.games.kart.data.AiDifficulty
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.ItemRule
import com.vayunmathur.games.kart.data.KartDataStore
import com.vayunmathur.games.kart.data.SpeedClass
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Handles lobby-only setup mutations & persistence for [KartViewModel]. */
internal class KartLobbySettings(
    private val dataStore: KartDataStore,
    private val scope: CoroutineScope,
    private val exceptionHandler: CoroutineExceptionHandler,
    private val isInLobby: () -> Boolean,
    private val currentState: () -> KartUiState,
    private val onMuteChanged: (Boolean) -> Unit,
) : KartGameActions {
    private fun save(block: suspend () -> Unit) {
        if (!isInLobby()) return
        scope.launch(Dispatchers.IO + exceptionHandler) { block() }
    }

    override fun selectCup(cupIndex: Int) = save { dataStore.saveCup(cupIndex) }

    override fun selectTrack(trackIndex: Int) = save { dataStore.saveSelectedTrack(trackIndex) }

    override fun selectSpeedClass(speedClass: SpeedClass) = save { dataStore.saveSpeedClass(speedClass) }

    override fun selectGameMode(mode: GameMode) = save { dataStore.saveGameMode(mode) }

    override fun selectArena(arenaIndex: Int) = save { dataStore.saveSelectedArena(arenaIndex) }

    override fun selectAiDifficulty(difficulty: AiDifficulty) = save { dataStore.saveAiDifficulty(difficulty) }

    override fun selectItemRule(rule: ItemRule) = save { dataStore.saveItemRule(rule) }

    override fun selectVsRaceCount(count: Int) = save { dataStore.saveVsRaceCount(count) }

    override fun selectDriver(driverId: Int) =
        save { dataStore.saveBuild(currentState().progress.build.copy(driverId = driverId)) }

    override fun selectChassis(chassisId: Int) =
        save { dataStore.saveBuild(currentState().progress.build.copy(chassisId = chassisId)) }

    override fun selectTires(tireId: Int) =
        save { dataStore.saveBuild(currentState().progress.build.copy(tireId = tireId)) }

    override fun selectGlider(gliderId: Int) =
        save { dataStore.saveBuild(currentState().progress.build.copy(gliderId = gliderId)) }

    override fun setAutoAccelerate(enabled: Boolean) = save { dataStore.saveAutoAccelerate(enabled) }

    override fun setSmartSteering(enabled: Boolean) = save { dataStore.saveSmartSteering(enabled) }

    override fun setAudioMuted(muted: Boolean) {
        onMuteChanged(muted)
        scope.launch(Dispatchers.IO + exceptionHandler) { dataStore.saveAudioMuted(muted) }
    }
}
