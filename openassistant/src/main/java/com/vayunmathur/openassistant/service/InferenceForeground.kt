package com.vayunmathur.openassistant.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.openassistant.R

/**
 * Foreground promotion for [com.vayunmathur.openassistant.util.InferenceService]:
 * the low-importance ongoing notification that keeps the on-device engine
 * resident. Split out of the service so its file stays reviewable.
 */
fun Service.startInferenceForegroundTask() {
    val channelId = "inference_service"
    val manager = getSystemService(NotificationManager::class.java)
    val channel =
        NotificationChannel(
            channelId,
            getString(R.string.inference_service),
            NotificationManager.IMPORTANCE_LOW,
        )
    manager?.createNotificationChannel(channel)

    val notification =
        NotificationCompat
            .Builder(this, channelId)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.processing_ai_inference))
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()

    // FOREGROUND_SERVICE_TYPE_SPECIAL_USE only exists from API 34. Below that the platform has
    // no notion of the type, and an untyped foreground start is the equivalent.
    val serviceType =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
    ServiceCompat.startForeground(this, 1, notification, serviceType)
}

/**
 * Promotes this service to foreground when the platform permits it, returning `false` instead of
 * crashing when started from a disallowed background state (API 31+
 * [ForegroundServiceStartNotAllowedException], missing permission, or illegal state).
 */
fun Service.tryStartInferenceForegroundTask(): Boolean =
    tryPromoteForeground { startInferenceForegroundTask() }

internal fun tryPromoteForeground(promote: () -> Unit): Boolean =
    try {
        promote()
        true
    } catch (e: SecurityException) {
        Log.error("InferenceService", "Foreground promotion refused by SecurityException", e)
        false
    } catch (e: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException extends IllegalStateException on API 31+;
        // log the concrete cause explicitly when on S+ so crash/rageshake logs stay clear.
        val label =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                "ForegroundServiceStartNotAllowedException"
            } else {
                "IllegalStateException"
            }
        Log.error("InferenceService", "Foreground promotion disallowed ($label)", e)
        false
    }
