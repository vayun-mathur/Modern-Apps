package com.vayunmathur.library.intents.todo

import android.content.Intent

/**
 * Cross-app intent contract for adding grocery items straight into `:todo`'s Grocery smart view.
 *
 * Callers (such as `:recipes`) build a package-addressed [Intent] via [buildIntent] carrying a
 * bounded list of grocery line items and an optional source label (for example, a week range or
 * recipe title). `:todo` validates every incoming intent via [parseIntent] before inserting tasks
 * tagged for its Grocery view.
 */
object AddGroceryItemsContract {
    /** Package name of the `:todo` app that receives [ACTION_ADD_GROCERY_ITEMS]. */
    const val TODO_PACKAGE = "com.vayunmathur.todo"

    /** Package-addressed action handled by `:todo`'s `MainActivity`. */
    const val ACTION_ADD_GROCERY_ITEMS = "com.vayunmathur.todo.action.ADD_GROCERY_ITEMS"

    /** Non-empty list of grocery item strings (`ArrayList<String>`), capped at [MAX_ITEMS]. */
    const val EXTRA_ITEMS = "com.vayunmathur.todo.extra.GROCERY_ITEMS"

    /** Optional short label identifying the source (e.g. `"Weekly Meal Plan"`). */
    const val EXTRA_SOURCE_LABEL = "com.vayunmathur.todo.extra.SOURCE_LABEL"

    /** Maximum number of grocery items accepted in a single handoff. */
    const val MAX_ITEMS = 200

    /** Maximum character length of each grocery item line. */
    const val MAX_ITEM_LENGTH = 200

    /** Maximum character length of [EXTRA_SOURCE_LABEL]. */
    const val MAX_SOURCE_LABEL_LENGTH = 120

    /** Validated grocery handoff payload. */
    data class Payload(
        val items: List<String>,
        val sourceLabel: String = "",
    )

    /**
     * Builds a package-addressed [Intent] targeting `:todo` for [payload], returning `null`
     * if [payload] contains no valid non-blank items after sanitisation.
     */
    fun buildIntent(payload: Payload): Intent? {
        val cleaned = sanitizeItems(payload.items)
        if (cleaned.isEmpty()) return null
        val label = sanitizeSourceLabel(payload.sourceLabel)
        return Intent(ACTION_ADD_GROCERY_ITEMS).apply {
            setPackage(TODO_PACKAGE)
            putStringArrayListExtra(EXTRA_ITEMS, ArrayList(cleaned))
            if (label.isNotEmpty()) {
                putExtra(EXTRA_SOURCE_LABEL, label)
            }
        }
    }

    /**
     * Validates an incoming [ACTION_ADD_GROCERY_ITEMS] intent and returns a sanitised [Payload],
     * or `null` if the action does not match or no valid items are present.
     */
    fun parseIntent(intent: Intent?): Payload? {
        if (intent == null || intent.action != ACTION_ADD_GROCERY_ITEMS) return null
        val rawItems =
            intent.getStringArrayListExtra(EXTRA_ITEMS)
                ?: intent.getStringArrayExtra(EXTRA_ITEMS)?.toList()
                ?: return null
        val cleaned = sanitizeItems(rawItems)
        if (cleaned.isEmpty()) return null
        val label = sanitizeSourceLabel(intent.getStringExtra(EXTRA_SOURCE_LABEL))
        return Payload(items = cleaned, sourceLabel = label)
    }

    private fun sanitizeItems(rawItems: List<String?>): List<String> {
        val result = ArrayList<String>(minOf(rawItems.size, MAX_ITEMS))
        val seen = HashSet<String>()
        for (raw in rawItems) {
            if (result.size >= MAX_ITEMS) break
            val item = sanitizeLine(raw, MAX_ITEM_LENGTH) ?: continue
            if (seen.add(item.lowercase())) {
                result += item
            }
        }
        return result
    }

    private fun sanitizeSourceLabel(raw: String?): String =
        sanitizeLine(raw, MAX_SOURCE_LABEL_LENGTH).orEmpty()

    private fun sanitizeLine(
        raw: String?,
        maxLength: Int,
    ): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isISOControl() }) return null
        return trimmed.take(maxLength)
    }
}
