package com.vayunmathur.watch.service

import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConduitSyncSchedulerTest {
    @Test
    fun `shouldRunPeriodicSync only returns true when connected`() {
        assertTrue(shouldRunPeriodicSync(ConduitProtocol.STATUS_CONNECTED))
        assertFalse(shouldRunPeriodicSync(ConduitProtocol.STATUS_STOPPED))
        assertFalse(shouldRunPeriodicSync(ConduitProtocol.STATUS_CONNECTING))
        assertFalse(shouldRunPeriodicSync(ConduitProtocol.STATUS_PERMISSION_MISSING))
        assertFalse(shouldRunPeriodicSync(ConduitProtocol.STATUS_BLUETOOTH_OFF))
        assertFalse(shouldRunPeriodicSync(ConduitProtocol.STATUS_FAILED))
    }

    @Test
    fun `planner skips sender package and avoids redundant registry writes`() {
        val planner = ConduitSyncPlanner(debounceAfterDispatchAllMs = 30_000L)
        val first =
            ConduitSnapshot(
                linkState = ConduitProtocol.STATUS_CONNECTING,
                registeredApps = setOf("mediacontrols", "watchfaces", "notes"),
                registeredPackages =
                    mapOf(
                        "mediacontrols" to ConduitSync.SENDER_PACKAGE,
                        "watchfaces" to ConduitSync.SENDER_PACKAGE,
                        "notes" to "com.vayunmathur.notes",
                    ),
            )
        val plan1 = planner.onSnapshot(first, nowMs = 1_000L)
        assertEquals(mapOf("notes" to "com.vayunmathur.notes"), plan1.packagesToRecord)
        assertFalse(plan1.dispatchAll)
        assertTrue(plan1.dispatchApps.isEmpty())

        // Repeated snapshot with unchanged packages (e.g. 4 Hz traffic counter ticks) writes nothing.
        val plan2 = planner.onSnapshot(first.copy(cachedDataItems = 5), nowMs = 1_250L)
        assertTrue(plan2.packagesToRecord.isEmpty())
        assertFalse(plan2.dispatchAll)
        assertTrue(plan2.dispatchApps.isEmpty())
    }

    @Test
    fun `planner suppresses cold connect duplicate sync storm and resumes after debounce`() {
        val planner = ConduitSyncPlanner(debounceAfterDispatchAllMs = 30_000L)

        // Transition to connected triggers dispatchAll once.
        val connectPlan =
            planner.onSnapshot(
                ConduitSnapshot(
                    linkState = ConduitProtocol.STATUS_CONNECTED,
                    registeredApps = setOf("mediacontrols"),
                    registeredPackages = mapOf("mediacontrols" to ConduitSync.SENDER_PACKAGE),
                ),
                nowMs = 10_000L,
            )
        assertTrue(connectPlan.dispatchAll)
        assertTrue(connectPlan.dispatchApps.isEmpty())

        // Woken apps registering right after dispatchAll are recorded but NOT re-triggered.
        val stormPlan =
            planner.onSnapshot(
                ConduitSnapshot(
                    linkState = ConduitProtocol.STATUS_CONNECTED,
                    registeredApps = setOf("mediacontrols", "notes", "clock"),
                    registeredPackages =
                        mapOf(
                            "mediacontrols" to ConduitSync.SENDER_PACKAGE,
                            "notes" to "com.vayunmathur.notes",
                            "clock" to "com.vayunmathur.clock",
                        ),
                ),
                nowMs = 11_000L,
            )
        assertFalse(stormPlan.dispatchAll)
        assertTrue(stormPlan.dispatchApps.isEmpty())
        assertEquals(
            mapOf("notes" to "com.vayunmathur.notes", "clock" to "com.vayunmathur.clock"),
            stormPlan.packagesToRecord,
        )

        // After debounce expires, a newly registering external app is triggered, but self bridges are skipped.
        val latePlan =
            planner.onSnapshot(
                ConduitSnapshot(
                    linkState = ConduitProtocol.STATUS_CONNECTED,
                    registeredApps = setOf("mediacontrols", "watchfaces", "notes", "clock", "todo"),
                    registeredPackages =
                        mapOf(
                            "mediacontrols" to ConduitSync.SENDER_PACKAGE,
                            "watchfaces" to ConduitSync.SENDER_PACKAGE,
                            "notes" to "com.vayunmathur.notes",
                            "clock" to "com.vayunmathur.clock",
                            "todo" to "com.vayunmathur.todo",
                        ),
                ),
                nowMs = 45_000L,
            )
        assertFalse(latePlan.dispatchAll)
        assertEquals(listOf("todo" to "com.vayunmathur.todo"), latePlan.dispatchApps)
        assertEquals(mapOf("todo" to "com.vayunmathur.todo"), latePlan.packagesToRecord)
    }

    @Test
    fun `planner dispatches again on reconnect after disconnect`() {
        val planner = ConduitSyncPlanner(debounceAfterDispatchAllMs = 30_000L)
        assertTrue(
            planner
                .onSnapshot(
                    ConduitSnapshot(linkState = ConduitProtocol.STATUS_CONNECTED),
                    nowMs = 1_000L,
                ).dispatchAll,
        )
        assertFalse(
            planner
                .onSnapshot(
                    ConduitSnapshot(linkState = ConduitProtocol.STATUS_CONNECTING),
                    nowMs = 2_000L,
                ).dispatchAll,
        )
        assertTrue(
            planner
                .onSnapshot(
                    ConduitSnapshot(linkState = ConduitProtocol.STATUS_CONNECTED),
                    nowMs = 3_000L,
                ).dispatchAll,
        )
    }
}
