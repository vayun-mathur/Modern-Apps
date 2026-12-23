package com.vayunmathur.auto.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.AutoSessionState
import com.vayunmathur.auto.platform.MusicCapture
import com.vayunmathur.auto.platform.MusicCaptureSinkHolder
import com.vayunmathur.auto.ui.MusicCaptureGrant
import com.vayunmathur.library.log.Log

/**
 * Holds the media-projection token while music capture runs.
 *
 * Split from [ProjectionService] on purpose: on API 34+ starting a foreground
 * service with type `mediaProjection` requires the projection to already be
 * registered, so widening the projection service's type crashes bring-up
 * before any grant exists. This service starts only after the user grants the
 * consent dialog (see [MusicCaptureGrant]), feeds the ch5 sink through
 * [MusicCaptureSinkHolder] (set per session by the projection service, like
 * the `systemSink` seam `CarTts` uses), and stops when asked or when the grant
 * is gone. Fail-closed: without a stored grant it logs and stops immediately.
 */
class MusicCaptureService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    @androidx.car.app.annotations.ExperimentalCarApi
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (!MusicCaptureGrant.hasGrant()) {
            Log.status(TAG, "no projection grant; not capturing")
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = notification()
        // On Android 14+ (API 34+), startForeground with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        // MUST run BEFORE MediaProjectionManager.getMediaProjection(), or getMediaProjection()
        // throws SecurityException.
        val startedForeground =
            runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
                true
            }.getOrElse {
                Log.status(TAG, "could not promote MusicCaptureService to foreground", it)
                false
            }
        if (!startedForeground) {
            stopSelf()
            return START_NOT_STICKY
        }
        val projection = MusicCaptureGrant.projection(this)
        if (projection == null) {
            Log.status(TAG, "projection grant could not be redeemed; stopping capture")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        // Release any previous capture/projection before replacing so repeated starts leak nothing.
        capture?.releaseThread()
        capture = null
        runCatching { activeProjection?.stop() }
        activeProjection = projection
        val newCapture =
            MusicCapture(
                this,
                mediaSink = { MusicCaptureSinkHolder.sink },
                isPlayingNow = { AutoSessionState.nowPlaying.value?.playing == true },
                onEvent = AutoSessionState::onAudioEvent,
            )
        capture = newCapture
        runCatching {
            newCapture.startThread()
            newCapture.start(projection)
        }.onFailure {
            Log.status(TAG, "could not start music capture", it)
            newCapture.releaseThread()
            capture = null
            runCatching { activeProjection?.stop() }
            activeProjection = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        // MediaProjection grants are in-memory; a sticky process restart has no grant.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        capture?.releaseThread()
        capture = null
        runCatching { activeProjection?.stop() }
        activeProjection = null
        super.onDestroy()
    }

    private var capture: MusicCapture? = null
    private var activeProjection: android.media.projection.MediaProjection? = null

    @androidx.car.app.annotations.ExperimentalCarApi
    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.projection_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val openApp =
            android.app.PendingIntent.getActivity(
                this,
                NOTIFICATION_ID,
                Intent(this, com.vayunmathur.auto.MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            )
        return Notification
            .Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.music_capture_notification))
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    /** Notification and logging constants for [MusicCaptureService]. */
    companion object {
        private const val TAG = "MaAuto.MusicCaptureSvc"
        private const val CHANNEL_ID = "music-capture"
        private const val NOTIFICATION_ID = 2

        /**
         * Starts capture if a projection grant is stored; no-op otherwise.
         * Checks [MusicCaptureGrant.hasGrant] without redeeming the token here:
         * on Android 14+, `getMediaProjection()` must run only after this
         * service enters foreground with `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION`.
         */
        fun startIfGranted(context: Context) {
            if (!MusicCaptureGrant.hasGrant()) return
            runCatching {
                context.startForegroundService(Intent(context, MusicCaptureService::class.java))
            }.onFailure { Log.status(TAG, "could not start MusicCaptureService", it) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MusicCaptureService::class.java))
        }
    }
}
