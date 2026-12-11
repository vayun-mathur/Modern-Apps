package com.vayunmathur.games.logicgate.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.games.logicgate.data.CircuitStore
import com.vayunmathur.games.logicgate.data.ComponentStore
import com.vayunmathur.games.logicgate.data.ProgressStore
import com.vayunmathur.games.logicgate.domain.levels.Chapter
import com.vayunmathur.games.logicgate.domain.levels.ChipGroups
import com.vayunmathur.games.logicgate.domain.levels.LevelDef
import com.vayunmathur.games.logicgate.domain.levels.LevelRegistry
import com.vayunmathur.games.logicgate.domain.levels.TrayGroup
import com.vayunmathur.games.logicgate.domain.model.Board
import com.vayunmathur.games.logicgate.domain.model.ChipCatalog
import com.vayunmathur.games.logicgate.domain.model.ChipSpec
import com.vayunmathur.games.logicgate.domain.model.Circuit
import com.vayunmathur.games.logicgate.domain.model.CustomChip
import com.vayunmathur.games.logicgate.domain.model.PinChips
import com.vayunmathur.games.logicgate.domain.model.pinRemap
import com.vayunmathur.games.logicgate.domain.model.remapChipPins
import com.vayunmathur.games.logicgate.domain.sim.Scoring
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.util.UUID

/**
 * Owns progression, the player's sandbox components, and the open [editor]. Components are kept
 * in memory and saved as a whole; when an edit moves a component's pins, every circuit that uses
 * it is rewired to follow. Transient editor UI state (brief visibility, open chip sheet, probed
 * test row, manual board inputs) is mirrored to [savedStateHandle] to survive process death.
 */
class LogicViewModel
    @JvmOverloads
    constructor(
        application: Application,
        private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
        compute: CoroutineDispatcher = Dispatchers.Default,
        private val io: CoroutineDispatcher = Dispatchers.IO,
    ) : AndroidViewModel(application) {
        private val circuits = CircuitStore(application, io)
        private val components = ComponentStore(application, io)
        private val progress = ProgressStore(application)

        private val _achievementsManager = MutableStateFlow<LogicAchievements?>(null)
        val achievementsManager: StateFlow<LogicAchievements?> = _achievementsManager.asStateFlow()

        val editor = EditorSession(viewModelScope, compute, ::persist, ::recordSolve, ::saveUiState)
        val game: StateFlow<GameUiState?> = editor.state

        private val _progression = MutableStateFlow(ProgressionUiState())
        val progression: StateFlow<ProgressionUiState> = _progression.asStateFlow()

        private val _sandbox = MutableStateFlow(SandboxUiState())
        val sandbox: StateFlow<SandboxUiState> = _sandbox.asStateFlow()

        private val _catalog = MutableStateFlow(ChipCatalog.Builtin)
        val catalog: StateFlow<ChipCatalog> = _catalog.asStateFlow()

        private var completed: Set<String> = emptySet()
        private var fitToken = 0
        private var justCreated: String? = null
        private var openJob: Job? = null
        private val componentsLoaded = CompletableDeferred<Unit>()

        init {
            viewModelScope.launch {
                try {
                    val loaded =
                        withContext(io) {
                            try {
                                components.load()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: IOException) {
                                Log.error(TAG, "Failed to load sandbox components", e)
                                emptyList()
                            }
                        }
                    setCustoms(loaded, save = false)
                } finally {
                    componentsLoaded.complete(Unit)
                }
                refreshProgression()
                val manager = withContext(io) { loadAchievements(application) }
                if (!isActive) {
                    manager?.close()
                    return@launch
                }
                _achievementsManager.value = manager
                if (manager != null) {
                    withContext(io) { manager.checkExistingAchievements() }
                }
            }
        }

        fun dismissAchievement() = _achievementsManager.value?.dismissNotification()

        /** Flushes any debounced circuit or component writes immediately, e.g. on ON_STOP. */
        fun flushPendingSaves() {
            circuits.flushNow()
            components.flushNow()
        }

        override fun onCleared() {
            super.onCleared()
            openJob?.cancel()
            circuits.flushAndClose()
            components.flushAndClose()
            _achievementsManager.value?.close()
        }

        fun openLevel(id: String) {
            if (game.value?.level?.id == id && game.value?.catalog === _catalog.value) return
            val level = LevelRegistry[id] ?: return
            openJob?.cancel()
            editor.open(null)
            openJob =
                viewModelScope.launch {
                    componentsLoaded.await()
                    val saved =
                        withContext(io) {
                            try {
                                circuits.load(id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: IOException) {
                                Log.error(TAG, "Failed to load saved circuit for level $id", e)
                                null
                            }
                        }
                    val firstVisit =
                        withContext(io) {
                            try {
                                progress.markBriefSeen(id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: IOException) {
                                Log.error(TAG, "Failed to mark brief seen for level $id", e)
                                false
                            }
                        }
                    val catalog = _catalog.value
                    val circuit = (saved ?: Circuit.forLevel(level.io)).sanitized(level.io, catalog.lookup(level.io))
                    val chips = levelChips(level, catalog)
                    val target = LEVEL_TARGET_PREFIX + id
                    val restored = restoreUiState(target, level.inputs.size, firstVisit, chips)
                    val state =
                        GameUiState(
                            mode = EditorMode.Level(level),
                            board = Board(circuit, level.io),
                            catalog = catalog,
                            chips = chips,
                            manualInputs = restored.manualInputs,
                            tray = ChipGroups.sections(chips, catalog),
                            defaultGroup = TrayGroup.Builtin(level.chapter),
                            probeCase = restored.probeCase,
                            bestCost =
                                _progression.value.levels
                                    .firstOrNull { it.id == id }
                                    ?.bestCost,
                            showBrief = restored.showBrief,
                            infoChip = restored.infoChip,
                            fitToken = ++fitToken,
                            nextLevelId = LevelRegistry.next(id)?.id,
                        )
                    saveUiState(state)
                    editor.open(state.copy(cost = cost(state, circuit)))
                }
        }

        /** Opens sandbox component [id] in the editor. */
        fun openComponent(id: String) {
            if (game.value?.sandbox?.id == id && game.value?.catalog === _catalog.value) return
            openJob?.cancel()
            if (!componentsLoaded.isCompleted) {
                openJob =
                    viewModelScope.launch {
                        componentsLoaded.await()
                        openComponentNow(id)
                    }
                return
            }
            openComponentNow(id)
        }

        private fun openComponentNow(id: String) {
            val catalog = _catalog.value
            val chip = catalog.custom(id) ?: return
            val pins = chip.board.io
            val board = chip.board.copy(circuit = chip.board.circuit.sanitized(pins, catalog.lookup(pins)))
            val chips = sandboxChips(id, catalog)
            val target = COMPONENT_TARGET_PREFIX + id
            val restored = restoreUiState(target, board.io.inputs.size, id == justCreated, chips)
            val state =
                GameUiState(
                    mode = EditorMode.Sandbox(id, chip.name, chip.group),
                    board = board,
                    catalog = catalog,
                    chips = chips,
                    manualInputs = restored.manualInputs,
                    tray = ChipGroups.sections(chips, catalog),
                    defaultGroup = TrayGroup.Builtin(Chapter.BASICS),
                    showBrief = restored.showBrief,
                    infoChip = restored.infoChip,
                    fitToken = ++fitToken,
                )
            justCreated = null
            saveUiState(state)
            editor.open(state.copy(cost = cost(state, board.circuit)))
        }

        /** Adds an empty component named [name] in [group] and returns its id. */
        fun createComponent(
            name: String,
            group: String,
        ): String {
            val id = CustomChip.PREFIX + UUID.randomUUID()
            val chip = CustomChip(id, name.trim(), group.trim().ifEmpty { CustomChip.DEFAULT_GROUP }, Board.Empty)
            setCustoms(_catalog.value.customs + chip)
            justCreated = id
            return id
        }

        /** Deletes component [id]; any copies of it on other boards drop out as unknown chips. */
        fun deleteComponent(id: String) {
            if (game.value?.sandbox?.id == id) {
                openJob?.cancel()
                editor.open(null)
            }
            if (savedStateHandle.get<String>(KEY_TARGET) == COMPONENT_TARGET_PREFIX + id) {
                clearSavedUiState()
            }
            setCustoms(_catalog.value.customs.filterNot { it.id == id })
        }

        private fun persist(state: GameUiState) {
            when (val mode = state.mode) {
                is EditorMode.Level -> circuits.save(mode.def.id, state.circuit)
                is EditorMode.Sandbox -> saveComponent(CustomChip(mode.id, mode.name, mode.group, state.board))
            }
        }

        private fun saveComponent(chip: CustomChip) {
            val old = _catalog.value.custom(chip.id) ?: return
            val remap = pinRemap(old, chip)
            val customs =
                _catalog.value.customs.map { c ->
                    when {
                        c.id == chip.id -> chip
                        remap != null ->
                            c.copy(
                                board = c.board.copy(circuit = c.board.circuit.remapChipPins(chip.id, remap)),
                            )
                        else -> c
                    }
                }
            setCustoms(customs)
            editor.update { if (it.sandbox?.id == chip.id) it.copy(catalog = _catalog.value) else it }
            if (remap != null) {
                viewModelScope.launch(io) {
                    try {
                        circuits.rewriteAll { it.remapChipPins(chip.id, remap) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        Log.error(TAG, "Failed to rewrite circuits after pin remap for ${chip.id}", e)
                    }
                }
            }
        }

        private fun Circuit.remapChipPins(
            chipId: String,
            remap: Pair<IntArray, IntArray>,
        ) = remapChipPins(chipId, remap.first, remap.second)

        private fun setCustoms(
            customs: List<CustomChip>,
            save: Boolean = true,
        ) {
            val catalog = ChipCatalog(customs)
            _catalog.value = catalog
            if (save) components.save(customs)
            _sandbox.value =
                SandboxUiState(
                    customs.map { c ->
                        ComponentCard(c.id, c.name, c.group, c.inputs.size, c.outputs.size, catalog[c.id]?.nandCost)
                    },
                )
        }

        private fun levelChips(
            level: LevelDef,
            catalog: ChipCatalog,
        ): List<ChipSpec> =
            (LevelRegistry.allowedChips(level.id) + catalog.customs.map { it.id }).mapNotNull { catalog[it] }

        /** Unlocked built-ins, pins, and every component that does not contain [id]. */
        private fun sandboxChips(
            id: String,
            catalog: ChipCatalog,
        ): List<ChipSpec> {
            val customs = catalog.customs.filterNot { catalog.uses(it.id, id) }.map { it.id }
            return (LevelRegistry.unlockedChips(completed) + customs).mapNotNull { catalog[it] } + PinChips.all
        }

        private fun recordSolve(state: GameUiState) {
            val level = state.level ?: return
            viewModelScope.launch {
                withContext(io) {
                    progress.record(level.id, state.cost)
                    _achievementsManager.value?.checkExistingAchievements()
                }
                refreshProgression()
            }
        }

        private suspend fun refreshProgression() {
            val best = withContext(io) { progress.bestCosts() }
            completed = best.keys
            _progression.value =
                ProgressionUiState(
                    LevelRegistry.levels.mapIndexed { i, l ->
                        LevelCard(
                            id = l.id,
                            number = i + 1,
                            title = l.title,
                            chapter = l.chapter,
                            unlocked = LevelRegistry.isUnlocked(l.id, best.keys),
                            stars = best[l.id]?.let { Scoring.stars(solved = true, cost = it, par = l.par) } ?: 0,
                            bestCost = best[l.id],
                            par = l.par,
                        )
                    },
                )
            editor.update { s -> s.level?.let { s.copy(bestCost = best[it.id]) } ?: s }
        }

        private fun loadAchievements(application: Application): LogicAchievements? =
            try {
                val json =
                    application.assets
                        .open("achievements.json")
                        .bufferedReader()
                        .use { it.readText() }
                LogicAchievements(application, json, progress)
            } catch (e: IOException) {
                Log.error(TAG, "Failed to read achievements.json", e)
                null
            } catch (e: SerializationException) {
                Log.error(TAG, "Failed to parse achievements.json", e)
                null
            }

        private data class RestoredUiState(
            val manualInputs: List<Int>,
            val probeCase: Int?,
            val showBrief: Boolean,
            val infoChip: ChipSpec?,
        )

        private fun restoreUiState(
            target: String,
            inputCount: Int,
            defaultShowBrief: Boolean,
            chips: List<ChipSpec>,
        ): RestoredUiState {
            if (savedStateHandle.get<String>(KEY_TARGET) != target) {
                return RestoredUiState(
                    manualInputs = List(inputCount) { 0 },
                    probeCase = null,
                    showBrief = defaultShowBrief,
                    infoChip = null,
                )
            }
            val savedInputs = savedStateHandle.get<IntArray>(KEY_MANUAL_INPUTS)
            val manualInputs = List(inputCount) { i -> savedInputs?.getOrNull(i) ?: 0 }
            val probeCase = savedStateHandle.get<Int>(KEY_PROBE_CASE)?.takeIf { it >= 0 }
            val showBrief = savedStateHandle.get<Boolean>(KEY_SHOW_BRIEF) ?: defaultShowBrief
            val infoChipId = savedStateHandle.get<String>(KEY_INFO_CHIP)
            val infoChip = infoChipId?.let { id -> chips.firstOrNull { it.id == id } }
            return RestoredUiState(manualInputs, probeCase, showBrief, infoChip)
        }

        private fun saveUiState(state: GameUiState) {
            val target =
                when (val mode = state.mode) {
                    is EditorMode.Level -> LEVEL_TARGET_PREFIX + mode.def.id
                    is EditorMode.Sandbox -> COMPONENT_TARGET_PREFIX + mode.id
                }
            savedStateHandle[KEY_TARGET] = target
            savedStateHandle[KEY_MANUAL_INPUTS] = state.manualInputs.toIntArray()
            savedStateHandle[KEY_PROBE_CASE] = state.probeCase ?: NO_PROBE_CASE
            savedStateHandle[KEY_SHOW_BRIEF] = state.showBrief
            savedStateHandle[KEY_INFO_CHIP] = state.infoChip?.id
        }

        private fun clearSavedUiState() {
            savedStateHandle.remove<String>(KEY_TARGET)
            savedStateHandle.remove<IntArray>(KEY_MANUAL_INPUTS)
            savedStateHandle.remove<Int>(KEY_PROBE_CASE)
            savedStateHandle.remove<Boolean>(KEY_SHOW_BRIEF)
            savedStateHandle.remove<String>(KEY_INFO_CHIP)
        }

        private companion object {
            const val TAG = "LogicViewModel"
            const val LEVEL_TARGET_PREFIX = "level:"
            const val COMPONENT_TARGET_PREFIX = "component:"
            const val KEY_TARGET = "lg_editor_target"
            const val KEY_MANUAL_INPUTS = "lg_editor_manual_inputs"
            const val KEY_PROBE_CASE = "lg_editor_probe_case"
            const val KEY_SHOW_BRIEF = "lg_editor_show_brief"
            const val KEY_INFO_CHIP = "lg_editor_info_chip"
            const val NO_PROBE_CASE = -1
        }
    }
