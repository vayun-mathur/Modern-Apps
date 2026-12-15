package com.vayunmathur.communicate.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceClient
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceSession
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.launch

/**
 * Account management for the merged inbox: shows the physical SIM line and the Google Voice
 * line, with sign-in / sign-out and the connected GV number.
 */
@Composable
fun AccountsScreen(
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    onRegisterWhatsApp: () -> Unit = {},
    onImportBackup: () -> Unit = {},
    onRegisterSignal: () -> Unit = {},
    onShowRcsStatus: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val signedOutMessage = stringResource(R.string.gv_signed_out)
    val session = remember { GoogleVoiceSession.get(context) }
    val waAccount = rememberWhatsAppAccount()
    val waSignedIn = waAccount.signedIn
    val waNumber = waAccount.number
    val scope = rememberCoroutineScope()
    val signedIn by session.signedInFlow.collectAsState(initial = false)
    val number by session.phoneNumberFlow.collectAsState(initial = null)

    // Fetch the GV number once after sign-in if we don't have it yet.
    androidx.compose.runtime.LaunchedEffect(signedIn, number) {
        if (signedIn && number == null) {
            runCatching { GoogleVoiceClient.get(context).getAccount() }
        }
    }

    val sigAccount = if (com.vayunmathur.communicate.data.signal.SignalFeature.enabled) {
        rememberSignalAccount()
    } else {
        null
    }
    val rcsStatusText = if (com.vayunmathur.communicate.data.rcs.RcsFeature.enabled) {
        rememberRcsStatusText()
    } else {
        null
    }

    AccountsContent(
        gvSignedIn = signedIn,
        gvNumber = number,
        onBack = onBack,
        onGvSignIn = onSignIn,
        onGvSignOut = {
            scope.launch {
                session.signOut()
                AppMessages.show(signedOutMessage)
            }
        },
        showSignal = sigAccount != null,
        signalSignedIn = sigAccount?.signedIn == true,
        signalNumber = sigAccount?.number,
        onRegisterSignal = onRegisterSignal,
        onSignOutSignal = {
            scope.launch {
                sigAccount?.signOut()
                AppMessages.show("Signed out of Signal")
            }
        },
        showRcs = rcsStatusText != null,
        rcsStatusText = rcsStatusText.orEmpty(),
        onShowRcsStatus = onShowRcsStatus,
        showWhatsApp = com.vayunmathur.communicate.data.whatsapp.WhatsAppFeature.enabled,
        waSignedIn = waSignedIn,
        waNumber = waNumber,
        onRegisterWhatsApp = onRegisterWhatsApp,
        onSignOutWhatsApp = {
            scope.launch {
                waAccount.signOut()
                AppMessages.show("Signed out of WhatsApp")
            }
        },
        onImportBackup = onImportBackup,
        onOpenSettings = onOpenSettings,
    )
}

@Composable
internal fun AccountsContent(
    gvSignedIn: Boolean,
    gvNumber: String?,
    onBack: () -> Unit,
    onGvSignIn: () -> Unit,
    onGvSignOut: () -> Unit,
    showSignal: Boolean,
    signalSignedIn: Boolean,
    signalNumber: String?,
    onRegisterSignal: () -> Unit,
    onSignOutSignal: () -> Unit,
    showRcs: Boolean,
    rcsStatusText: String,
    onShowRcsStatus: () -> Unit,
    showWhatsApp: Boolean,
    waSignedIn: Boolean,
    waNumber: String?,
    onRegisterWhatsApp: () -> Unit,
    onSignOutWhatsApp: () -> Unit,
    onImportBackup: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    DetailScaffold(
        title = stringResource(R.string.accounts_title),
        onNavigateBack = onBack,
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            ListItem(
                leadingContent = { IconCall() },
                content = {
                    Text(
                        stringResource(R.string.account_sim),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(bottom = 8.dp)) {
                ListItem(
                    leadingContent = { IconPerson() },
                    content = {
                        Text(
                            stringResource(R.string.account_google_voice),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    supportingContent = {
                        Text(
                            if (gvSignedIn) {
                                gvNumber ?: stringResource(R.string.gv_number_unknown)
                            } else {
                                stringResource(R.string.gv_not_signed_in)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (gvSignedIn) {
                        OutlinedButton(
                            onClick = onGvSignOut,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.gv_sign_out))
                        }
                    } else {
                        Button(onClick = onGvSignIn, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.gv_sign_in))
                        }
                    }
                }
            }
        }

        // Signal primary line (dev-only; hidden in the release variant).
        if (showSignal) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(bottom = 8.dp)) {
                    ListItem(
                        leadingContent = { IconPerson() },
                        content = {
                            Text(
                                stringResource(R.string.account_signal),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(
                                if (signalSignedIn) (signalNumber ?: "Registered") else "Not registered",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (signalSignedIn) {
                            OutlinedButton(
                                onClick = onSignOutSignal,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.gv_sign_out)) }
                        } else {
                            Button(onClick = onRegisterSignal, modifier = Modifier.fillMaxWidth()) {
                                Text("Register")
                            }
                        }
                    }
                }
            }
        }

        // RCS single-registration line (dev-only; hidden in the release variant).
        if (showRcs) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(bottom = 8.dp)) {
                    ListItem(
                        leadingContent = { IconPerson() },
                        content = {
                            Text(
                                stringResource(R.string.account_rcs),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(
                                rcsStatusText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = onShowRcsStatus, modifier = Modifier.fillMaxWidth()) {
                            Text("Status")
                        }
                    }
                }
            }
        }

        // WhatsApp primary line (dev-only; hidden in the release variant).
        if (showWhatsApp) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(bottom = 8.dp)) {
                    ListItem(
                        leadingContent = { IconPerson() },
                        content = {
                            Text(
                                stringResource(R.string.account_whatsapp),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(
                                if (waSignedIn) (waNumber ?: "Registered") else "Not registered",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (waSignedIn) {
                            OutlinedButton(
                                onClick = onSignOutWhatsApp,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.gv_sign_out)) }
                        } else {
                            Button(onClick = onRegisterWhatsApp, modifier = Modifier.fillMaxWidth()) {
                                Text("Register")
                            }
                        }
                        OutlinedButton(onClick = onImportBackup, modifier = Modifier.fillMaxWidth()) {
                            Text("Import backup (.crypt15)")
                        }
                    }
                }
            }
        }
        // Settings entry: call blocking and blocked numbers live on the
        // settings page (#955), not inline here.
        Card(modifier = Modifier.fillMaxWidth()) {
            ListItem(
                content = { Text(stringResource(R.string.settings_title)) },
                supportingContent = { Text(stringResource(R.string.call_blocking_title)) },
                trailingContent = { IconChevronRight() },
                modifier = Modifier.clickable(onClick = onOpenSettings),
            )
        }
    }
}
