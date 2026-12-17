package com.vayunmathur.rageshake.domain

/**
 * Pure subscriber registry driving sensor start/stop transitions for the
 * headless rageshake service.
 *
 * The sensor runs only while at least one client is subscribed: transitioning
 * from 0 → 1 calls [onStartListening] once, and 1 → 0 (via explicit unregister,
 * death pruning, or [clear]) calls [onStopListening] once.
 */
class RageshakeClientRegistry<K : Any, V>(
    private val onStartListening: () -> Unit,
    private val onStopListening: () -> Unit,
    private val onRemoved: (K, V) -> Unit = { _, _ -> },
) {
    private val clients = LinkedHashMap<K, V>()

    val size: Int
        get() = clients.size

    fun register(
        key: K,
        value: V,
    ) {
        val wasEmpty = clients.isEmpty()
        val previous = clients.put(key, value)
        if (previous != null) {
            onRemoved(key, previous)
        }
        if (wasEmpty && clients.isNotEmpty()) {
            onStartListening()
        }
    }

    fun unregister(key: K): Boolean {
        val removed = clients.remove(key) ?: return false
        onRemoved(key, removed)
        if (clients.isEmpty()) {
            onStopListening()
        }
        return true
    }

    /**
     * Notifies every live client via [deliver]. Any client for which [deliver]
     * returns false (e.g. `DeadObjectException`) is pruned immediately; if all
     * clients fail, [onStopListening] fires before returning.
     */
    fun notifyAll(deliver: (V) -> Boolean) {
        if (clients.isEmpty()) return
        val dead = mutableListOf<K>()
        for ((key, value) in clients.entries.toList()) {
            if (!deliver(value)) {
                dead.add(key)
            }
        }
        for (key in dead) {
            unregister(key)
        }
    }

    fun clear() {
        if (clients.isEmpty()) return
        val entries = clients.entries.toList()
        clients.clear()
        for ((key, value) in entries) {
            onRemoved(key, value)
        }
        onStopListening()
    }
}
