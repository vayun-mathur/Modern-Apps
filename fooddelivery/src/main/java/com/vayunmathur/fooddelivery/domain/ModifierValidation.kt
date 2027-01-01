package com.vayunmathur.fooddelivery.domain

/** Pure modifier-selection validation and line-total pricing rules shared by UI and intents. */
object ModifierValidation {
    /** Constraint summary for a single modifier group. */
    data class GroupRule(
        val id: String,
        val required: Boolean,
        val minSelections: Int,
        val maxSelections: Int,
        val optionIds: Set<String>,
    )

    /** Outcome of validating a caller's selected option IDs against [GroupRule]s. */
    enum class SelectionError {
        NONE,
        UNKNOWN_OPTION,
        REQUIRED_MISSING,
        OUT_OF_RANGE,
    }

    /** Returns true when every group satisfies its required/min/max selection bounds. */
    fun areGroupSelectionsValid(
        rules: List<GroupRule>,
        selectedByGroup: Map<String, Set<String>>,
    ): Boolean =
        rules.all { rule ->
            val count = selectedByGroup[rule.id]?.size ?: 0
            val effectiveMin = effectiveMin(rule)
            val meetsMin = if (rule.required) count >= effectiveMin else count == 0 || count >= effectiveMin
            val meetsMax = rule.maxSelections <= 0 || count <= rule.maxSelections
            meetsMin && meetsMax
        }

    /** Validates flat option IDs (e.g. from an assistant intent) against [rules]. */
    fun validateFlatSelection(
        rules: List<GroupRule>,
        selectedOptionIds: List<String>,
    ): SelectionError {
        val allKnown = rules.flatMapTo(mutableSetOf()) { it.optionIds }
        if (selectedOptionIds.any { it !in allKnown }) return SelectionError.UNKNOWN_OPTION
        for (rule in rules) {
            val chosen = selectedOptionIds.count { it in rule.optionIds }
            val effectiveMin = effectiveMin(rule)
            val belowMin = if (rule.required) chosen < effectiveMin else chosen > 0 && chosen < effectiveMin
            if (belowMin) {
                return if (rule.required) SelectionError.REQUIRED_MISSING else SelectionError.OUT_OF_RANGE
            }
            if (rule.maxSelections > 0 && chosen > rule.maxSelections) {
                return SelectionError.OUT_OF_RANGE
            }
        }
        return SelectionError.NONE
    }

    /** Computes integer minor-unit line total: `(basePriceCents + sum(priceCents * qty)) * lineQuantity`. */
    fun lineTotalCents(
        basePriceCents: Long,
        modifierTotalsCents: List<Long>,
        lineQuantity: Int,
    ): Long = (basePriceCents + modifierTotalsCents.sum()) * lineQuantity.toLong()

    private fun effectiveMin(rule: GroupRule): Int =
        if (rule.required) maxOf(rule.minSelections, 1) else rule.minSelections.coerceAtLeast(0)
}
