package com.vayunmathur.screentime.platform

import android.content.Context
import com.vayunmathur.screentime.data.ScreenTimePrefs
import com.vayunmathur.screentime.data.ScreenTimeRules
import com.vayunmathur.screentime.widget.WidgetRefresh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Decides what Screen Time's state should be, and makes it so.
 *
 * Mirrors parental controls' `Enforcer.reconcile`: everything that can change an outcome -
 * the timer observer, a schedule boundary, a rule edit, boot - funnels through
 * [reconcile], recomputing the whole picture so the paths cannot disagree.
 *
 * Self-managed throughout: nothing here asks for a PIN, and every restriction is dismissible
 * by the user who set it. The paused set is the union of spent timers and the user's own
 * paused apps; wind-down never pauses, it only quiets (grayscale + DND).
 */
class Coordinator(
    private val context: Context,
) {
    private val rules = ScreenTimeRules.get(context)
    private val timers = AppTimers(context)
    private val suspender = Suspender(context)
    private val scheduler = WindowScheduler(context)
    private val windDown = WindDownApplier(context)
    private val spent = SpentState(context)

    /** Note that [packageName] has used up its timer, then reconcile. */
    suspend fun onTimerReached(packageName: String) {
        withContext(Dispatchers.IO) {
            spent.markSpent(packageName)
        }
        reconcile()
    }

    suspend fun reconcile() =
        withContext(Dispatchers.IO) {
            UsageAccess.ensure(context)
            val now = LocalDateTime.now()
            val manualPaused = rules.pausedNow().pausedPackages.toSet()
            val windDownSchedule = rules.windDownNow()
            val allTimers = rules.allTimersNow()
            spent.pruneToToday()

            // Spent timers pause regardless of manual pauses. Un-spend nothing here: a spent
            // timer stays spent until midnight (the observer fired once and will not fire again).
            val timerPaused =
                allTimers
                    .filter { spent.hasSpent(it.packageName) }
                    .map { it.packageName }
                    .toSet()

            suspender.sync(manualPaused + timerPaused)

            // Re-arm observers for unspent timers only; spent ones stay paused without an observer.
            timers.sync(allTimers.filter { !spent.hasSpent(it.packageName) })

            // Wind-down applies or clears on every reconcile so a mid-window edit (times changed,
            // toggles flipped) takes effect without waiting for the next boundary. A manual
            // ("custom") wind-down counts as an active window until its stored end instant.
            val manualUntil = ScreenTimePrefs(context).manualWindDownUntil()
            val winding =
                windDownSchedule.activeAt(now) || manualUntil > System.currentTimeMillis()
            if (winding) {
                windDown.enter(windDownSchedule.grayscale, windDownSchedule.doNotDisturb)
            } else {
                windDown.exit()
            }

            scheduler.armAll(windDownSchedule, manualUntil)

            // The widget tracks whatever reconcile just decided. Fire-and-forget: a missing host
            // must never break enforcement, and WidgetRefresh already handles host absence.
            WidgetRefresh.refresh(context)
        }
}

/**
 * Which timers have been spent today.
 *
 * Same shape and rationale as parental controls' `LimitState`: per-day scratch that must be
 * readable without a coroutine and is worthless after midnight, backed by [ScreenTimePrefs]
 * rather than Room. Midnight clears it, which is also what unpauses spent timers (via reconcile).
 */
class SpentState(
    context: Context,
) {
    private val prefs = ScreenTimePrefs(context)

    fun markSpent(packageName: String) {
        pruneToToday()
        prefs.setSpentPackages(prefs.spentPackages() + packageName)
    }

    fun hasSpent(packageName: String): Boolean {
        pruneToToday()
        return packageName in prefs.spentPackages()
    }

    /** Forget one package's spent mark, e.g. when its timer is deleted. */
    fun clear(packageName: String) {
        pruneToToday()
        prefs.setSpentPackages(prefs.spentPackages() - packageName)
    }

    /** Drop yesterday's trips. This is the daily reset; there is no other. */
    fun pruneToToday() {
        val today = today()
        if (prefs.spentDay() == today) return
        prefs.resetSpentForDay(today)
    }

    private fun today(): String = LocalDate.now().toString()
}
