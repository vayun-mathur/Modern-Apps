package com.vayunmathur.clock.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.clock.data.WearClockStore

/** A watch-native timer expired: mark it finished (persisted atomically) and ring. */
class WatchTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val timerId = intent.getLongExtra(WatchTimerScheduler.EXTRA_TIMER_ID, -1L)
        if (timerId < 0L) return
        val label = intent.getStringExtra(WatchTimerScheduler.EXTRA_LABEL).orEmpty()
        val store = WearClockStore.get(context)
        var shouldRing = false
        store.update { persisted ->
            val existing = persisted.timers.firstOrNull { it.id == timerId } ?: return@update persisted
            if (!existing.running || existing.finished) return@update persisted
            shouldRing = true
            val updated = existing.copy(
                running = false,
                finished = true,
                remainingMillis = 0L,
                startElapsedMillis = null,
            )
            persisted.copy(
                timers = (persisted.timers.filterNot { it.id == timerId } + updated).sortedBy { it.id },
            )
        }
        if (shouldRing) {
            WatchRingNotifier.show(context, RingKind.TIMER, timerId, label, vibrate = true)
        }
    }
}
