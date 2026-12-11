package com.vayunmathur.clock.platform

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.vayunmathur.clock.MainActivity
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.time.Clock
import kotlin.time.Duration

/** Receives a finished timer, posts its completion notification, and marks the timer stopped. */
class TimerReceiver : BroadcastReceiver() {
    // Broad catch is deliberate: onReceive must not throw, and Room throws
    // undocumented RuntimeExceptions (not just SQLiteException).
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        createNotificationChannels(context)
        val name = intent.getStringExtra("timer_name") ?: context.getString(R.string.label_timer)
        val id = intent.getLongExtra("timer_id", 0L)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val pendingResult = goAsync()

        receiverScope.launch {
            try {
                withTimeout(BROADCAST_TIMEOUT_MS) {
                    postFinishedNotification(context, nm, id, name)
                    markTimerCompleted(context, nm, id, name)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "could not complete timer $id", e)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    private fun postFinishedNotification(
        context: Context,
        nm: NotificationManager,
        id: Long,
        name: String,
    ) {
        nm.cancel(id.hashCode())
        val contentIntent =
            PendingIntent.getActivity(
                context,
                id.hashCode(),
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat
                .Builder(context, "finished_timers_channel")
                .setSmallIcon(R.drawable.outline_timer_24)
                .setContentTitle(context.getString(R.string.timer_finished_title))
                .setContentText(context.getString(R.string.timer_finished_text, name))
                .setContentIntent(contentIntent)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setAutoCancel(true)
                .build()
        nm.notify(id.hashCode(), notification)
    }

    // Room throws undocumented RuntimeExceptions on IO/SQLite failures.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun markTimerCompleted(
        context: Context,
        nm: NotificationManager,
        id: Long,
        name: String,
    ) {
        val repository = ClockRepository.get(context)
        try {
            val existing = repository.getTimerOrNull(id)
            if (existing == null) {
                nm.cancel(id.hashCode())
            } else {
                val completed =
                    existing.copy(
                        isRunning = false,
                        remainingLength = Duration.ZERO,
                        remainingStartTime = Clock.System.now(),
                        remainingStartElapsedRealtime = null,
                    )
                repository.upsertTimer(completed)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "could not load timer $id; writing minimal completed row", e)
            upsertFallbackCompleted(repository, id, name)
        }
    }

    // Best-effort fallback write when reading the existing row failed.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun upsertFallbackCompleted(
        repository: ClockRepository,
        id: Long,
        name: String,
    ) {
        val completedFallback =
            Timer(
                isRunning = false,
                name = name,
                remainingStartTime = Clock.System.now(),
                remainingLength = Duration.ZERO,
                totalLength = Duration.ZERO,
                id = id,
            )
        try {
            repository.upsertTimer(completedFallback)
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            Log.error(TAG, "could not write fallback completed row for timer $id", ex)
        }
    }

    private companion object {
        const val TAG = "TimerReceiver"
        const val BROADCAST_TIMEOUT_MS = 9_000L
        val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
