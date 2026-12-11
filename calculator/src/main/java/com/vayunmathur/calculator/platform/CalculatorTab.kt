package com.vayunmathur.calculator.platform

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import com.vayunmathur.calculator.domain.AngleMode
import com.vayunmathur.calculator.domain.Expression
import com.vayunmathur.calculator.domain.ExpressionError
import com.vayunmathur.calculator.domain.Quantity
import com.vayunmathur.calculator.domain.UnitDef
import com.vayunmathur.calculator.domain.UnitRegistry
import com.vayunmathur.calculator.domain.formatInstant
import com.vayunmathur.calculator.domain.formatQuantity
import com.vayunmathur.calculator.domain.formatResult

/**
 * The keypad tab: input, live preview, multi-line history, variables and output-unit selection.
 *
 * Extracted from [CalculatorViewModel] so the ViewModel stays under detekt's function cap;
 * the ViewModel delegates [CalculatorActions] to this and exposes [uiState].
 */
class CalculatorTab(
    private val savedStateHandle: SavedStateHandle? = null,
    initialAngleMode: AngleMode = AngleMode.RADIANS,
) {
    /** The trig mode evaluations use; synced from the ViewModel whenever it changes. */
    var angleMode: AngleMode = initialAngleMode

    var input by mutableStateOf("")
        private set

    /** Live-evaluated preview of [input]; empty when blank or invalid. Unit-aware. */
    var preview by mutableStateOf("")
        private set

    /** The last successfully computed value, exposed to expressions as `ans`. */
    var lastAnswer by mutableDoubleStateOf(0.0)
        private set

    /** Units the current result can be shown in; empty when the result is dimensionless. */
    var unitOptions by mutableStateOf<List<UnitDef>>(emptyList())
        private set

    /** The unit [preview] is currently rendered in. */
    var selectedUnit by mutableStateOf<UnitDef?>(null)
        private set

    /** The most recent parsed preview value, kept so switching output units is instant. */
    private var previewQuantity: Quantity? = null

    val history = mutableStateListOf<HistoryEntry>()

    /** Variables assigned by `name = expression` lines, by lowercase name. Kept across [clear]. */
    val variables = mutableStateMapOf<String, Quantity>()

    /** Newest-first history index loaded by [editHistory], replaced in place on [evaluate]. */
    private var editingIndex: Int? = null

    init {
        restoreFromSavedState()
    }

    /**
     * Snapshot of everything the keypad screen draws. Read during composition, so the
     * underlying `mutableStateOf` reads are tracked normally.
     */
    val uiState: CalculatorUiState
        get() =
            CalculatorUiState(
                input = input,
                preview = preview,
                angleMode = angleMode,
                history = history,
                variables = displayVariables(),
                unitOptions = unitOptions,
                selectedUnit = selectedUnit,
                unitCategories = UnitRegistry.categories,
            )

    /** Assigned variables as the screen shows them, with now-prohibited names dropped. */
    private fun displayVariables(): Map<String, String> =
        variables
            .filterKeys { Expression.isVariableNameAvailable(it) }
            .entries
            .sortedBy { it.key }
            .associate { (name, value) ->
                name to
                    formatQuantity(
                        value,
                        if (value.isDimensionless || value.instant) {
                            null
                        } else {
                            UnitRegistry.defaultUnitFor(value.dimension)
                        },
                    )
            }

    fun updateInput(value: String) {
        input = value
        savedStateHandle?.set(STATE_INPUT, value)
        recomputePreview()
    }

    fun append(text: String) = updateInput(input + text)

    fun insertInstant(epochSeconds: Long) = append("#$epochSeconds")

    fun backspace() {
        if (input.isNotEmpty()) updateInput(input.dropLast(1))
    }

    fun clear() {
        setEditingIndex(null)
        updateInput("")
    }

    /**
     * Enter: submit the current input as one line of the multi-line history.
     * Only a leading `<name>=<expr>` line assigns (see [assignmentTarget]);
     * every other line — including a bare variable name, which reads its
     * value — is evaluated as a plain expression. A plain new line is
     * appended; a line loaded by [editHistory] is replaced in place. Either
     * way every line is then re-evaluated in chronological order, so an
     * assignment (`a=5`) feeds the lines after it and editing an early line
     * updates the lines that depend on it. The result seeds the input in its
     * re-parsable token form, as before.
     */
    fun evaluate() {
        if (input.isBlank()) return
        val lines = history.reversed().map { it.expression }.toMutableList()
        val editPos = editingIndex?.let { history.size - 1 - it }?.takeIf { it in lines.indices }
        if (editPos != null) lines[editPos] = input else lines.add(input)
        val targetPos = editPos ?: lines.lastIndex

        val rebuilt = evaluateLines(lines, targetPos) ?: return
        rebuilt.targetUnit?.let { selectUnit(it) }
        history.clear()
        history.addAll(rebuilt.entries.reversed())
        variables.clear()
        variables.putAll(rebuilt.variables)
        lastAnswer = rebuilt.lastAnswer
        setEditingIndex(null)
        persistHistory(lines)
        // The token form re-parses, so the result can seed the next calculation.
        updateInput(rebuilt.entries[targetPos].resultToken)
    }

    private class EvaluatedLines(
        val entries: List<HistoryEntry>,
        val variables: Map<String, Quantity>,
        val lastAnswer: Double,
        val targetUnit: UnitDef?,
    )

    private fun evaluateLines(
        lines: List<String>,
        targetPos: Int,
        strictTarget: Boolean = true,
    ): EvaluatedLines? {
        val rebuiltVars = mutableMapOf<String, Quantity>()
        val entries = ArrayList<HistoryEntry>(lines.size)
        var ans = 0.0
        var targetUnit: UnitDef? = null
        for ((index, line) in lines.withIndex()) {
            val evaluated =
                evalHistoryLine(line, rebuiltVars, ans, ignoreProhibited = !strictTarget || index != targetPos)
                    ?: return null
            val (quantity, assignTo) = evaluated
            if (!quantity.baseValue.isFinite()) return null
            val unit = resolveLineUnit(quantity, isTarget = index == targetPos)
            if (index == targetPos && unit != null) targetUnit = unit
            entries.add(
                HistoryEntry(line, formatQuantity(quantity, unit), formatQuantity(quantity, unit, useToken = true)),
            )
            assignTo?.let { rebuiltVars[it] = quantity }
            // baseValue, not value: for an absolute temperature value is only the
            // degree-size, so `ans` after `212degF` was 117.77… instead of 373.15.
            ans = quantity.baseValue
        }
        return EvaluatedLines(entries, rebuiltVars, ans, targetUnit)
    }

    private fun evalHistoryLine(
        line: String,
        vars: Map<String, Quantity>,
        ans: Double,
        ignoreProhibited: Boolean,
    ): Pair<Quantity, String?>? =
        try {
            evalLine(line, vars, ans, ignoreProhibitedAssignment = ignoreProhibited)
        } catch (ignored: ExpressionError) {
            null
        }

    private fun resolveLineUnit(
        quantity: Quantity,
        isTarget: Boolean,
    ): UnitDef? {
        if (quantity.isDimensionless || quantity.instant) return null
        if (isTarget) {
            selectedUnit?.takeIf { it.dimension == quantity.dimension }?.let { return it }
        }
        return UnitRegistry.defaultUnitFor(quantity.dimension)
    }

    fun useHistory(entry: HistoryEntry) {
        setEditingIndex(null)
        updateInput(entry.resultToken)
    }

    /** Load a history line's expression into the input; [evaluate] replaces that line in place. */
    fun editHistory(entry: HistoryEntry) {
        val index = history.indexOf(entry)
        if (index < 0) return
        setEditingIndex(index)
        updateInput(entry.expression)
    }

    fun selectOutputUnit(token: String) {
        val unit = unitOptions.firstOrNull { it.token == token } ?: return
        selectUnit(unit)
        previewQuantity?.let { preview = formatQuantity(it, unit) }
    }

    /**
     * Insert just the variable [name] at the end of the input — the variable
     * dropup's only action (variable names are entered only this way).
     * Only the assignable single letters are accepted, so a reserved name
     * (`x`, `e`, `m`, `pi`, a function or a unit) can never be inserted this way.
     * Assignment itself is built with the literal `=` key and submitted with
     * Enter ([evaluate]); this method never assigns.
     */
    fun insertVariable(name: String) {
        // Variable names are lowercase-only: only an exact assignable
        // lowercase letter is inserted, never an uppercase spelling folded
        // to lowercase (an uppercase letter is a unit symbol).
        if (name !in Expression.assignableVariableNames) return
        append(name)
    }

    /** Re-derive [preview], [unitOptions] and [selectedUnit] from the current [input]. */
    fun refresh() = recomputePreview()

    /** The lowercase variable a `name = …` line assigns to, or null for a plain expression line. */
    private fun assignmentTarget(match: MatchResult?): String? {
        val name = match?.groupValues?.get(1) ?: return null
        if (!Expression.isVariableNameAvailable(name)) throw ExpressionError("Cannot assign to '$name'")
        return name
    }

    /** Evaluate one history line, returning its value and the variable it assigns to, if any. */
    private fun evalLine(
        text: String,
        vars: Map<String, Quantity>,
        ans: Double,
        ignoreProhibitedAssignment: Boolean = false,
    ): Pair<Quantity, String?> {
        val match = ASSIGNMENT_REGEX.matchEntire(text.trim())
        if (match != null && ignoreProhibitedAssignment) {
            val name = match.groupValues[1]
            // A single-letter assignment that cannot be a variable now
            // (a lowercase-prohibited letter, or any uppercase spelling)
            // is ignored on re-evaluation; multi-letter unavailable names
            // keep the honest rejection.
            if (name.length == 1 && !Expression.isVariableNameAvailable(name)) {
                val quantity =
                    Expression
                        .parse(match.groupValues[2], vars.keys)
                        .evalQuantity(angle = angleMode, ans = ans, variables = vars)
                return quantity to null
            }
        }
        val target = assignmentTarget(match)
        val body = if (target == null || match == null) text else match.groupValues[2]
        val quantity = Expression.parse(body, vars.keys).evalQuantity(angle = angleMode, ans = ans, variables = vars)
        return quantity to target
    }

    /** Re-derive [preview], [unitOptions] and [selectedUnit] from the current [input]. */
    private fun recomputePreview() {
        val quantity =
            try {
                if (input.isBlank()) {
                    null
                } else {
                    evalLine(input, variables, lastAnswer).first.takeIf { !it.value.isNaN() }
                }
            } catch (ignored: ExpressionError) {
                null
            }
        previewQuantity = quantity
        if (quantity == null || quantity.isDimensionless) {
            unitOptions = emptyList()
            selectUnit(null)
            preview = if (quantity == null) "" else formatResult(quantity.value)
        } else if (quantity.instant) {
            // A date/datetime has no unit chips; it renders as localized text.
            unitOptions = emptyList()
            selectUnit(null)
            preview = formatInstant(quantity.value)
        } else {
            val options = UnitRegistry.unitsFor(quantity.dimension)
            unitOptions = options
            if (selectedUnit !in options) selectUnit(UnitRegistry.defaultUnitFor(quantity.dimension))
            preview = formatQuantity(quantity, selectedUnit)
        }
    }

    private fun selectUnit(unit: UnitDef?) {
        selectedUnit = unit
        savedStateHandle?.set(STATE_SELECTED_UNIT, unit?.token.orEmpty())
    }

    private fun setEditingIndex(index: Int?) {
        editingIndex = index
        savedStateHandle?.set(STATE_EDITING_INDEX, index ?: NO_EDITING_INDEX)
    }

    private fun persistHistory(chronologicalLines: List<String>) {
        savedStateHandle?.set(STATE_HISTORY_LINES, ArrayList(chronologicalLines.takeLast(MAX_SAVED_HISTORY_LINES)))
    }

    private fun restoreFromSavedState() {
        val state = savedStateHandle ?: return
        val savedUnitToken = state.get<String>(STATE_SELECTED_UNIT).orEmpty()
        if (savedUnitToken.isNotEmpty()) {
            selectedUnit = UnitRegistry.parseTokens[savedUnitToken]
        }
        val savedLines = state.get<ArrayList<String>>(STATE_HISTORY_LINES).orEmpty()
        if (savedLines.isNotEmpty()) {
            val rebuilt = evaluateLines(savedLines, savedLines.lastIndex, strictTarget = false)
            if (rebuilt != null) {
                history.addAll(rebuilt.entries.reversed())
                variables.putAll(rebuilt.variables)
                lastAnswer = rebuilt.lastAnswer
            }
        }
        val savedEdit = state.get<Int>(STATE_EDITING_INDEX) ?: NO_EDITING_INDEX
        if (savedEdit in history.indices) editingIndex = savedEdit
        val savedInput = state.get<String>(STATE_INPUT).orEmpty()
        if (savedInput.isNotEmpty()) {
            input = savedInput
            recomputePreview()
        }
    }

    /** Saved-state keys and history retention bound for process-death survival. */
    companion object {
        private const val STATE_INPUT = "calc_input"
        private const val STATE_HISTORY_LINES = "calc_history_lines"
        private const val STATE_EDITING_INDEX = "calc_editing_index"
        private const val STATE_SELECTED_UNIT = "calc_selected_unit"
        private const val NO_EDITING_INDEX = -1
        private const val MAX_SAVED_HISTORY_LINES = 200
    }
}

/** A `name = expression` assignment line, the only use of `=` (expressions have no comparison). */
private val ASSIGNMENT_REGEX = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.+)""")

/** Adapts [CalculatorTab] to the [CalculatorActions] interface for ViewModel delegation. */
internal fun calculatorActionAdapter(tab: CalculatorTab): CalculatorActions =
    object : CalculatorActions {
        override fun append(text: String) = tab.append(text)

        override fun insertInstant(epochSeconds: Long) = tab.insertInstant(epochSeconds)

        override fun clear() = tab.clear()

        override fun backspace() = tab.backspace()

        override fun evaluate() = tab.evaluate()

        override fun insertVariable(name: String) = tab.insertVariable(name)

        override fun useHistory(entry: HistoryEntry) = tab.useHistory(entry)

        override fun editHistory(entry: HistoryEntry) = tab.editHistory(entry)

        override fun selectOutputUnit(token: String) = tab.selectOutputUnit(token)
    }
