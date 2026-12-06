package com.vayunmathur.library.util

/**
 * Ordered sibling routes: peers under one parent (recipes/ingredients,
 * logging leaderboards, search kinds). Members are real [NavKey]
 * destinations, not pages inside one screen, so each has its own entry,
 * saved state, deep link and screenshot. Switching between them is a
 * sibling switch, never a push: the back stack keeps exactly one member
 * on top of the group's parent, so Back returns to that parent however
 * many sibling switches happened first.
 */

/** The sibling [offset] steps from [current] in [siblings], or null at an end / when absent. */
fun <T : NavKey> siblingRouteAt(siblings: List<T>, current: T, offset: Int): T? {
    val index = siblings.indexOf(current)
    if (index < 0) return null
    return siblings.getOrNull(index + offset)
}

/**
 * Switch the top of this stack to [target], a member of [siblings],
 * without growing the stack. When the top is a sibling it is replaced;
 * when a sibling sits under pushed destinations (a detail opened over a
 * sibling) the stack pops back to it and replaces it; when no sibling is
 * present the target is pushed (the caller is entering the group).
 * Returns true when the top actually changed.
 */
fun <T : NavKey> NavBackStack<T>.navigateToSibling(siblings: List<T>, target: T): Boolean {
    require(target in siblings) { "target is not a member of the sibling group" }
    if (backStack.lastOrNull() == target) return false
    val siblingIndex = backStack.indexOfLast { it in siblings }
    when {
        siblingIndex < 0 -> add(target)
        siblingIndex == backStack.lastIndex -> setLast(target)
        else -> {
            while (backStack.size > siblingIndex + 1) pop()
            setLast(target)
        }
    }
    return true
}

/**
 * [navigateToSibling] by [offset] (+1 = next sibling, -1 = previous)
 * from the current top. Returns the new top, or null when there is no
 * adjacent sibling (swipe past either end does nothing) or the top is
 * not a member of the group (a pushed detail owns its own gestures).
 */
fun <T : NavKey> NavBackStack<T>.navigateToSiblingOffset(siblings: List<T>, offset: Int): T? {
    val current = backStack.lastOrNull() ?: return null
    val target = siblingRouteAt(siblings, current, offset) ?: return null
    return if (navigateToSibling(siblings, target)) target else null
}

/**
 * Resolve a legacy/deep-link selector (an index a caller stored before
 * the group became routes, e.g. `Route.Logging(tab)`) to its sibling,
 * clamped to the group. The resolved route is the destination to put on
 * the stack; the selector itself never needs to stay on the stack.
 */
fun <T : NavKey> siblingRouteForIndex(siblings: List<T>, index: Int): T =
    siblings[index.coerceIn(0, siblings.lastIndex)]
