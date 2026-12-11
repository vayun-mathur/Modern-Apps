package com.vayunmathur.auto.platform

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.vayunmathur.auto.intents.AutoEntryIntents
import com.vayunmathur.auto.intents.AutoEntryIntents.StartupCommand
import com.vayunmathur.auto.network.UsbConnector
import com.vayunmathur.auto.service.ProjectionService
import com.vayunmathur.library.log.Log

/**
 * Head-unit startup chain (`BT_START`, `START_USB_PROJECTION`,
 * `CAR_STARTUP_NOTIFICATION`): the head unit announcing itself starts the
 * phone side without the app being open.
 *
 * Exported for the system/head-unit flow and guarded in the manifest by the
 * `signature|privileged` `START_PROJECTION_CHAIN` permission. One-shot: stops
 * itself via [stopSelf] after dispatching each command.
 */
class CarStartupService : Service() {
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when (AutoEntryIntents.parseStartupCommand(intent)) {
            StartupCommand.BT_START -> {
                Log.status(TAG, "BT_START; ensuring the projection listener is up")
                ProjectionService.start(this)
            }
            StartupCommand.START_USB_PROJECTION -> {
                Log.status(TAG, "START_USB_PROJECTION; force-starting USB bring-up")
                UsbConnector.forceStart(this)
                ProjectionService.start(this)
            }
            StartupCommand.CAR_STARTUP_NOTIFICATION -> {
                Log.status(TAG, "CAR_STARTUP_NOTIFICATION; starting the projection listener")
                ProjectionService.start(this)
            }
            null -> Log.debug(TAG, "startup service without a chain action; ignoring")
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        // Explicit no-op-with-comment: the startup chain is start-actions,
        // not a binder -- a head-unit bind expecting one is safely rejected.
        Log.status(TAG, "startup bind rejected (start-action service, no binder)")
        return null
    }

    /** Startup actions and constants for [CarStartupService]. */
    companion object {
        /** Wireless head unit announcing over Bluetooth. */
        const val ACTION_BT_START = "com.vayunmathur.auto.BT_START"

        /** Wired head unit asking for projection without a fresh attach. */
        const val ACTION_START_USB_PROJECTION = "com.vayunmathur.auto.START_USB_PROJECTION"

        /** Head-unit startup notification. */
        const val ACTION_CAR_STARTUP_NOTIFICATION = "com.vayunmathur.auto.CAR_STARTUP_NOTIFICATION"

        private const val TAG = "MaAuto.Startup"
    }
}
