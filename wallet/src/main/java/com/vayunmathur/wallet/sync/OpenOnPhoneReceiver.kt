package com.vayunmathur.wallet.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.wallet.MainActivity
import com.vayunmathur.wallet.intents.LaunchIntentContract
import com.vayunmathur.wallet.platform.FormFactor

/** Pure open-on-phone decision; unit-testable without Android types. */
object OpenOnPhoneHandler {
    const val APP_ID: String = "wallet"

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
 * Manifest wake for the watch "Open on phone" action: launches the main
 * activity as a new task (deep-linking to the pass when an id is carried),
 * so the action works with no phone process running first.
 */
class OpenOnPhoneReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (FormFactor.isWatch(context)) return
        OpenOnPhoneHandler.handle(intent.action, intent.getStringExtra(OpenOnPhoneContract.EXTRA_APP_ID)) {
            val rawId = intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID)?.trim().orEmpty()
            val validatedId = if (LaunchIntentContract.isValidPassId(rawId)) rawId else ""
            OpenOnPhoneLauncher.launch(
                context.applicationContext,
                MainActivity::class.java,
                validatedId,
            )
        }
    }
}
