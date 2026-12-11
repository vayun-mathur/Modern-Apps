package com.vayunmathur.globalesim.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.vayunmathur.globalesim.domain.sanitizeCheckoutUrl
import com.vayunmathur.library.log.Log

private const val TAG = "CheckoutLauncher"

/**
 * Validates and launches a hosted crypto checkout URL in an external browser.
 * Returns true if the activity launched, false if the URL was rejected or no
 * browser could safely handle the intent (never logs the URL itself).
 */
fun openCryptoCheckout(
    context: Context,
    url: String,
): Boolean {
    val safeUrl = sanitizeCheckoutUrl(url)
    if (safeUrl == null) {
        Log.error(TAG, "Refused to open invalid crypto checkout URL")
        return false
    }
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, safeUrl.toUri()))
        true
    } catch (expected: ActivityNotFoundException) {
        Log.error(TAG, "No browser available for crypto checkout", expected)
        false
    } catch (expected: SecurityException) {
        Log.error(TAG, "Denied launching crypto checkout", expected)
        false
    }
}
