package com.vayunmathur.setupwizard.platform

import com.vayunmathur.setupwizard.Route

/**
 * The order of the steps.
 *
 * Two orders, not one with skips in it, because the difference is not a matter of degree: a
 * secondary user is setting up a profile on a device that is already provisioned, so the
 * network, the clock, the updater channel and the navigation mode are all settled and not
 * theirs to change. What remains is the handful of things that are per user.
 *
 * [Route.OemUnlock] is deliberately absent from both: it is a diversion off the welcome step,
 * not a step, and continuing from it resumes at whatever follows [Route.Welcome].
 */
object SetupFlow {

    private val primaryUserSteps = listOf(
        Route.Welcome,
        Route.Wifi,
        Route.Location,
        Route.Security,
        Route.Migration,
        Route.Gestures,
        Route.Finish,
    )

    private val secondaryUserSteps = listOf(
        Route.Welcome,
        Route.Location,
        Route.Security,
        Route.Migration,
        Route.Finish,
    )

    fun steps(isPrimaryUser: Boolean): List<Route> =
        if (isPrimaryUser) primaryUserSteps else secondaryUserSteps

    /**
     * The step after [current], or null when [current] is the last one.
     *
     * Null rather than an exception on the final step: the original threw, but the only caller
     * that could reach it is the finish step, which does not ask.
     */
    fun next(isPrimaryUser: Boolean, current: Route): Route? {
        val steps = steps(isPrimaryUser)
        val index = steps.indexOf(current)
        if (index < 0) return null
        return steps.getOrNull(index + 1)
    }

    // ---- persisted progress ---------------------------------------------------------------

    /** Stable wire names for the persisted back stack; route identity, not UI text. */
    private val routeNames = mapOf(
        Route.Welcome to "welcome",
        Route.OemUnlock to "oem-unlock",
        Route.Wifi to "wifi",
        Route.Location to "location",
        Route.Security to "security",
        Route.Migration to "migration",
        Route.Gestures to "gestures",
        Route.Finish to "finish",
        Route.LanguagePickerDialog to "language-picker",
    )

    fun encodeStack(stack: List<Route>): String =
        stack.joinToString(",") { routeNames.getValue(it) }

    /**
     * Rebuilds a persisted back stack for [isPrimaryUser], or just [Route.Welcome] when
     * there is nothing usable to resume from.
     *
     * Strict on purpose: the stack must start at Welcome, contain no route twice, and
     * move only forwards through this user's steps ([Route.OemUnlock] may sit directly
     * after Welcome, as in the live flow). Anything else — a value written for the other
     * user kind, a truncated write, an unknown name — is dropped at the first offending
     * entry, and a stack that does not start at Welcome is discarded whole, so a stale or
     * corrupt value can never drop the user into the middle of a flow they did not walk.
     */
    fun decodeStack(isPrimaryUser: Boolean, encoded: String?): List<Route> {
        val fallback = listOf(Route.Welcome)
        if (encoded.isNullOrBlank()) return fallback
        val byName = routeNames.entries.associate { (route, name) -> name to route }
        val parsed = encoded.split(",").map { byName[it.trim()] }
        if (parsed.firstOrNull() != Route.Welcome) return fallback
        val steps = steps(isPrimaryUser)
        val restored = mutableListOf<Route>()
        var lastIndex = -1
        for (route in parsed) {
            if (route == null) break
            // The language picker is a transient dialog over Welcome, not a
            // step: a stack persisted while it was open resumes at Welcome.
            if (route == Route.LanguagePickerDialog) break
            if (route == Route.OemUnlock) {
                // The diversion only ever sits directly after Welcome, and only the
                // device owner is ever diverted to it.
                if (!isPrimaryUser || restored != listOf(Route.Welcome)) break
                restored += route
                continue
            }
            val index = steps.indexOf(route)
            if (index <= lastIndex) break
            restored += route
            lastIndex = index
        }
        return restored.ifEmpty { fallback }
    }
}
