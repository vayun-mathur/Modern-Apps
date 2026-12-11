package com.vayunmathur.health.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.MedicationStatus
import com.vayunmathur.health.intents.HealthIntentContract
import com.vayunmathur.health.notifications.DoseNotification
import com.vayunmathur.health.service.DoseSoundService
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
 * Fires when a dose falls due: posts the alert, starts the sound, and re-arms the next one.
 *
 * The ordering matters and is the clock's. The notification goes out first because it is what
 * actually rings; the service and the activity are both allowed to fail without taking the ring
 * with them.
 */
class DoseReceiver : BroadcastReceiver() {

    // Broad catch below is deliberate: onReceive must not throw, and Room plus the
    // scheduler throw undocumented RuntimeExceptions (not just SQLiteException).
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(context: Context, intent: Intent) {
        val payload = HealthIntentContract.parseDoseIntent(intent) ?: return
        val scheduleId = payload.scheduleId
        val medicationId = payload.medicationId
        Log.status(TAG, "Dose due for medication $medicationId (schedule $scheduleId)")

        val repository = HealthRepository.get(context)
        val pendingResult = goAsync()
        val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        receiverScope.launch {
            try {
                withTimeout(RECEIVER_TIMEOUT_MS) {
                    val medication = repository.getMedication(medicationId) ?: return@withTimeout
                    // A medication that has since been stopped or had reminders turned off should not
                    // ring, whatever alarm (including a snooze) was already armed for it.
                    if (!medication.remindersActive) {
                        if (medication.status != MedicationStatus.Active) {
                            repository.disableReminders(context, medicationId)
                        } else {
                            DoseScheduler.cancel(context, scheduleId)
                        }
                        return@withTimeout
                    }
                    val name = listOfNotNull(medication.displayName, medication.strength).joinToString(" ")

                    DoseNotification.post(context, scheduleId, medicationId, name)

                    // Re-arm before anything else can fail. A missed re-arm silently ends the
                    // reminders, which is far worse than a reminder that fails to make a noise.
                    DoseScheduler.arm(context, medication)

                    startSound(context, scheduleId, medicationId, name)
                }
            } catch (e: TimeoutCancellationException) {
                Log.error(TAG, "Timed out handling dose for $medicationId", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Could not handle the dose for $medicationId", e)
            } finally {
                receiverScope.cancel()
                pendingResult.finish()
            }
        }
    }

    // Broad catch is deliberate: losing this must not throw out of onReceive — the
    // insistent notification is already posted and is the thing that rings, so a refused
    // service start is survivable. ForegroundServiceStartNotAllowedException and
    // SecurityException are the expected modes, but any failure lands in the same place.
    @Suppress("TooGenericExceptionCaught")
    private fun startSound(
        context: Context,
        scheduleId: String,
        medicationId: String,
        name: String,
    ) {
        val serviceIntent = Intent(context, DoseSoundService::class.java).apply {
            putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, scheduleId)
            putExtra(DoseScheduler.EXTRA_MEDICATION_ID, medicationId)
            putExtra(DoseSoundService.EXTRA_MEDICATION_NAME, name)
        }
        try {
            context.startForegroundService(serviceIntent)
        } catch (e: Exception) {
            Log.error(TAG, "Could not start DoseSoundService", e)
        }
    }

    private companion object {
        const val TAG = "DoseReceiver"
        const val RECEIVER_TIMEOUT_MS = 9_000L
    }
}
