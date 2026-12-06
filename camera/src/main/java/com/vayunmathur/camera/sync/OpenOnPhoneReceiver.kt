package com.vayunmathur.camera.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.camera.platform.AndroidPhoneCameraLauncher
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract

/**
 * Pure decision for the direct open-on-phone broadcast: only this app's
 * action launches, anything else is ignored. Unit-tested without Android.
 */
object OpenOnPhoneHandler {
    /** Broadcast action asking this app to open its Camera on the phone. */
    const val ACTION = "com.vayunmathur.camera.action.OPEN_ON_PHONE"

    /** Conduit appId this app opens under. */
    const val APP_ID = "camera"

    /** True (and [launch] invoked) only for [ACTION]. */
    fun handle(
        action: String?,
        launch: () -> Unit,
    ): Boolean {
        if (action != ACTION) return false
        launch()
        return true
    }

    /** True (and [launch] invoked) only for the shared conduit wake for camera. */
    fun handle(
        action: String?,
        appId: String?,
        launch: () -> Unit,
    ): Boolean {
        if (!OpenOnPhoneContract.shouldHandle(action, appId, APP_ID)) return false
        launch()
        return true
    }
}

/**
 * Direct open-on-phone entry (exported only under the Watch conduit's
 * signature permission, package-addressed by the sender): actually
 * launches the Camera activity. The normal watch path is the conduit
 * OPEN_ON_PHONE op handled by `WearCameraSync`; this receiver is the
 * broadcast form of the same handoff for senders that can address the
 * package but have no conduit message for it.
 */
class OpenOnPhoneReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val launch = { AndroidPhoneCameraLauncher(context.applicationContext).launchCamera() }
        if (OpenOnPhoneHandler.handle(intent.action, launch)) return
        OpenOnPhoneHandler.handle(
            intent.action,
            intent.getStringExtra(OpenOnPhoneContract.EXTRA_APP_ID),
            launch,
        )
    }
}
