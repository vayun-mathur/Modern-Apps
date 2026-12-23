package com.vayunmathur.calculator.platform

import com.vayunmathur.calculator.domain.AngleMode
import com.vayunmathur.calculator.domain.GraphPoint
import com.vayunmathur.calculator.domain.UnitCategory
import com.vayunmathur.calculator.domain.UnitDef

/**
 * The UI contract between [CalculatorViewModel] and the screens.
 *
 * Screens take a state value plus an actions interface rather than the ViewModel itself,
 * so they can be rendered by a `@Preview` — which is what the store listing images are
 * generated from. It lives in `platform` alongside the ViewModel rather than `ui` so the
 * dependency runs one way: `ui` depends on `platform`, and the ViewModel implements
 * these interfaces.
 *
 * One evaluated expression, kept for the history sheet. [result] is the pretty
 * display form (thin space, unit symbols like `°C`/`µm`, localised dates);
 * [resultToken] is the same value in the parser's ASCII token form, which is
 * what tapping the entry seeds the input with — the display form does not
 * re-parse. Defaults to [result] so plain numeric entries need no second form.
 */
data class HistoryEntry(
    val expression: String,
    val result: String,
    val resultToken: String = result,
)

/** How far the graph can be zoomed out and in, in pixels per unit. */
private const val MIN_GRAPH_SCALE = 2.0
private const val MAX_GRAPH_SCALE = 400000.0

/** The visible window in graph units. */
data class GraphBounds(
    val xMin: Double,
    val xMax: Double,
    val yMin: Double,
    val yMax: Double,
)

/**
 * Where the graph is looking: centre in graph units, and pixels per unit.
 *
 * Owns the screen<->graph transform so drawing, tap handling and analysis all share one
 * definition of it. Kept free of Compose types so it stays a plain value type.
 */
data class GraphViewport(
    val centerX: Double = 0.0,
    val centerY: Double = 0.0,
    val scale: Double = 60.0,
) {
    fun graphX(
        screenX: Float,
        widthPx: Float,
    ): Double = centerX + (screenX - widthPx / 2) / scale

    fun graphY(
        screenY: Float,
        heightPx: Float,
    ): Double = centerY + (heightPx / 2 - screenY) / scale

    fun screenX(
        graphX: Double,
        widthPx: Float,
    ): Float = ((graphX - centerX) * scale + widthPx / 2).toFloat()

    fun screenY(
        graphY: Double,
        heightPx: Float,
    ): Float = (heightPx / 2 - (graphY - centerY) * scale).toFloat()

    fun bounds(
        widthPx: Float,
        heightPx: Float,
    ): GraphBounds =
        GraphBounds(
            xMin = graphX(0f, widthPx),
            xMax = graphX(widthPx, widthPx),
            yMin = graphY(heightPx, heightPx),
            yMax = graphY(0f, heightPx),
        )

    /**
     * The viewport after a transform gesture: zoom about the centroid, so the graph point
     * under the fingers stays under them, then pan at the new scale.
     */
    fun transformed(
        centroidX: Float,
        centroidY: Float,
        panX: Float,
        panY: Float,
        zoom: Float,
        widthPx: Float,
        heightPx: Float,
    ): GraphViewport {
        if (!isFinitePositive(zoom) || !areFinite(panX, panY)) return this
        if (!areFinite(centroidX, centroidY) || !arePositive(widthPx, heightPx)) return this
        val newScale = (scale * zoom).coerceIn(MIN_GRAPH_SCALE, MAX_GRAPH_SCALE)
        // Reused only for its centre->centroid offset at the new scale.
        val atNewScale = GraphViewport(scale = newScale)
        val nextX = graphX(centroidX, widthPx) - atNewScale.graphX(centroidX, widthPx) - panX / newScale
        // Screen Y grows downward, so the pan is added rather than subtracted.
        val nextY = graphY(centroidY, heightPx) - atNewScale.graphY(centroidY, heightPx) + panY / newScale
        if (!nextX.isFinite() || !nextY.isFinite()) return this
        return GraphViewport(centerX = nextX, centerY = nextY, scale = newScale)
    }

    private fun isFinitePositive(v: Float): Boolean = v.isFinite() && v > 0f

    private fun areFinite(
        a: Float,
        b: Float,
    ): Boolean = a.isFinite() && b.isFinite()

    private fun arePositive(
        a: Float,
        b: Float,
    ): Boolean = a > 0f && b > 0f
}

/** Everything the keypad screen draws. */
data class CalculatorUiState(
    val input: String = "",
    val preview: String = "",
    val angleMode: AngleMode = AngleMode.RADIANS,
    val history: List<HistoryEntry> = emptyList(),
    /** Variables assigned by `name = expression` lines, name to formatted value; empty when none. */
    val variables: Map<String, String> = emptyMap(),
    /** Units compatible with the current result's dimension; empty when it's dimensionless. */
    val unitOptions: List<UnitDef> = emptyList(),
    /** The unit the result is currently shown in, chosen from [unitOptions]. */
    val selectedUnit: UnitDef? = null,
    /** Every category the unit picker can insert from. */
    val unitCategories: List<UnitCategory> = emptyList(),
    /** Whether the full scientific/advanced keypad is expanded; defaults to false (Simple Mode). */
    val scientificExpanded: Boolean = false,
)

/** Everything the graph screen draws. */
data class GraphUiState(
    val functions: List<GraphFunction> = emptyList(),
    val markers: List<GraphMarker> = emptyList(),
    val angleMode: AngleMode = AngleMode.RADIANS,
    val viewport: GraphViewport = GraphViewport(),
)

/**
 * Keypad callbacks. Every method has a no-op default so a preview can render the screen
 * without supplying behaviour — [Noop] is the whole implementation a preview needs.
 */
interface CalculatorActions {
    fun append(text: String) {}

    /** Insert an absolute date/datetime (epoch seconds) chosen from a picker. */
    fun insertInstant(epochSeconds: Long) {}

    fun clear() {}

    fun backspace() {}

    /**
     * Enter: submit the current line. A leading `<name>=<expr>` line assigns
     * the variable (and dependent lines re-evaluate); any other line is
     * evaluated as a plain expression. The literal `=` key only appends `=`
     * (via [append]) — it never submits.
     */
    fun evaluate() {}

    fun toggleAngleMode() {}

    /** Switch between Simple Mode (`false`) and Advanced/Scientific Mode (`true`). */
    fun setScientificExpanded(expanded: Boolean) {}

    /**
     * Insert just the variable [name] at the end of the input (the variable
     * dropup's only action): type/pick a name, then `=` + value + Enter to
     * assign it, or Enter alone to read its current value.
     */
    fun insertVariable(name: String) {}

    fun useHistory(entry: HistoryEntry) {}

    /** Load a history line's expression for editing; evaluating replaces that line in place. */
    fun editHistory(entry: HistoryEntry) {}

    /** Show the result in the compatible unit identified by [token]. */
    fun selectOutputUnit(token: String) {}

    /** No-op CalculatorActions for previews and tests. */
    companion object {
        val Noop: CalculatorActions = object : CalculatorActions {}
    }
}

/** Graph callbacks. Same no-op-default arrangement as [CalculatorActions]. */
interface GraphActions {
    fun toggleAngleMode() {}

    fun addFunction() {}

    fun updateFunction(
        id: Long,
        text: String,
    ) {}

    fun toggleFunction(id: Long) {}

    fun togglePolar(id: Long) {}

    fun removeFunction(id: Long) {}

    /** Report the canvas size so tap handling can convert pixels to graph units. */
    fun setViewSize(
        widthPx: Float,
        heightPx: Float,
    ) {}

    /** Pan/zoom result from a transform gesture. */
    fun setViewport(viewport: GraphViewport) {}

    /** Reveal or dismiss the notable point nearest [at], within [radius] graph units. */
    fun tapGraph(
        at: GraphPoint,
        radius: Double,
    ) {}

    /** No-op GraphActions for previews and tests. */
    companion object {
        val Noop: GraphActions = object : GraphActions {}
    }
}

/** Everything the unit-converter screen draws. */
data class UnitConverterUiState(
    val categories: List<UnitCategory> = emptyList(),
    val selectedCategoryIndex: Int = 0,
    val fromToken: String = "",
    val toToken: String = "",
    val inputText: String = "",
    val outputText: String = "",
    /** True while the live currency rates are being fetched (the Currency tab shows a spinner). */
    val currencyLoading: Boolean = false,
    /** Non-null when fetching currency rates failed; the Currency tab shows this with a retry. */
    val currencyError: String? = null,
    /** True once the selected category is the live Currency tab. */
    val isCurrencyCategory: Boolean = false,
    /** Epoch milliseconds when the active currency rates were last updated, or null when unavailable. */
    val currencyUpdatedMillis: Long? = null,
)

/** Unit-converter callbacks. Same no-op-default arrangement as [CalculatorActions]. */
interface UnitConverterActions {
    fun selectCategory(index: Int) {}

    fun setFrom(token: String) {}

    fun setTo(token: String) {}

    fun setConverterInput(text: String) {}

    fun swapUnits() {}

    /** Re-fetch live currency exchange rates after a failure. */
    fun retryCurrency() {}

    /** No-op UnitConverterActions for previews and tests. */
    companion object {
        val Noop: UnitConverterActions = object : UnitConverterActions {}
    }
}
