package com.vayunmathur.communicate.ui

import android.Manifest
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.acceptSignalIdentity
import com.vayunmathur.communicate.data.loadSmsMessagesMerged
import com.vayunmathur.communicate.data.signalPendingIdentityChange
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Conversation pane content: Signal safety-number and RCS
 * encryption banners, and the message list behind its permission gates.
 * (The poll composer is the `PollComposerDialog` route, pushed over this.)
 * Extracted from [ConversationScreen] to keep that file under the length
 * limit. Behavior identical — only moved.
 */
@Composable
fun ConversationBody(
    padding: PaddingValues,
    line: CommunicateLine,
    remoteId: String?,
    address: String,
    refresh: Int,
    onRefresh: () -> Unit,
    thread: SmsThread,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val safetyNumberFailedMessage = stringResource(R.string.signal_safety_number_accept_failed)
    // A changed Signal identity key blocks sending until the user verifies it, so the warning has to
    // be in front of them here rather than only in a notification.
    var safetyNumber by remember(remoteId, address) { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(line, remoteId, address, refresh) {
        safetyNumber = if (line == CommunicateLine.Signal) {
            try {
                CommunicateRepository.signalPendingIdentityChange(context, remoteId, address)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                Log.status("ConversationBody", "Failed checking Signal pending identity change", error)
                null
            }
        } else {
            null
        }
    }
    Column(
        modifier = Modifier
            .padding(padding)
            .fillMaxSize(),
    ) {
        safetyNumber?.let { (number, keyHex) ->
            SafetyNumberBanner(
                safetyNumber = number,
                onAccept = {
                    scope.launch {
                        val ok = CommunicateRepository.acceptSignalIdentity(context, remoteId, address, keyHex)
                        if (ok) {
                            safetyNumber = null
                            onRefresh()
                        } else {
                            AppMessages.show(safetyNumberFailedMessage)
                        }
                    }
                },
            )
        }
        RcsEncryptionBanner(
            line = line,
            remoteId = remoteId,
            address = address,
            refresh = refresh,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            // Google Voice threads don't require the default-SMS role or READ_SMS; only SIM does.
            if (line == CommunicateLine.GoogleVoice) {
                MessagesList(PaddingValues(0.dp), refresh) {
                    CommunicateRepository.loadSmsMessagesMerged(context, thread)
                }
            } else {
                DefaultSmsGate(modifier = Modifier.fillMaxSize()) { roleRevision ->
                    PermissionGate(
                        permission = Manifest.permission.READ_SMS,
                        message = stringResource(R.string.permission_sms_message),
                        modifier = Modifier.fillMaxSize(),
                    ) { permissionRevision ->
                        val messages = androidx.compose.runtime.produceState<List<com.vayunmathur.communicate.data.SmsMessage>?>(
                            initialValue = null,
                            thread.threadId,
                            roleRevision,
                            permissionRevision,
                            refresh,
                        ) {
                            value = withContext(Dispatchers.IO) { CommunicateRepository.loadSmsMessagesMerged(context, thread) }
                        }
                        MessagesContent(PaddingValues(0.dp), messages.value)
                    }
                }
            }
        }
    }
}
