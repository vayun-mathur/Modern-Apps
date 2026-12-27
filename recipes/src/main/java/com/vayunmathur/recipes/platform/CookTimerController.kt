package com.vayunmathur.recipes.platform

import android.app.Application
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.recipes.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Owns live Cook Mode countdown timers and their 1-second coroutine ticker. */
internal class CookTimerController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<RecipesUiState>,
) {
    private var tickerJob: Job? = null

    fun start(
        label: String,
        durationSeconds: Long,
    ) {
        if (durationSeconds <= 0L) return
        val timer =
            ActiveCookTimer(
                id = "$label-$durationSeconds-${System.nanoTime()}",
                label = label,
                totalSeconds = durationSeconds,
                remainingSeconds = durationSeconds,
                isRunning = true,
            )
        uiState.update { it.copy(activeTimers = it.activeTimers + timer) }
        ensureTickerRunning()
    }

    fun toggle(timerId: String) {
        uiState.update { state ->
            state.copy(
                activeTimers =
                    state.activeTimers.map { t ->
                        if (t.id == timerId && !t.isFinished) t.copy(isRunning = !t.isRunning) else t
                    },
            )
        }
        ensureTickerRunning()
    }

    fun reset(timerId: String) {
        uiState.update { state ->
            state.copy(
                activeTimers =
                    state.activeTimers.map { t ->
                        if (t.id == timerId) {
                            t.copy(remainingSeconds = t.totalSeconds, isRunning = false)
                        } else {
                            t
                        }
                    },
            )
        }
    }

    fun dismiss(timerId: String) {
        uiState.update { state ->
            state.copy(activeTimers = state.activeTimers.filterNot { it.id == timerId })
        }
    }

    private fun ensureTickerRunning() {
        if (tickerJob?.isActive == true) return
        tickerJob =
            scope.launch {
                while (isActive) {
                    delay(TIMER_TICK_MS)
                    val current = uiState.value.activeTimers
                    if (current.none { it.isRunning && !it.isFinished }) break
                    var finishedLabel: String? = null
                    val updated =
                        current.map { timer ->
                            if (!timer.isRunning || timer.isFinished) {
                                timer
                            } else {
                                val next = (timer.remainingSeconds - 1L).coerceAtLeast(0L)
                                if (next == 0L) finishedLabel = timer.label
                                timer.copy(remainingSeconds = next, isRunning = next > 0L)
                            }
                        }
                    uiState.update { it.copy(activeTimers = updated) }
                    finishedLabel?.let { lbl ->
                        AppMessages.show(app.getString(R.string.cook_timer_done_message, lbl))
                    }
                }
            }
    }

    private companion object {
        const val TIMER_TICK_MS = 1_000L
    }
}
