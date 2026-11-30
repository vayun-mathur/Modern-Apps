package com.vayunmathur.setupwizard.platform

import com.vayunmathur.setupwizard.Route
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetupFlowTest {

    @Test
    fun `owner walks every step in order`() {
        assertEquals(
            listOf(
                Route.Welcome,
                Route.Wifi,
                Route.Location,
                Route.Security,
                Route.Migration,
                Route.Gestures,
                Route.Finish,
            ),
            SetupFlow.steps(isPrimaryUser = true),
        )
    }

    /**
     * A secondary user is setting up a profile on a device that is already provisioned, so the
     * network and the navigation mode are not theirs to change.
     */
    @Test
    fun `secondary user is not offered device-wide steps`() {
        val steps = SetupFlow.steps(isPrimaryUser = false)
        listOf(Route.Wifi, Route.Gestures)
            .forEach { assertTrue(it !in steps, "$it should not be offered to a secondary user") }
    }

    @Test
    fun `both flows start at welcome and end at finish`() {
        listOf(true, false).forEach { primary ->
            val steps = SetupFlow.steps(primary)
            assertEquals(Route.Welcome, steps.first())
            assertEquals(Route.Finish, steps.last())
        }
    }

    @Test
    fun `next walks the whole flow exactly once`() {
        listOf(true, false).forEach { primary ->
            val expected = SetupFlow.steps(primary)
            val walked = generateSequence(Route.Welcome as Route) { SetupFlow.next(primary, it) }
            assertEquals(expected, walked.toList())
        }
    }

    @Test
    fun `there is nothing after the last step`() {
        assertNull(SetupFlow.next(isPrimaryUser = true, current = Route.Finish))
    }

    /**
     * The bootloader warning is a diversion off the welcome step, not a step, so it has no
     * successor of its own - Navigation resumes from Welcome instead.
     */
    @Test
    fun `the bootloader warning is not part of either flow`() {
        listOf(true, false).forEach { primary ->
            assertTrue(Route.OemUnlock !in SetupFlow.steps(primary))
            assertNull(SetupFlow.next(primary, Route.OemUnlock))
        }
    }

    // ---- persisted progress (process-death resume) --------------------------------------

    @Test
    fun `persisted stacks round trip for both flows`() {
        // Stacks as the live flow actually leaves them: handed-off steps are replaced,
        // so Location can sit directly after Welcome and Gestures directly after Location.
        val primary = listOf(Route.Welcome, Route.Location, Route.Migration, Route.Gestures, Route.Finish)
        assertEquals(primary, SetupFlow.decodeStack(true, SetupFlow.encodeStack(primary)))
        val secondary = listOf(Route.Welcome, Route.Location, Route.Security)
        assertEquals(secondary, SetupFlow.decodeStack(false, SetupFlow.encodeStack(secondary)))
        val diverted = listOf(Route.Welcome, Route.OemUnlock, Route.Wifi)
        assertEquals(diverted, SetupFlow.decodeStack(true, SetupFlow.encodeStack(diverted)))
    }

    @Test
    fun `missing or unusable persisted progress restarts at welcome`() {
        assertEquals(listOf(Route.Welcome), SetupFlow.decodeStack(true, null))
        assertEquals(listOf(Route.Welcome), SetupFlow.decodeStack(true, ""))
        assertEquals(listOf(Route.Welcome), SetupFlow.decodeStack(true, "garbage"))
        // A stack that does not start at Welcome is discarded whole: resume can
        // continue a walked flow, never jump into the middle of one.
        assertEquals(listOf(Route.Welcome), SetupFlow.decodeStack(true, "location,security"))
        assertEquals(listOf(Route.Welcome), SetupFlow.decodeStack(true, "finish"))
    }

    @Test
    fun `persisted progress for the other user kind is truncated at the first foreign step`() {
        // Wi-Fi and Gestures are owner-only; a secondary user resuming a stack that
        // names them falls back to the longest valid prefix instead of showing them.
        assertEquals(
            listOf(Route.Welcome),
            SetupFlow.decodeStack(false, "welcome,wifi,location"),
        )
        assertEquals(
            listOf(Route.Welcome, Route.Location),
            SetupFlow.decodeStack(false, "welcome,location,gestures,finish"),
        )
        assertEquals(
            listOf(Route.Welcome),
            SetupFlow.decodeStack(false, "welcome,oem-unlock,location"),
        )
    }

    @Test
    fun `persisted progress cannot repeat or revisit a step`() {
        assertEquals(
            listOf(Route.Welcome, Route.Location),
            SetupFlow.decodeStack(true, "welcome,location,location,security"),
        )
        assertEquals(
            listOf(Route.Welcome, Route.Location),
            SetupFlow.decodeStack(true, "welcome,location,welcome,finish"),
        )
    }
}
