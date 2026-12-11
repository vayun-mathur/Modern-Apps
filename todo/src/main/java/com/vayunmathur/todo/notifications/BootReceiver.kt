package com.vayunmathur.todo.notifications

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.todo.data.TodoRepository
import com.vayunmathur.todo.platform.FormFactor
import com.vayunmathur.todo.platform.TodoBackground
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Alarms do not survive a reboot, an app update, or a clock/zone change that moves their
 * wall-clock meaning; re-arm everything on each.
 */
class BootReceiver : BroadcastReceiver() {
    // Broad catch: background alarm re-arming must log failures without aborting pending.finish().
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(context: Context, intent: Intent) {
        // Phone experience only: on a watch no reminder alarms exist to re-arm.
        if (FormFactor.isWatch(context)) return
        if (intent.action !in HANDLED) return
        val app = context.applicationContext
        val pending = goAsync()
        TodoRepository.get(app).appScope.launch {
            try {
                TodoBackground.reconcileNow(app)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.error(TAG, "boot alarm reconciliation failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "BootReceiver"
        val HANDLED = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}
