package com.vayunmathur.screentime.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.screentime.intents.ScreenTimeEntryIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val TAG = "ScreenTimeReceiver"

/**
 * Shared process-scoped coroutine scope for Screen Time broadcast receivers.
 *
 * Avoids allocating an unmanaged [CoroutineScope] on every broadcast delivery while
 * isolating failures per job via [SupervisorJob].
 */
private val receiverScope =
    CoroutineScope(
        SupervisorJob() +
            Dispatchers.IO +
            CoroutineExceptionHandler { _, throwable ->
                Log.error(TAG, "uncaught receiver coroutine failure", throwable)
            },
    )

// Broad catch is deliberate: onReceive/enforceNow must not throw, and the coordinator path
// throws undocumented RuntimeExceptions (not just SQLiteException). CancellationException is
// always rethrown so structured cancellation is preserved.
@Suppress("TooGenericExceptionCaught")
private fun BroadcastReceiver.launchAsync(
    context: Context,
    failureMessage: String,
    block: suspend (Context) -> Unit,
) {
    val app = context.applicationContext
    val pending = goAsync()
    receiverScope.launch {
        try {
            block(app)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, failureMessage, e)
        } finally {
            pending?.finish()
        }
    }
}

/**
 * Fired by `UsageStatsService` when an app has spent its timer budget.
 *
 * The platform delivers the `PendingIntent` registered with the observer, so this is the
 * moment the timer is actually reached rather than the moment it was set.
 */
class TimerReachedReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME)
        if (packageName == null || !ScreenTimeEntryIntent.isValidPackageName(packageName)) {
            Log.status(TAG, "timer callback with missing or invalid package")
            return
        }
        launchAsync(context, "could not enforce the timer for $packageName") { app ->
            Coordinator(app).onTimerReached(packageName)
        }
    }

    /** Intent factory for [TimerReachedReceiver]. */
    companion object {
        fun intent(
            context: Context,
            packageName: String,
        ): Intent =
            Intent(context, TimerReachedReceiver::class.java)
                .putExtra(EXTRA_PACKAGE_NAME, packageName)

        /** Enforce immediately, for an app already over budget when the observer is armed. */
        @Suppress("TooGenericExceptionCaught")
        fun enforceNow(
            context: Context,
            packageName: String,
        ) {
            val app = context.applicationContext
            receiverScope.launch {
                try {
                    Coordinator(app).onTimerReached(packageName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.error(TAG, "could not enforce $packageName", e)
                }
            }
        }
    }
}

/** Fired at each wind-down boundary. Re-arms the next one through [Coordinator]. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        launchAsync(context, "schedule reconcile failed") { app ->
            Coordinator(app).reconcile()
        }
    }

    /** Intent factory for [ScheduleReceiver]. */
    companion object {
        fun intent(context: Context): Intent = Intent(context, ScheduleReceiver::class.java)
    }
}

/**
 * Reconciles when wall-clock time or timezone changes.
 *
 * A timezone/time change moves midnight and every wind-down boundary, and
 * invalidates alarms armed against the old zone. Following [BootReceiver]'s
 * pattern: funnel through [Coordinator.reconcile], which re-prunes spent
 * state, re-arms observers and re-arms alarms (including next-midnight).
 */
class TimeChangedReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action !in TIME_CHANGE_ACTIONS) return
        launchAsync(context, "time-change reconcile failed") { app ->
            Coordinator(app).reconcile()
        }
    }

    private companion object {
        val TIME_CHANGE_ACTIONS =
            setOf(
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_DATE_CHANGED,
            )
    }
}

/**
 * Re-establishes enforcement after a reboot.
 *
 * Alarms and usage observers are both process- and boot-scoped, so without this a restart
 * silently ends timers and schedules until something else reconciles. `SpentState` survives
 * in SharedPreferences precisely so a reboot cannot hand back a spent budget.
 *
 * An app update or an Android 15 unarchive wipes the same alarms and observers without
 * firing any boot broadcast (unarchive fires only MY_PACKAGE_REPLACED), so that broadcast
 * reconciles the same way. Reconcile is idempotent: window alarms are cancelled before
 * re-arming and observer/suspender sync replaces rather than adds.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        launchAsync(context, "boot reconcile failed") { app ->
            Coordinator(app).reconcile()
        }
    }
}
