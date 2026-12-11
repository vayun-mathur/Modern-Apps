package com.vayunmathur.emergency.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telecom.TelecomManager
import androidx.core.content.getSystemService
import com.vayunmathur.emergency.intents.EmergencyIntents
import com.vayunmathur.emergency.platform.EmergencyNumberLookup
import com.vayunmathur.emergency.platform.GestureProvider
import com.vayunmathur.emergency.service.SosCountdownService
import com.vayunmathur.library.log.Log

private const val TAG = "EmergencySosReceiver"

/**
 * Handles SOS outcomes.
 *
 * `MAKE_EMERGENCY_CALL` places the call and tears the countdown service down;
 * `CANCEL_EMERGENCY_COUNTDOWN` cancels the scheduled alarm and stops the service.
 * Call placement delegates to Settings' emergency provider first, falls back to
 * `ACTION_CALL_EMERGENCY`, and falls back to `ACTION_DIAL` if direct calling is refused.
 */
class SosActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext
        val action = intent.action
        if (!EmergencyIntents.isAllowedSosBroadcastAction(action)) {
            Log.status(TAG, "unknown SOS action $action; ignoring")
            return
        }
        when (action) {
            ACTION_MAKE_CALL -> {
                Log.status(TAG, "SOS countdown finished; placing the emergency call")
                placeCall(app)
                stopCountdown(app)
            }
            ACTION_CANCEL_COUNTDOWN -> {
                Log.status(TAG, "SOS countdown cancelled; stopping the service")
                stopCountdown(app)
            }
        }
    }

    private fun placeCall(app: Context) {
        if (placeViaSettings(app)) return
        placeViaTelecom(app)
    }

    /**
     * Asks Settings to place the call, the GrapheneOS path. Returns false when Settings has
     * no emergency provider so the caller falls back to telecom.
     */
    private fun placeViaSettings(app: Context): Boolean =
        try {
            val result =
                app.contentResolver.call(
                    SETTINGS_EMERGENCY_AUTHORITY,
                    SETTINGS_MAKE_CALL,
                    null,
                    null,
                )
            // A null bundle means "no provider answered"; any bundle means Settings took it.
            result != null
        } catch (e: SecurityException) {
            Log.status(TAG, "Settings emergency provider refused the call", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Settings emergency provider unavailable", e)
            false
        } catch (e: IllegalStateException) {
            Log.status(TAG, "Settings emergency provider failed", e)
            false
        }

    /** Direct emergency dial of the resolved number, falling back to ACTION_DIAL if refused. */
    private fun placeViaTelecom(app: Context) {
        val number =
            EmergencyNumberLookup(app)
                .policeNumber(GestureProvider.numberOverrideStatic(app))
        val telecom = app.getSystemService<TelecomManager>()
        if (telecom == null) {
            Log.status(TAG, "no TelecomManager; cannot place the emergency call")
            return
        }
        val telUri = Uri.fromParts("tel", number, null)
        // Intent.ACTION_CALL_EMERGENCY as a literal: hidden in this SDK, stable platform surface.
        val callIntent =
            Intent(ACTION_CALL_EMERGENCY).apply {
                data = telUri
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        try {
            app.startActivity(callIntent)
            return
        } catch (e: SecurityException) {
            Log.error(TAG, "direct emergency call refused; falling back to dialer", e)
        } catch (e: ActivityNotFoundException) {
            Log.error(TAG, "no handler for direct emergency call; falling back to dialer", e)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "direct emergency call failed; falling back to dialer", e)
        }
        val dialIntent =
            Intent(Intent.ACTION_DIAL).apply {
                data = telUri
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        try {
            app.startActivity(dialIntent)
        } catch (e: SecurityException) {
            Log.error(TAG, "could not open emergency dialer", e)
        } catch (e: ActivityNotFoundException) {
            Log.error(TAG, "no dialer available for emergency call", e)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "emergency dialer launch failed", e)
        }
    }

    /** Broadcast actions and intent factories for [SosActionReceiver]. */
    companion object {
        const val ACTION_MAKE_CALL = "com.vayunmathur.emergency.broadcast.MAKE_EMERGENCY_CALL"
        const val ACTION_CANCEL_COUNTDOWN =
            "com.vayunmathur.emergency.broadcast.CANCEL_EMERGENCY_COUNTDOWN"

        /** `Intent.ACTION_CALL_EMERGENCY`, hidden in this SDK — see placeViaTelecom. */
        private const val ACTION_CALL_EMERGENCY = "android.intent.action.CALL_EMERGENCY"

        /** Settings' emergency-call provider, the `EmergencyActionUtils` literals. */
        private val SETTINGS_EMERGENCY_AUTHORITY: Uri =
            Uri
                .Builder()
                .scheme("content")
                .authority("com.android.settings.emergency")
                .build()
        private const val SETTINGS_MAKE_CALL = "com.android.settings.emergency.MAKE_EMERGENCY_CALL"

        fun makeCallIntent(context: Context): Intent =
            Intent(ACTION_MAKE_CALL).setClass(context, SosActionReceiver::class.java)

        fun makeCallPendingIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                makeCallIntent(context),
                PendingIntent.FLAG_IMMUTABLE,
            )

        fun cancelIntent(context: Context): Intent =
            Intent(ACTION_CANCEL_COUNTDOWN).setClass(context, SosActionReceiver::class.java)

        fun cancelPendingIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                cancelIntent(context),
                PendingIntent.FLAG_IMMUTABLE,
            )

        /** Cancels the scheduled call alarm and stops the countdown service. */
        fun stopCountdown(context: Context) {
            val app = context.applicationContext
            val alarms = app.getSystemService<AlarmManager>()
            try {
                alarms?.cancel(makeCallPendingIntent(app))
            } catch (e: SecurityException) {
                Log.status(TAG, "could not cancel the SOS call alarm", e)
            } catch (e: IllegalStateException) {
                Log.status(TAG, "could not cancel the SOS call alarm", e)
            }
            SosCountdownService.stop(app)
        }
    }
}
