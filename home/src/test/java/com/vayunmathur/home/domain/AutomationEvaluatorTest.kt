package com.vayunmathur.home.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Arrive/leave transitions: debounce, mesh roam, and per-rule cooldown. Fixed clock values only. */
class AutomationEvaluatorTest {
    private val home = listOf(HomeNetwork(ssid = "Casa"), HomeNetwork(ssid = "Casa-EXT"))
    private val arriveRule =
        AutomationRule(
            id = "r1",
            name = "Lights",
            trigger = AutomationTrigger.ARRIVE_HOME,
            actionKind = AutomationActionKind.NOTIFICATION,
        )
    private val leaveRule =
        AutomationRule(
            id = "r2",
            name = "Off",
            trigger = AutomationTrigger.LEAVE_HOME,
            actionKind = AutomationActionKind.NOTIFICATION,
        )
    private val rules = listOf(arriveRule, leaveRule)

    private fun atHome(ssid: String = "Casa") = WifiObservation.Connected(ssid, null)

    @Test
    fun arriveFiresOnFirstHomeConnection() {
        val ev = AutomationEvaluator()
        val event = ev.onObservation(atHome(), home, rules, nowMs = 1_000L)
        assertEquals(AutomationTrigger.ARRIVE_HOME, event?.trigger)
        assertEquals(listOf("r1"), event?.rules?.map { it.id })
    }

    @Test
    fun briefDropoutDoesNotFireLeave() {
        val ev = AutomationEvaluator()
        ev.onObservation(atHome(), home, rules, nowMs = 0L)
        assertNull(ev.onObservation(WifiObservation.Disconnected, home, rules, nowMs = 30_000L))
        // Back home inside the debounce window: no leave, no second arrive.
        assertNull(ev.onObservation(atHome(), home, rules, nowMs = 60_000L))
    }

    @Test
    fun leaveFiresAfterDebounce() {
        val ev = AutomationEvaluator()
        ev.onObservation(atHome(), home, rules, nowMs = 0L)
        ev.onObservation(WifiObservation.Disconnected, home, rules, nowMs = 10_000L)
        val event = ev.onDebounceElapsed(rules, nowMs = 10_000L + AutomationEvaluator.LEAVE_DEBOUNCE_MS)
        assertEquals(AutomationTrigger.LEAVE_HOME, event?.trigger)
    }

    @Test
    fun roamBetweenHomeNetworksIsNotATransition() {
        val ev = AutomationEvaluator()
        ev.onObservation(atHome("Casa"), home, rules, nowMs = 0L)
        assertNull(ev.onObservation(atHome("Casa-EXT"), home, rules, nowMs = 5_000L))
    }

    @Test
    fun connectingToOtherWifiCountsAsAway() {
        val ev = AutomationEvaluator()
        ev.onObservation(atHome(), home, rules, nowMs = 0L)
        ev.onObservation(WifiObservation.Connected("Work", null), home, rules, nowMs = 1_000L)
        val event = ev.onDebounceElapsed(rules, nowMs = 1_000L + AutomationEvaluator.LEAVE_DEBOUNCE_MS)
        assertEquals(AutomationTrigger.LEAVE_HOME, event?.trigger)
    }

    @Test
    fun cooldownBlocksImmediateRefire() {
        val ev = AutomationEvaluator()
        ev.onObservation(atHome(), home, rules, nowMs = 0L)
        ev.onObservation(WifiObservation.Disconnected, home, rules, nowMs = 1_000L)
        ev.onDebounceElapsed(rules, nowMs = 1_000L + AutomationEvaluator.LEAVE_DEBOUNCE_MS)
        // Arrive again within the arrive rule's cooldown: suppressed.
        assertNull(ev.onObservation(atHome(), home, rules, nowMs = 200_000L))
    }
}
