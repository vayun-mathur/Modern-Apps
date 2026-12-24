package com.vayunmathur.web.platform

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import com.vayunmathur.library.ui.findActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ref-counted Screen Wake Lock manager backing `navigator.wakeLock.request('screen')`.
 *
 * Acquires [WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON] while at least one lock sentinel is
 * active, clears it as soon as the count drops to zero, and supports per-owner bulk release on
 * tab switch, Activity pause, navigation, or WebView disposal (firing each sentinel's `onRelease`
 * callback so JS dispatches the W3C `release` event).
 */
internal class WebWakeLockManager(
    private val applyKeepScreenOn: (Boolean) -> Unit,
) {
    private data class LockEntry(
        val id: Int,
        val ownerId: String,
        val onReleased: (Int) -> Unit,
    )

    private val lock = Any()
    private val idGen = AtomicInteger(1)
    private val activeLocks = ConcurrentHashMap<Int, LockEntry>()
    private var keepScreenOnApplied = false

    fun acquire(ownerId: String, onReleased: (Int) -> Unit): Int {
        val id = idGen.getAndIncrement()
        var shouldEnable = false
        synchronized(lock) {
            activeLocks[id] = LockEntry(id, ownerId, onReleased)
            if (!keepScreenOnApplied) {
                keepScreenOnApplied = true
                shouldEnable = true
            }
        }
        if (shouldEnable) applyKeepScreenOn(true)
        return id
    }

    fun release(lockId: Int): Boolean {
        var shouldDisable = false
        val removed: LockEntry?
        synchronized(lock) {
            removed = activeLocks.remove(lockId)
            if (removed != null && activeLocks.isEmpty() && keepScreenOnApplied) {
                keepScreenOnApplied = false
                shouldDisable = true
            }
        }
        if (shouldDisable) applyKeepScreenOn(false)
        removed?.onReleased?.invoke(lockId)
        return removed != null
    }

    fun releaseAllForOwner(ownerId: String): List<Int> {
        var shouldDisable = false
        val released = mutableListOf<LockEntry>()
        synchronized(lock) {
            val iter = activeLocks.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next().value
                if (entry.ownerId == ownerId) {
                    released += entry
                    iter.remove()
                }
            }
            if (activeLocks.isEmpty() && keepScreenOnApplied) {
                keepScreenOnApplied = false
                shouldDisable = true
            }
        }
        if (shouldDisable) applyKeepScreenOn(false)
        released.forEach { it.onReleased(it.id) }
        return released.map { it.id }
    }

    fun activeCount(): Int = activeLocks.size

    companion object {
        fun forContext(context: Context): WebWakeLockManager {
            val mainHandler = Handler(Looper.getMainLooper())
            return WebWakeLockManager { keepOn ->
                val activity: Activity? = context.findActivity()
                if (activity != null) {
                    mainHandler.post {
                        if (keepOn) {
                            activity.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            activity.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    }
                }
            }
        }
    }
}
