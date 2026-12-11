package com.vayunmathur.todo.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.todo.intents.LaunchIntentContract
import com.vayunmathur.todo.platform.FormFactor

/**
 * Decides whether an incoming intent is this app's open-on-phone wake and,
 * if so, invokes [launch]. Pure (no Android types) so the decision is
 * unit-tested at the shared seam; the receiver below supplies the values.
 */
object OpenOnPhoneHandler {
    /** Conduit appId this app opens under (first segment of its conduit paths). */
    const val APP_ID: String = "todo"

    /** True (and [launch] invoked) only for this app's open-on-phone wake. */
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
 * Manifest wake for the watch "Open on phone" button: the phone Watch
 * conduit host fires [OpenOnPhoneContract.ACTION] (signature permission
 * [OpenOnPhoneContract.PERMISSION], package-addressed to this app) when a
 * watch open request arrives while this app has no live conduit
 * registration. This receiver launches the main activity as a new task, so
 * the button works with no phone process running first. A request that
 * arrives while the app's sync is registered is handled by that sync's
 * message listener instead and never reaches this receiver.
 */
class OpenOnPhoneReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (FormFactor.isWatch(context)) return
        OpenOnPhoneHandler.handle(
            intent.action,
            intent.getStringExtra(OpenOnPhoneContract.EXTRA_APP_ID),
        ) {
            val entityId = LaunchIntentContract.sanitizeSyncId(
                intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID),
            ).orEmpty()
            OpenOnPhoneLauncher.launch(
                context.applicationContext,
                com.vayunmathur.todo.MainActivity::class.java,
                entityId,
            )
        }
    }
}
