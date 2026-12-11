package com.vayunmathur.parentalcontrols.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.parentalcontrols.MainActivity
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.data.ParentPin
import com.vayunmathur.parentalcontrols.intents.ParentalControlsIntentContract

/**
 * Where `android.app.supervision.action.INSTALL_SUPERVISION_APP` lands.
 *
 * **It draws nothing.** Settings looks for an activity answering that action so it can show the
 * Parental controls entry on a device where the supervision app still needs installing, and it is
 * the second half of `TopLevelSupervisionPreferenceController`'s availability test - without it,
 * the row is hidden until supervision is already on, which is a chicken and egg. On MAOS the app
 * is preinstalled, so there is nothing to install and nothing to explain: the honest response is
 * to hand straight to the platform's own setup flow.
 *
 * A screen here would be a dead end. Every control - the PIN, schedules, app limits, content
 * filters - lives in the navigation host, so anything drawn in this activity could only tell
 * the user to go back to where they already were. When no PIN exists yet, the host is
 * started at its PIN-setup destination first (behind the platform flow started below).
 */
class SetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ParentalControlsIntentContract.isValidSetupIntent(intent)) {
            finish()
            return
        }
        // Imposed enforcement always has a gatekeeper: before the platform setup flow runs,
        // make sure a parent PIN exists. First run lands on PIN creation; afterwards the
        // platform flow proceeds as before.
        if (!ParentPin.get(this).isSet()) {
            ExternalIntents.launch(this, MainActivity.pinSetupIntent(this))
        }
        val enable =
            Intent(ParentalControlsIntentContract.ACTION_ENABLE_SUPERVISION).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ExternalIntents.launch(
            context = this,
            intent = enable,
            failureMessage = getString(R.string.setup_unavailable),
        )
        finish()
    }
}
