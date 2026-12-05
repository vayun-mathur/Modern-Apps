package com.vayunmathur.library.wearlink

/**
 * Pure watch navigation back stack: [navigate] pushes a new route, or
 * pops back to it when it is already in the stack (so an explicit
 * "go home/list" navigation unwinds instead of duplicating the root).
 * [pop] removes one level; it returns false at the root, where the
 * host should let the system finish the activity.
 */
class WearBackStack<T>(initial: T) {
    private val stack = mutableListOf(initial)

    val current: T get() = stack.last()
    val depth: Int get() = stack.size
    val entries: List<T> get() = stack.toList()

    fun navigate(route: T) {
        val existing = stack.indexOf(route)
        if (existing >= 0) {
            while (stack.size > existing + 1) stack.removeAt(stack.lastIndex)
        } else {
            stack.add(route)
        }
    }

    /** Pop one level. False at the root: caller exits the app. */
    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }
}
