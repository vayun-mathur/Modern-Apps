package com.vayunmathur.recipes.domain

/**
 * Formats a recipe's scaled ingredients as a clean plain-text grocery checklist ready to share
 * via `ACTION_SEND` into `:todo` or any notes/list app.
 */
object GroceryFormatter {
    /** Builds a Markdown-style checklist headed by the recipe title and serving count. */
    fun formatChecklist(
        title: String,
        servings: Double,
        scaledIngredients: List<String>,
    ): String {
        val servingsText = IngredientScaler.formatQuantity(servings)
        return buildString {
            append("Groceries — ")
            append(title.trim())
            append(" (")
            append(servingsText)
            append(if (servingsText == "1") " serving)" else " servings)")
            for (ingredient in scaledIngredients) {
                val cleaned = ingredient.trim()
                if (cleaned.isNotEmpty()) {
                    append("\n- [ ] ")
                    append(cleaned)
                }
            }
        }
    }
}
