package com.vayunmathur.fooddelivery.platform

import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import com.vayunmathur.fooddelivery.domain.ExternalUrls
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages

/**
 * Opens validated public `https://` URLs (hosted checkout `continueUrl` and external
 * live-tracking links) in a Custom Tab or external browser via [ExternalIntents.launch].
 *
 * Never loads third-party merchant pages inside `:fooddelivery`'s process, keeping card
 * handling out of the app and preserving the strict first-party network security lock.
 */
object BrowserHandoff {
    /** Test seam for intercepting external URL launches in Robolectric/Compose tests. */
    internal var launcherForTest: ((Context, String) -> Boolean)? = null

    fun openExternalHttps(
        context: Context,
        url: String,
        invalidMessage: String = "Checkout link unavailable",
        noBrowserMessage: String = "No browser app found",
    ): Boolean {
        val safeUrl = ExternalUrls.httpsUrl(url)
        if (safeUrl == null) {
            AppMessages.show(invalidMessage)
            return false
        }
        launcherForTest?.let { return it(context, safeUrl) }
        val uri = safeUrl.toUri()
        val params = CustomTabColorSchemeParams.Builder().build()
        val customTabIntent =
            CustomTabsIntent
                .Builder()
                .setDefaultColorSchemeParams(params)
                .setShowTitle(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .build()
                .intent
                .apply {
                    data = uri
                    addCategory(Intent.CATEGORY_BROWSABLE)
                }
        return ExternalIntents.launch(context, customTabIntent, failureMessage = noBrowserMessage)
    }
}
