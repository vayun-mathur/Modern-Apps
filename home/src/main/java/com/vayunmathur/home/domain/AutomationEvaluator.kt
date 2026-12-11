package com.vayunmathur.home.domain

/** A home/away transition the evaluator decided is real. */
data class AutomationTriggerEvent(
    val trigger: AutomationTrigger,
    val atMs: Long,
    val rules: List<AutomationRule>,
)

/**
 * Pure arrive/leave state machine over [WifiObservation] samples.
 *
 * Arrive fires as soon as a home network is seen. Leave is debounced: the
 * phone must stay off home Wi-Fi for [LEAVE_DEBOUNCE_MS] first, so a brief
 * dropout or a roam between access points does not fire it. Each rule then
 * has its own cooldown, so a flapping connection cannot re-fire a rule that
 * only just ran. Roaming between two designated home networks is not a
 * transition at all.
 */
class AutomationEvaluator(
    private val leaveDebounceMs: Long = LEAVE_DEBOUNCE_MS,
) {
    private enum class Presence { UNKNOWN, HOME, AWAY }

    private var presence: Presence = Presence.UNKNOWN
    private var awaySinceMs: Long? = null
    private val lastFiredAtMs = HashMap<String, Long>()

    /** Feeds one sample; returns the trigger to run, if this sample completes one. */
    fun onObservation(
        observation: WifiObservation,
        homeNetworks: List<HomeNetwork>,
        rules: List<AutomationRule>,
        nowMs: Long,
    ): AutomationTriggerEvent? {
        val atHome =
            when (observation) {
                is WifiObservation.Connected ->
                    when (HomeNetworkMatcher.match(observation, homeNetworks)) {
                        HomeMatch.HOME -> true
                        HomeMatch.NOT_HOME -> false
                        // Unreadable identity: hold the last known presence.
                        HomeMatch.UNKNOWN -> return null
                    }
                WifiObservation.Disconnected -> false
            }
        if (atHome) {
            awaySinceMs = null
            if (presence == Presence.HOME) return null
            presence = Presence.HOME
            return event(AutomationTrigger.ARRIVE_HOME, rules, nowMs)
        }
        if (presence == Presence.AWAY) return null
        val since = awaySinceMs ?: nowMs.also { awaySinceMs = it }
        if (nowMs - since < leaveDebounceMs) return null
        presence = Presence.AWAY
        awaySinceMs = null
        return event(AutomationTrigger.LEAVE_HOME, rules, nowMs)
    }

    /** Re-arms the leave debounce; called on a timer after going away-pending. */
    fun onDebounceElapsed(
        rules: List<AutomationRule>,
        nowMs: Long,
    ): AutomationTriggerEvent? {
        if (presence == Presence.AWAY) return null
        val since = awaySinceMs ?: return null
        if (nowMs - since < leaveDebounceMs) return null
        presence = Presence.AWAY
        awaySinceMs = null
        return event(AutomationTrigger.LEAVE_HOME, rules, nowMs)
    }

    /** True while a leave is waiting out its debounce. */
    fun isLeavePending(): Boolean = awaySinceMs != null

    private fun event(
        trigger: AutomationTrigger,
        rules: List<AutomationRule>,
        nowMs: Long,
    ): AutomationTriggerEvent? {
        val due =
            rules.filter { rule ->
                if (!rule.enabled || rule.trigger != trigger) return@filter false
                val last = lastFiredAtMs[rule.id] ?: return@filter true
                nowMs - last >= rule.cooldownMs
            }
        if (due.isEmpty()) return null
        due.forEach { lastFiredAtMs[it.id] = nowMs }
        return AutomationTriggerEvent(trigger, nowMs, due)
    }

    /** Default debounce timing constants. */
    companion object {
        /** How long the phone must stay off home Wi-Fi before Leave fires. */
        const val LEAVE_DEBOUNCE_MS: Long = 2 * 60_000L
    }
}
