package com.vayunmathur.launcher.ui

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WearWatchFaceClockTest {

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun `ambient mode emits immediately without delaying`() = runTest {
        val owner = FakeLifecycleOwner()
        owner.registry.currentState = Lifecycle.State.STARTED
        var now = 1_796_583_762_000L
        val emitted = mutableListOf<Long>()

        collectWatchFaceClockTicks(
            ambient = true,
            lifecycle = owner.lifecycle,
            clock = { now },
        ) { emitted += it }
        assertEquals(listOf(1_796_583_762_000L), emitted)

        // Simulates a subsequent ambientTick re-entering the producer 60s later.
        now += 60_000L
        collectWatchFaceClockTicks(
            ambient = true,
            lifecycle = owner.lifecycle,
            clock = { now },
        ) { emitted += it }
        assertEquals(listOf(1_796_583_762_000L, 1_796_583_822_000L), emitted)
    }

    @Test
    fun `interactive mode ticks at 1 Hz only while lifecycle is STARTED`() = runTest {
        val owner = FakeLifecycleOwner()
        owner.registry.currentState = Lifecycle.State.CREATED
        var now = 1_796_583_762_000L
        val emitted = mutableListOf<Long>()

        val job = launch {
            collectWatchFaceClockTicks(
                ambient = false,
                lifecycle = owner.lifecycle,
                clock = { now },
                tickDelayMs = 1_000L,
            ) { emitted += it }
        }
        runCurrent()
        // Initial emit only; CREATED must not run the 1 Hz loop.
        assertEquals(1, emitted.size)
        now += 5_000L
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(1, emitted.size)

        // Move to STARTED -> emits immediately and ticks every 1s.
        owner.registry.currentState = Lifecycle.State.STARTED
        runCurrent()
        assertEquals(2, emitted.size)
        now += 1_000L
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(3, emitted.size)

        // Move back to CREATED -> stops ticking immediately.
        owner.registry.currentState = Lifecycle.State.CREATED
        runCurrent()
        val countAtStop = emitted.size
        now += 5_000L
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(countAtStop, emitted.size)

        job.cancel()
    }
}
