package com.vayunmathur.rewind.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.vayunmathur.library.wearlink.rewind.WearRewindSegment
import com.vayunmathur.rewind.R
import com.vayunmathur.rewind.data.RewindPrefs
import com.vayunmathur.rewind.data.RewindRepository
import com.vayunmathur.rewind.data.Segment
import com.vayunmathur.rewind.data.WearRewindStore
import com.vayunmathur.rewind.domain.OnlineDiarizer
import com.vayunmathur.rewind.platform.RewindEngine
import com.vayunmathur.rewind.platform.TranscriptionEngine
import com.vayunmathur.rewind.sync.WearRewindBridge
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Foreground continuous capture: mic to on-device transcription to diarization to Room/watch store. Audio is never persisted. */
class CaptureService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var engine: TranscriptionEngine? = null
    private val diarizer = OnlineDiarizer()
    @Volatile private var partialSyncId: String? = null
    @Volatile private var partialStartedAt: Long = 0L
    @Volatile private var lastPartialAt: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }
        val channel = "rewind_capture"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, getString(R.string.capture_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = NotificationCompat.Builder(this, channel)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.capture_notification))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (engine == null) {
            val created = RewindEngine.create(this)
            engine = created
            scope.launch { RewindPrefs.get(this@CaptureService).setEnabled(true) }
            WearRewindBridge.log(this, "Capture", "engine start battery=" + batteryLevel())
            created.start(
                { at, text, embedding ->
                    scope.launch {
                        val segment =
                            synchronized(diarizer) {
                                diarizer.accept(at, text, embedding)
                            } ?: return@launch
                        val wear = WearRewindSegment(partialSyncId ?: UUID.randomUUID().toString(), segment.startedAt, segment.text, segment.speaker, segment.conversationId)
                        WearRewindStore.get(this@CaptureService).add(wear)
                        RewindRepository.get(this@CaptureService).add(
                            Segment(syncId = wear.syncId, startedAt = wear.startedAt, text = wear.text, speaker = wear.speaker, conversationId = wear.conversationId),
                        )
partialSyncId = null
                        WearRewindBridge.publish(this@CaptureService)
                        WearRewindBridge.log(this@CaptureService, "Capture", "segment speaker=${segment.speaker} chars=${segment.text.length} battery=" + batteryLevel())
                    }
                },
                { scope.launch { RewindPrefs.get(this@CaptureService).setEnabled(false) } },
                { partial ->
                    val now = System.currentTimeMillis()
                    if (now - lastPartialAt >= 1000L && partial.isNotBlank()) {
                        lastPartialAt = now
                        scope.launch {
                            val syncId = partialSyncId ?: UUID.randomUUID().toString().also { partialSyncId = it; partialStartedAt = now }
                            val wear = WearRewindSegment(syncId, partialStartedAt, partial, "Speaker 1", "live")
                            WearRewindStore.get(this@CaptureService).add(wear)
                            RewindRepository.get(this@CaptureService).add(Segment(syncId = syncId, startedAt = partialStartedAt, text = partial, speaker = "Speaker 1", conversationId = "live"))
                            WearRewindBridge.publish(this@CaptureService)
                        }
                    }
                },
            )
            scope.launch {
                while (isActive) {
                    delay(10_000L)
                    WearRewindBridge.publish(this@CaptureService)
                    WearRewindBridge.log(this@CaptureService, "Capture", "heartbeat segments=" + WearRewindStore.get(this@CaptureService).segments.value.size + " battery=" + batteryLevel())
                }
            }
        }
        return START_STICKY
    }


    private fun batteryLevel(): Int {
        val manager = getSystemService(android.os.BatteryManager::class.java)
        return manager?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    }

    private fun stopCapture() {
        engine?.stop()
        engine = null
        scope.launch { RewindPrefs.get(this@CaptureService).setEnabled(false) }
    }

    override fun onDestroy() {
        stopCapture()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.vayunmathur.rewind.STOP"
        fun start(context: Context) { context.startForegroundService(Intent(context, CaptureService::class.java)) }
        fun stop(context: Context) { context.startService(Intent(context, CaptureService::class.java).setAction(ACTION_STOP)) }
    }
}
