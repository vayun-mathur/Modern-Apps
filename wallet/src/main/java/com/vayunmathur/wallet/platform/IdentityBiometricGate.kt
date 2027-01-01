package com.vayunmathur.wallet.platform

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/** Device capability for biometric or device-credential authentication. */
enum class DeviceAuthCapability {
    /** Device has strong biometrics or a screen lock credential enrolled. */
    AVAILABLE,

    /** Device has no biometric or screen lock enrolled — Identity unlocks gracefully. */
    NONE_ENROLLED,
}

private const val ALLOWED_AUTHENTICATORS =
    BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL

/** Checks whether [context] can authenticate with strong biometrics or device credential. */
fun checkDeviceAuthCapability(context: Context): DeviceAuthCapability {
    val status = BiometricManager.from(context).canAuthenticate(ALLOWED_AUTHENTICATORS)
    return if (status == BiometricManager.BIOMETRIC_SUCCESS) {
        DeviceAuthCapability.AVAILABLE
    } else {
        DeviceAuthCapability.NONE_ENROLLED
    }
}

/** Walks a [ContextWrapper] chain to find the hosting [FragmentActivity], if any. */
fun Context.findFragmentActivity(): FragmentActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is FragmentActivity) return current
        current = current.baseContext
    }
    return current as? FragmentActivity
}

/**
 * Prompts the system [BiometricPrompt] using `BIOMETRIC_STRONG or DEVICE_CREDENTIAL`
 * to unlock the Identity tab.
 */
fun authenticateIdentityAccess(
    activity: FragmentActivity,
    title: String,
    subtitle: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit,
) {
    val executor = ContextCompat.getMainExecutor(activity)
    val callback =
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(
                errorCode: Int,
                errString: CharSequence,
            ) {
                if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                    errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                ) {
                    onError(errString.toString())
                }
            }
        }
    val prompt = BiometricPrompt(activity, executor, callback)
    val info =
        BiometricPrompt.PromptInfo
            .Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
            .build()
    prompt.authenticate(info)
}
