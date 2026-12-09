package com.vayunmathur.uniflix.platform

import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap

/**
 * Serialization and progress accounting for addon manifest refreshes.
 *
 * Refresh-all runs under [all]; a single-addon refresh runs under that
 * addon's mutex, which refresh-all also takes per row, so a refresh-all and
 * a single refresh of the same addon never fetch/write concurrently, and
 * two refresh-alls never overlap. [begin]/[end] maintain the active count
 * behind the `refreshing` flag: the callback fires true on the first begin
 * and false only when the last operation actually finishes, so an early
 * finisher cannot clear the indicator while another refresh still runs.
 */
internal class AddonRefreshGate(private val onRefreshingChanged: (Boolean) -> Unit) {
    val all = Mutex()
    private val perAddon = ConcurrentHashMap<Long, Mutex>()
    private val countLock = Any()
    private var active = 0

    fun mutexFor(dbId: Long): Mutex = perAddon.computeIfAbsent(dbId) { Mutex() }

    fun begin() {
        synchronized(countLock) {
            active++
            if (active == 1) onRefreshingChanged(true)
        }
    }

    fun end() {
        synchronized(countLock) {
            active--
            if (active == 0) onRefreshingChanged(false)
        }
    }
}
