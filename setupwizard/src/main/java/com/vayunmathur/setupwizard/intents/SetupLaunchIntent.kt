package com.vayunmathur.setupwizard.intents

import android.content.Intent

/**
 * Validated launch contract for exported [com.vayunmathur.setupwizard.MainActivity].
 *
 * The platform launches the wizard as the unprovisioned `HOME` / `SETUP_WIZARD` activity. All
 * caller-supplied extras are deliberately ignored so untrusted callers cannot alter step order,
 * skip the bootloader warning, or override system settings.
 */
data class SetupLaunchRequest(
    val action: String?,
    val isSetupWizardLaunch: Boolean,
)

/**
 * Parses incoming launch intents for [com.vayunmathur.setupwizard.MainActivity] into a typed
 * [SetupLaunchRequest] without reading untrusted extras.
 */
object SetupLaunchIntent {
    private const val CATEGORY_SETUP_WIZARD = "android.intent.category.SETUP_WIZARD"

    fun parse(intent: Intent?): SetupLaunchRequest {
        val action = intent?.action?.takeIf { it == Intent.ACTION_MAIN }
        val categories = intent?.categories.orEmpty()
        val isSetupWizardLaunch =
            action == Intent.ACTION_MAIN &&
                (CATEGORY_SETUP_WIZARD in categories || Intent.CATEGORY_HOME in categories)
        return SetupLaunchRequest(
            action = action,
            isSetupWizardLaunch = isSetupWizardLaunch,
        )
    }
}
