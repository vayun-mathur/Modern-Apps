package com.vayunmathur.passwords.ui

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.Route
import com.vayunmathur.passwords.domain.PasskeyLink
import com.vayunmathur.passwords.domain.link
import com.vayunmathur.passwords.domain.mergeCredentials
import com.vayunmathur.passwords.platform.PasswordsViewModel
import java.util.Date

/** Binds the vault flows to the stateless [PasskeyScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasskeyPage(
    backStack: NavBackStack<Route>,
    id: Long,
    viewModel: PasswordsViewModel,
) {
    val passkeys by viewModel.passkeys.collectAsState()
    val passkey = passkeys.firstOrNull { it.id == id }

    if (passkey == null) {
        return
    }

    val passwords by viewModel.passwords.collectAsState()
    // Resolved through the same merge the list uses, so the two never disagree.
    val linkedSyncId = remember(passwords, passkeys) {
        mergeCredentials(passwords, passkeys).passkeysByPasswordSyncId
            .entries.firstOrNull { (_, list) -> list.any { it.id == id } }?.key
    }
    val linkedTo = passwords.firstOrNull { it.syncId == linkedSyncId }
    val link = passkey.link()
    val messenger = rememberMessenger()
    val passkeyUnlinkedMessage = stringResource(R.string.passkey_unlinked_message)

    val context = LocalContext.current
    val mediumDate = DateFormat.getMediumDateFormat(context)
    val shortTime = DateFormat.getTimeFormat(context)
    val dateFormat = { ms: Long -> mediumDate.format(Date(ms)) + " " + shortTime.format(Date(ms)) }

    PasskeyScreen(
        backStack = backStack,
        passkey = passkey,
        linkedName = linkedTo?.name,
        isDetached = link is PasskeyLink.Detached,
        isManual = link is PasskeyLink.To,
        createdText = dateFormat(passkey.creationTime),
        lastUsedText = dateFormat(passkey.lastUsedTime),
        onDelete = { viewModel.deletePasskey(passkey); backStack.pop() },
        onPickLink = { backStack.add(Route.PasskeyLinkDialog(passkey.id)) },
        onUnlink = {
            viewModel.setPasskeyLink(passkey, PasskeyLink.Detached)
            messenger.show(passkeyUnlinkedMessage)
        },
        onUseAuto = { viewModel.setPasskeyLink(passkey, PasskeyLink.Auto) },
    )
}
