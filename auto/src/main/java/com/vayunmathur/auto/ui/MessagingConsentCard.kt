package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.MessagingPrefs
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.SpecialAccess
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger

/**
 * Gates message mirroring on two switches: the in-app consent and the system
 * notification-listener binding. Both must be on before a notification reaches
 * the car; either off means fail-closed silence. Navigation failures report on
 * the shared snackbar host -- never a Toast.
 */
@Composable
fun MessagingConsentCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val settingsUnavailableMessage = stringResource(R.string.messaging_settings_unavailable)
    var listenerGranted by rememberSaveable { mutableStateOf(SpecialAccess.hasNotificationListener(context)) }
    var consented by rememberSaveable { mutableStateOf(MessagingPrefs.isMirroringConsented(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    consented = MessagingPrefs.isMirroringConsented(context)
                    listenerGranted = SpecialAccess.hasNotificationListener(context)
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    MessagingConsentCard(
        consented = consented,
        listenerGranted = listenerGranted,
        onConsentedChange = {
            consented = it
            MessagingPrefs.setMirroringConsented(context, it)
            // Re-read the system gate: the user may have revoked it
            // in settings since this screen was composed.
            listenerGranted = SpecialAccess.hasNotificationListener(context)
        },
        onOpenSettings = {
            runCatching {
                SpecialAccess.requestNotificationListener(context)
            }.onFailure { err ->
                Log.status(TAG, "could not open notification listener settings", err)
                messenger.show(settingsUnavailableMessage)
            }
        },
        modifier = modifier,
    )
}

/** Stateless messaging-consent card for direct rendering and screenshot previews. */
@Composable
fun MessagingConsentCard(
    consented: Boolean,
    listenerGranted: Boolean,
    onConsentedChange: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            SettingsSection(title = stringResource(R.string.messaging_headline)) {
                SettingsSwitchRow(
                    title = stringResource(R.string.messaging_consent),
                    checked = consented,
                    onCheckedChange = onConsentedChange,
                    supportingText =
                        stringResource(
                            if (consented) {
                                R.string.messaging_consent_on
                            } else {
                                R.string.messaging_consent_off
                            },
                        ),
                )
                ListItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.messaging_listener),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    supportingContent = {
                        Text(
                            stringResource(
                                if (listenerGranted) {
                                    R.string.messaging_listener_granted
                                } else {
                                    R.string.messaging_listener_missing
                                },
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    },
                    trailingContent = {
                        if (listenerGranted) {
                            OutlinedButton(
                                onClick = onOpenSettings,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.messaging_open_settings))
                            }
                        } else {
                            Button(
                                onClick = onOpenSettings,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.messaging_open_settings))
                            }
                        }
                    },
                )
            }
        }
    }
}

private const val TAG = "MaAuto.MessagingCard"
