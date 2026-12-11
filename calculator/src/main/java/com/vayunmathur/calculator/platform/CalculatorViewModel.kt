package com.vayunmathur.calculator.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.calculator.domain.AngleMode
import com.vayunmathur.calculator.domain.FeatureKind
import com.vayunmathur.calculator.domain.GraphPoint

/** One plotted curve on the graph screen — Cartesian `y = f(x)` or polar `r = f(θ)`. */
data class GraphFunction(
    val id: Long,
    val text: String = "",
    val color: Color,
    val enabled: Boolean = true,
    val polar: Boolean = false,
)

/**
 * A notable point the user revealed by touching near it. Held as the feature itself rather
 * than as pre-rendered text so the UI can colour and localise the label.
 */
data class GraphMarker(
    val point: GraphPoint,
    val kind: FeatureKind,
    /** The curve it belongs to, or the two curves that cross there. */
    val curveIds: List<Long>,
)

/**
 * Holds all calculator state at the Activity scope so it survives switching between the
 * Calculator and Graph tabs (which reset the nav back stack) as well as process death via
 * [SavedStateHandle].
 *
 * The per-tab state lives in [CalculatorTab], [GraphTab] and [UnitConverterTab]; this class
 * only owns the shared trig mode and delegates each actions interface to its tab, which is
 * what keeps it under detekt's function cap.
 */
class CalculatorViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle? = null,
    private val calculator: CalculatorTab = CalculatorTab(savedStateHandle, restoreAngleMode(savedStateHandle)),
    private val graph: GraphTab = GraphTab(savedStateHandle, restoreAngleMode(savedStateHandle)),
    private val converter: UnitConverterTab = UnitConverterTab(application, savedStateHandle),
) : AndroidViewModel(application),
    CalculatorActions by calculatorActionAdapter(calculator),
    GraphActions by graphActionAdapter(graph),
    UnitConverterActions by converterActionAdapter(converter) {
    /**
     * Java-visible two-arg constructor for `SavedStateViewModelFactory` (used by `by viewModels()`):
     * preserves input, history, variables, angle mode, graph functions and converter input across
     * process death.
     */
    constructor(application: Application, savedStateHandle: SavedStateHandle) : this(
        application = application,
        savedStateHandle = savedStateHandle,
        calculator = CalculatorTab(savedStateHandle, restoreAngleMode(savedStateHandle)),
        graph = GraphTab(savedStateHandle, restoreAngleMode(savedStateHandle)),
        converter = UnitConverterTab(application, savedStateHandle),
    )

    /**
     * Java-visible single-arg constructor for tests and `AndroidViewModelFactory`: leaves
     * [savedStateHandle] unset so callers constructing `CalculatorViewModel(app)` keep working.
     */
    constructor(application: Application) : this(application, savedStateHandle = null)

    // ---- Shared ----
    var angleMode by mutableStateOf(restoreAngleMode(savedStateHandle))
        private set

    /**
     * Snapshot of everything the keypad screen draws.
     */
    val calculatorUiState: CalculatorUiState
        get() = calculator.uiState.copy(angleMode = angleMode)

    /** Snapshot of everything the graph screen draws. */
    val graphUiState: GraphUiState
        get() = graph.uiState.copy(angleMode = angleMode)

    val unitConverterUiState: UnitConverterUiState
        get() = converter.uiState

    init {
        calculator.angleMode = angleMode
        graph.angleMode = angleMode
        converter.start(viewModelScope)
    }

    /**
     * Flip the trig mode shared by the keypad and graph tabs, refreshing the live preview.
     * This resolves the [CalculatorActions.toggleAngleMode]/[GraphActions.toggleAngleMode]
     * delegation conflict.
     */
    override fun toggleAngleMode() {
        angleMode = if (angleMode == AngleMode.RADIANS) AngleMode.DEGREES else AngleMode.RADIANS
        savedStateHandle?.set(STATE_ANGLE_MODE, angleMode.name)
        calculator.angleMode = angleMode
        graph.angleMode = angleMode
        calculator.refresh()
    }

    /** Saved-state key and helper for restoring [angleMode]. */
    companion object {
        private const val STATE_ANGLE_MODE = "calc_angle_mode"

        private fun restoreAngleMode(handle: SavedStateHandle?): AngleMode =
            handle
                ?.get<String>(STATE_ANGLE_MODE)
                ?.let { name -> AngleMode.entries.firstOrNull { it.name == name } }
                ?: AngleMode.RADIANS
    }
}
