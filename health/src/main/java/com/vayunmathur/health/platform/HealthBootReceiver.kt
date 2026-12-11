package com.vayunmathur.health.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.intents.HealthIntentContract
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Re-arms every medication whose reminder toggle is on after a reboot or a time change.
 *
 * `ACTION_BOOT_COMPLETED` only, unlike the clock's equivalent which also handles
 * `ACTION_LOCKED_BOOT_COMPLETED`. `ClockRepository` is built with `useDeviceProtectedStorage = true`
 * so its alarms survive a reboot before unlock; `HealthRepository` deliberately is not, because
 * health records belong in credential-protected storage. The consequence is that a dose due between
 * a reboot and the first unlock is missed, which is the right trade for medical data.
 *
 * Also listens for time and time-zone changes: an alarm armed for a wall-clock instant in the old
 * zone is wrong in the new one, and the interval arithmetic has to be redone.
 */
class HealthBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (HealthIntentContract.isAllowedBootAction(action)) {
            reArm(context, action.orEmpty())
        }
    }

    // Broad catch below is deliberate: onReceive must not throw, and Room plus the
    // scheduler throw undocumented RuntimeExceptions (not just SQLiteException).
    @Suppress("TooGenericExceptionCaught")
    private fun reArm(context: Context, action: String) {
        val repository = HealthRepository.get(context)
        val pendingResult = goAsync()
        val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        receiverScope.launch {
            try {
                withTimeout(RECEIVER_TIMEOUT_MS) {
                    val medications = repository.getReminderMedications()
                    medications.forEach { DoseScheduler.arm(context, it) }
                    Log.status(TAG, "$action: re-armed ${medications.size} medication reminder(s)")
                }
            } catch (e: TimeoutCancellationException) {
                Log.error(TAG, "$action: timed out re-arming dose reminders", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "$action: could not re-arm dose reminders", e)
            } finally {
                receiverScope.cancel()
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "HealthBootReceiver"
        const val RECEIVER_TIMEOUT_MS = 9_000L
    }
}
