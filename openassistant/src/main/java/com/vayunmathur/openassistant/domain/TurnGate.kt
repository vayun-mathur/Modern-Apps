package com.vayunmathur.openassistant.domain

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Bounds how many assistant turns run at once, and serialises turns that
 * share a key (one conversation), while letting different conversations
 * proceed concurrently.
 *
 * The model itself is single (one KV cache), so true parallel generation is
 * impossible; what concurrency buys is that one conversation's tool I/O,
 * page fetches and DB writing never block another conversation's turn from
 * reaching the model, and switching conversations never cancels anything -
 * jobs live in the service, not in any screen's scope.
 *
 * The bound exists so a burst of queued sends cannot each hold a reply
 * buffer, a history load and a writer coroutine at once: at most
 * [maxConcurrent] turns are active, the rest wait here in arrival order per
 * conversation. Three is enough to keep the model fed (one generating, one
 * in tool I/O, one writing) without multiplying per-turn state on device.
 */
class TurnGate(private val maxConcurrent: Int = MAX_CONCURRENT_TURNS) {
    private val slots = Semaphore(maxConcurrent)
    private val guard = Mutex()
    private val keyLocks = mutableMapOf<Any, KeyLock>()

    private class KeyLock {
        val mutex = Mutex()
        var refs = 0
    }

    /** Runs [block] when a slot is free and no other turn for [key] is active. */
    suspend fun <T> withTurn(key: Any, block: suspend () -> T): T {
        val lock = guard.withLock {
            keyLocks.getOrPut(key) { KeyLock() }.also { it.refs++ }
        }
        try {
            lock.mutex.withLock {
                slots.acquire()
                try {
                    return block()
                } finally {
                    slots.release()
                }
            }
        } finally {
            withContext(NonCancellable) {
                guard.withLock {
                    lock.refs--
                    if (lock.refs == 0) keyLocks.remove(key)
                }
            }
        }
    }

    /** Keys with a turn running or queued, for tests. */
    suspend fun trackedKeys(): Int = guard.withLock { keyLocks.size }

    companion object {
        const val MAX_CONCURRENT_TURNS = 3
    }
}
