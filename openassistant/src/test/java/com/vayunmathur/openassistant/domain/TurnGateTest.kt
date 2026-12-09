package com.vayunmathur.openassistant.domain

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TurnGateTest {

    @Test fun differentConversationsRunConcurrentlyAndInterleave() = runBlocking<Unit> {
        val gate = TurnGate(maxConcurrent = 3)
        val order = ConcurrentLinkedQueue<String>()
        val jobs = listOf("a", "b").map { key ->
            async {
                gate.withTurn(key) {
                    repeat(4) { i ->
                        order += "$key$i"
                        delay(30)
                    }
                }
            }
        }
        jobs.awaitAll()
        val seq = order.toList()
        assertEquals(8, seq.size)
        // Interleaved: neither conversation ran all its chunks in one block.
        assertTrue(seq.indexOf("b0") < seq.indexOf("a3"), seq.toString())
        assertTrue(seq.indexOf("a0") < seq.indexOf("b3"), seq.toString())
    }

    @Test fun sameConversationSerialises() = runBlocking<Unit> {
        val gate = TurnGate(maxConcurrent = 3)
        val active = AtomicInteger(0)
        val maxSeen = AtomicInteger(0)
        val jobs = (1..3).map {
            async {
                gate.withTurn("same") {
                    val now = active.incrementAndGet()
                    maxSeen.updateAndGet { m -> maxOf(m, now) }
                    delay(20)
                    active.decrementAndGet()
                }
            }
        }
        jobs.awaitAll()
        assertEquals(1, maxSeen.get())
    }

    @Test fun concurrencyIsBoundedWithQueuing() = runBlocking<Unit> {
        val gate = TurnGate(maxConcurrent = 2)
        val active = AtomicInteger(0)
        val maxSeen = AtomicInteger(0)
        val done = AtomicInteger(0)
        val jobs = (1..6).map { i ->
            async {
                gate.withTurn("conv-$i") {
                    val now = active.incrementAndGet()
                    maxSeen.updateAndGet { m -> maxOf(m, now) }
                    delay(25)
                    active.decrementAndGet()
                    done.incrementAndGet()
                }
            }
        }
        jobs.awaitAll()
        assertEquals(6, done.get())
        assertTrue(maxSeen.get() <= 2, "maxSeen=${maxSeen.get()}")
    }

    @Test fun cancelledTurnsCleanUpTrackedKeyLocks() = runBlocking<Unit> {
        val gate = TurnGate(maxConcurrent = 1)
        val entered = CompletableDeferred<Unit>()
        val holder = launch {
            gate.withTurn("k1") {
                entered.complete(Unit)
                delay(60_000)
            }
        }
        entered.await()
        // Queue a second waiter on the same key, cancel both, and verify zero leaked keyLocks.
        val waiter = launch { gate.withTurn("k1") { } }
        delay(20)
        waiter.cancelAndJoin()
        holder.cancelAndJoin()
        assertEquals(0, gate.trackedKeys(), "cancelled turns must release key lock refs cleanly")
    }
}
