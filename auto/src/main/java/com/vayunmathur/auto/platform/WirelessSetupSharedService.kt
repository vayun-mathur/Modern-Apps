package com.vayunmathur.auto.platform

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.vayunmathur.auto.intents.AutoEntryIntents
import com.vayunmathur.auto.network.WifiDirectConnector
import com.vayunmathur.library.log.Log

/**
 * Shared wireless-setup service: owns the Bluetooth-then-WiFi bring-up the
 * head unit triggers. One-shot: delegates to [WifiDirectConnector] and stops
 * itself via [stopSelf].
 */
class WirelessSetupSharedService : Service() {
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val rawMac = intent?.getStringExtra(EXTRA_BT_ADDRESS)
        val mac = AutoEntryIntents.sanitizeBluetoothAddress(rawMac)
        if (mac != null) {
            Log.status(TAG, "wireless setup for associated head unit $mac")
            WifiDirectConnector.startFromAssociation(this, mac)
        } else {
            if (!rawMac.isNullOrBlank()) {
                Log.status(TAG, "ignoring malformed BT MAC in wireless setup; using stand-in path")
            } else {
                Log.status(TAG, "wireless setup without an association; tap stand-in path")
            }
            WifiDirectConnector.start(this)
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        // Explicit no-op-with-comment: wireless setup is a start-action, not
        // a binder -- a head-unit bind expecting one is safely rejected.
        Log.status(TAG, "wireless-setup bind rejected (start-action service, no binder)")
        return null
    }

    /** Extras and constants for [WirelessSetupSharedService]. */
    companion object {
        /** Optional CDM-associated BT MAC; absent means the tap stand-in path. */
        const val EXTRA_BT_ADDRESS = "com.vayunmathur.auto.EXTRA_BT_ADDRESS"

        private const val TAG = "MaAuto.WirelessSetup"
    }
}
