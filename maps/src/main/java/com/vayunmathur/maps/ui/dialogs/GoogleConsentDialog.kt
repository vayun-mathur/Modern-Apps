package com.vayunmathur.maps.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.maps.R
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.data.MapPreferences
import com.vayunmathur.maps.platform.MapSettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * First-launch Google services consent, hosted as the
 * `Route.GoogleConsentDialog` destination (`DialogPage()`).
 *
 * Shown once, on the first map open: enabling turns on Google place details
 * (photos, hours, phone/website, popular times) and Street View — the only two
 * features that contact Google. Ratings, review counts and review summaries
 * always come from the offline archive. Disabled (the default) means zero
 * Google traffic: search, pins, routing, traffic, and transit stay fully
 * offline/first-party.
 *
 * Either answer records [MapPreferences.KEY_GOOGLE_CONSENT_ASKED] through
 * [MapSettingsViewModel.setGoogleServices], so the dialog never returns; the
 * choice stays changeable in Settings. ConfirmDialog dismisses itself (its
 * confirm runs onDismiss first), so onConfirm only records the choice.
 */
@Composable
fun GoogleConsentDialog(
    backStack: NavBackStack<Route>,
    settingsViewModel: MapSettingsViewModel,
) {
    // ConfirmDialog dismisses itself (its confirm runs onDismiss first, then
    // onConfirm), so a confirm records disable-then-enable through this
    // onDismiss — the enable write lands last, exactly as the pre-route
    // dialog behaved — while a plain dismiss records only the disable.
    GoogleConsentDialogContent(
        onConfirm = { settingsViewModel.setGoogleServices(true) },
        onDismiss = {
            settingsViewModel.setGoogleServices(false)
            backStack.pop()
        },
    )
}

/** The stateless consent prompt, rendered directly by screenshot captures and tests. */
@Composable
internal fun GoogleConsentDialogContent(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.google_consent_title),
        message = stringResource(R.string.google_consent_message),
        confirmLabel = stringResource(R.string.google_consent_enable),
        dismissLabel = stringResource(R.string.google_consent_disable),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/** True when the first-launch consent dialog still needs to be shown. */
fun shouldShowGoogleConsent(ds: DataStoreUtils): Boolean =
    !ds.getBoolean(MapPreferences.KEY_GOOGLE_CONSENT_ASKED, false)

/** Synchronous gate for non-composable call sites: defaults to off. */
fun googleServicesEnabled(ds: DataStoreUtils): Boolean =
    ds.getBoolean(
        MapPreferences.KEY_GOOGLE_SERVICES,
        MapPreferences.DEFAULT_GOOGLE_SERVICES,
    )

private val consentWriteScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Record an explicit choice without going through the ViewModel (tests, previews). */
fun recordGoogleConsent(ds: DataStoreUtils, enabled: Boolean) {
    consentWriteScope.launch {
        try {
            ds.setBoolean(MapPreferences.KEY_GOOGLE_SERVICES, enabled)
            ds.setBoolean(MapPreferences.KEY_GOOGLE_CONSENT_ASKED, true)
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            Log.error("GoogleConsent", "failed to persist consent choice", expected)
        }
    }
}
