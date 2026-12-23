package com.vayunmathur.communicate.telephony

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.vayunmathur.communicate.MainActivity
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.call.InAppCallState
import com.vayunmathur.communicate.data.findContactName
import com.vayunmathur.communicate.data.formatUnsavedCallerDetails
import com.vayunmathur.communicate.data.hasPermission
import com.vayunmathur.communicate.domain.dialableNumberOrNull
import com.vayunmathur.communicate.domain.unsavedCallNumberOrNull
import com.vayunmathur.communicate.notifications.setCallFullScreenIntent
import com.vayunmathur.library.util.deleteNotificationChannel
import com.vayunmathur.library.util.ensureNotificationChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps a WhatsApp or Signal call alive off-screen — its socket, mic capture and process — and shows the
 * call notification. Started by [InAppCallConnectionService] and self-stops on a terminal state.
 *
 * Audio focus and audio mode are not handled here: the self-managed Telecom connection sets
 * `audioModeIsVoip`, so the system owns routing. Doing it in both places would fight.
 */
class InAppCallForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ANSWER -> InAppCallRegistry.answer("notification")
            ACTION_HANGUP -> {
                if (InAppCallRegistry.state.value.phase == InAppCallPhase.Incoming) {
                    InAppCallRegistry.reject("notification")
                } else {
                    InAppCallRegistry.hangup("notification")
                }
            }
        }
        startForegroundWithNotification()
        observeJob?.cancel()
        observeJob = scope.launch {
            InAppCallRegistry.state.collect { state ->
                when (state.phase) {
                    InAppCallPhase.Idle, InAppCallPhase.Ended -> stopSelfSafely()
                    else -> startForegroundWithNotification()
                }
            }
        }
        return START_STICKY
    }

    private fun startForegroundWithNotification() {
        ensureChannels()
        val state = InAppCallRegistry.state.value
        updateRinging(state)
        val notification = if (state.phase == InAppCallPhase.Incoming) {
            buildIncomingCallNotification(state)
        } else {
            buildOngoingCallNotification(state)
        }
        // Screen capture is only permitted while a mediaProjection-typed service is in the foreground.
        val types = if (state.screenSharing) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        }
        startForeground(NOTIFICATION_ID, notification, types)
    }

    /**
     * Ring while the WhatsApp/Signal call is incoming. The registry also mirrors SIM and Google Voice
     * calls, which ring from their own services, so only this service's lines ring here.
     */
    private var blockedCheckedFor: String? = null
    private var lookedUpNumber: String? = null
    private var lookedUpName: String? = null
    private var lookedUpComplete: Boolean = false

    private fun updateRinging(state: InAppCallState) {
        val ownLine = state.line == CommunicateLine.WhatsApp || state.line == CommunicateLine.Signal
        if (state.phase == InAppCallPhase.Incoming && ownLine) {
            // User call blocking (#955): only dialable peers can be unsaved
            // numbers; a peer id without a number (Signal ACI, WhatsApp LID)
            // is neither hidden nor unsaved, so it is never blocked here.
            val dialable = dialableNumberOrNull(state.peerId)
            if (dialable != null && blockedCheckedFor != state.peerId) {
                blockedCheckedFor = state.peerId
                val peerId = state.peerId
                scope.launch {
                    if (CallBlocker.isBlockedAwait(applicationContext, dialable) &&
                        InAppCallRegistry.state.value.phase == InAppCallPhase.Incoming &&
                        InAppCallRegistry.state.value.peerId == peerId
                    ) {
                        InAppCallRegistry.reject("blocked")
                    }
                }
            }
            CallRinger.start(
                this,
                RingRequest(
                    line = RingLine.InApp,
                    callKey = "${state.line}:${state.peerId}",
                    number = dialableNumberOrNull(state.peerId),
                    callWaiting = LiveCalls.otherThan(RingLine.InApp),
                ),
            )
        } else {
            blockedCheckedFor = null
            CallRinger.stop(RingLine.InApp)
        }
    }

    private fun ensureChannels() {
        // Retired: the pre-ringer channel, whose system-kept sound would ding over the ringtone loop.
        deleteNotificationChannel(LEGACY_INCOMING_CHANNEL_ID)
        ensureNotificationChannel(CHANNEL_ID, getString(R.string.inapp_call_channel_name))
        ensureNotificationChannel(
            id = INCOMING_CHANNEL_ID,
            name = getString(R.string.inapp_incoming_call_channel_name),
            importance = NotificationManager.IMPORTANCE_HIGH,
            description = getString(R.string.inapp_incoming_call_channel_desc),
        ) {
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            // The ringer owns audio; a channel sound here would ding once over the loop.
            setSound(null, null)
            enableVibration(false)
        }
    }

    /**
     * Incoming-call notification using [Notification.CallStyle], which is what gives the system's standard
     * green answer / red decline buttons and full-screen ringing treatment. Hand-built actions would render
     * in the app's theme colours instead, which reads as an ordinary notification rather than a ringing call.
     */
    private fun buildIncomingCallNotification(state: InAppCallState): Notification {
        val (label, unsavedDetails) = callerDisplay(state)
        val caller = Person.Builder()
            .setName(label.ifBlank { getString(R.string.call_state_incoming_generic) })
            .setImportant(true)
            .build()
        val builder = Notification.Builder(this, INCOMING_CHANNEL_ID)
            .setStyle(
                Notification.CallStyle.forIncomingCall(
                    caller,
                    serviceActionIntent(ACTION_HANGUP, HANGUP_REQUEST_CODE),
                    serviceActionIntent(ACTION_ANSWER, 2),
                ),
            )
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setCategory(Notification.CATEGORY_CALL)
            // Colorized plus CallStyle is what promotes it to the ringing treatment.
            .setColorized(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(callActivityIntent(0))
            .setCallFullScreenIntent(this, callActivityIntent(1))
        if (!unsavedDetails.isNullOrBlank()) {
            builder.setContentText(unsavedDetails)
        }
        return builder.build()
    }

    private fun buildOngoingCallNotification(state: InAppCallState): Notification {
        val (label, unsavedDetails) = callerDisplay(state)
        val caller = Person.Builder()
            .setName(label.ifBlank { getString(R.string.app_name) })
            .setImportant(true)
            .build()
        val title = when (state.phase) {
            InAppCallPhase.Outgoing -> getString(R.string.call_state_dialing)
            InAppCallPhase.Connecting -> getString(R.string.call_state_connecting)
            else -> getString(R.string.inapp_ongoing_call)
        }
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setStyle(
                Notification.CallStyle.forOngoingCall(
                    caller,
                    serviceActionIntent(ACTION_HANGUP, HANGUP_REQUEST_CODE),
                ),
            )
            .setContentTitle(title)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setCategory(Notification.CATEGORY_CALL)
            .setColorized(true)
            .setOngoing(true)
            .setContentIntent(callActivityIntent(0))
        if (!unsavedDetails.isNullOrBlank()) {
            builder.setContentText(unsavedDetails)
        }
        return builder.build()
    }

    private fun callerDisplay(state: InAppCallState): Pair<String, String?> {
        val unsavedNumber = unsavedCallNumberOrNull(state.peerId, state.peerName)
            ?: return state.peerName to null
        if (unsavedNumber == lookedUpNumber) {
            lookedUpName?.let { return it to null }
            val details = if (lookedUpComplete) formatUnsavedCallerDetails(this, unsavedNumber) else null
            return state.peerName.ifBlank { unsavedNumber } to details
        }
        lookedUpNumber = unsavedNumber
        lookedUpName = null
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            lookedUpComplete = true
            return state.peerName.ifBlank { unsavedNumber } to formatUnsavedCallerDetails(this, unsavedNumber)
        }
        lookedUpComplete = false
        val appContext = applicationContext
        val peerId = state.peerId
        scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                CommunicateRepository.findContactName(appContext, unsavedNumber)
            }
            if (lookedUpNumber == unsavedNumber) {
                lookedUpName = resolved
                lookedUpComplete = true
                val active = InAppCallRegistry.state.value
                if (active.peerId == peerId &&
                    active.phase != InAppCallPhase.Idle &&
                    active.phase != InAppCallPhase.Ended
                ) {
                    startForegroundWithNotification()
                }
            }
        }
        return state.peerName.ifBlank { unsavedNumber } to null
    }

    private fun serviceActionIntent(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        this,
        requestCode,
        Intent(this, InAppCallForegroundService::class.java).apply { this.action = action },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun callActivityIntent(requestCode: Int): PendingIntent = PendingIntent.getActivity(
        this,
        requestCode,
        Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun stopSelfSafely() {
        CallRinger.stop(RingLine.InApp)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        CallRinger.stop(RingLine.InApp)
        observeJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    /** Notification channel ids for the in-app call foreground service. */
    companion object {
        private const val CHANNEL_ID = "inapp_calls"
        // Retired pre-ringer channel: the system keeps an existing channel's sound, so muting it
        // in place would never take effect — the renamed channel below replaces it and this deletes it.
        private const val LEGACY_INCOMING_CHANNEL_ID = "inapp_calls_incoming"
        private const val INCOMING_CHANNEL_ID = "inapp_calls_incoming_v2"
        private const val NOTIFICATION_ID = 4712

        private const val ACTION_ANSWER = "com.vayunmathur.communicate.inappcall.ANSWER_CALL"
        private const val ACTION_HANGUP = "com.vayunmathur.communicate.inappcall.HANGUP_CALL"
        private const val HANGUP_REQUEST_CODE = 3

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, InAppCallForegroundService::class.java),
            )
        }
    }
}
