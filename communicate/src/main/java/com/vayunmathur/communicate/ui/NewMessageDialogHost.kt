package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.createEncryptedRcsGroup
import com.vayunmathur.communicate.data.createSignalGroup
import com.vayunmathur.communicate.data.createWhatsAppGroup
import com.vayunmathur.communicate.data.getOrCreateSmsGroupThreadId
import com.vayunmathur.communicate.data.getOrCreateSmsThreadId
import com.vayunmathur.communicate.data.isWhatsAppConnected
import com.vayunmathur.communicate.data.stableThreadId
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Host for the [com.vayunmathur.communicate.Route.NewMessageDialog]
 * destination: owns the line choices and the compose / create-group side
 * effects behind [NewMessagePicker]. Extracted from `MessagesScreen` when
 * the picker became a dialog route — picking a recipient pops the dialog
 * (via [onDismiss]) and opens the thread (via [onOpenThread]).
 */
@Composable
fun NewMessageDialogHost(
    onDismiss: () -> Unit,
    onOpenThread: (SmsThread) -> Unit,
) {
    val context = LocalContext.current
    val rcsEncryptedFailedMessage = stringResource(R.string.rcs_encrypted_failed)
    val lineChoices = rememberLineChoices()
    val scope = rememberCoroutineScope()
    NewMessagePicker(
        choices = lineChoices,
        onDismiss = onDismiss,
        onCompose = { choice, number ->
            onDismiss()
            val sim = choice as? com.vayunmathur.communicate.data.LineChoice.Sim
            val threadId = if (sim != null) {
                CommunicateRepository.getOrCreateSmsThreadId(context, number)
                    ?: CommunicateRepository.stableThreadId(number)
            } else {
                CommunicateRepository.stableThreadId(number)
            }
            onOpenThread(
                SmsThread(
                    threadId = threadId,
                    address = number,
                    displayName = null,
                    snippet = "",
                    timestampMillis = System.currentTimeMillis(),
                    unreadCount = 0,
                    line = choice.category,
                    remoteId = null,
                    subscriptionId = sim?.subscriptionId,
                ),
            )
        },
        onCreateGroup = { choice, subject, contacts, encrypted ->
            onDismiss()
            scope.launch {
                when (choice.category) {
                    CommunicateLine.WhatsApp -> {
                        if (!CommunicateRepository.isWhatsAppConnected()) {
                            AppMessages.show(
                                "WhatsApp isn't connected — the number may be logged out or banned. " +
                                    "Re-register in Accounts.",
                            )
                            return@launch
                        }
                        val groupJid = withContext(Dispatchers.IO) {
                            CommunicateRepository.createWhatsAppGroup(context, subject, contacts)
                        }
                        if (groupJid == null) {
                            AppMessages.show("Couldn't create the group (server rejected it)")
                        } else {
                            onOpenThread(
                                SmsThread(
                                    threadId = CommunicateRepository.stableThreadId(groupJid),
                                    address = groupJid,
                                    displayName = subject.ifBlank { null },
                                    snippet = "",
                                    timestampMillis = System.currentTimeMillis(),
                                    unreadCount = 0,
                                    line = CommunicateLine.WhatsApp,
                                    remoteId = groupJid,
                                    isGroup = true,
                                    participants = contacts,
                                    groupTitle = subject.ifBlank { null },
                                ),
                            )
                        }
                    }
                    CommunicateLine.Signal -> {
                        val groupId = withContext(Dispatchers.IO) {
                            CommunicateRepository.createSignalGroup(context, subject, contacts)
                        }
                        if (groupId == null) {
                            AppMessages.show("Couldn't create the Signal group (server rejected it)")
                        } else {
                            onOpenThread(
                                SmsThread(
                                    threadId = CommunicateRepository.stableThreadId(groupId),
                                    address = groupId,
                                    displayName = subject.ifBlank { null },
                                    snippet = "",
                                    timestampMillis = System.currentTimeMillis(),
                                    unreadCount = 0,
                                    line = CommunicateLine.Signal,
                                    remoteId = groupId,
                                    isGroup = true,
                                    participants = contacts,
                                    groupTitle = subject.ifBlank { null },
                                ),
                            )
                        }
                    }
                    CommunicateLine.Sim -> {
                        val sim = choice as? com.vayunmathur.communicate.data.LineChoice.Sim
                        val groupThreadId = withContext(Dispatchers.IO) {
                            CommunicateRepository.getOrCreateSmsGroupThreadId(context, contacts)
                        }
                        if (groupThreadId == null) {
                            AppMessages.show("Couldn't create the group thread")
                        } else {
                            onOpenThread(
                                SmsThread(
                                    threadId = groupThreadId,
                                    address = contacts.joinToString(", "),
                                    displayName = subject.ifBlank { null },
                                    snippet = "",
                                    timestampMillis = System.currentTimeMillis(),
                                    unreadCount = 0,
                                    line = CommunicateLine.Sim,
                                    remoteId = null,
                                    subscriptionId = sim?.subscriptionId,
                                    isGroup = true,
                                    participants = contacts,
                                    groupTitle = subject.ifBlank { null },
                                ),
                            )
                        }
                    }
                    CommunicateLine.Rcs -> {
                        val groupId = "rcs-group:${contacts.sorted().joinToString(",")}"
                        val thread = SmsThread(
                            threadId = CommunicateRepository.stableThreadId(groupId),
                            address = groupId,
                            displayName = subject.ifBlank { null },
                            snippet = "",
                            timestampMillis = System.currentTimeMillis(),
                            unreadCount = 0,
                            line = CommunicateLine.Rcs,
                            remoteId = groupId,
                            isGroup = true,
                            participants = contacts,
                            groupTitle = subject.ifBlank { null },
                        )
                        if (encrypted &&
                            com.vayunmathur.communicate.data.rcs.RcsFeature.enabled &&
                            isRcsMlsAvailable()
                        ) {
                            val ok = withContext(Dispatchers.IO) {
                                CommunicateRepository.createEncryptedRcsGroup(context, groupId, contacts)
                            }
                            if (!ok) {
                                AppMessages.show(rcsEncryptedFailedMessage)
                            }
                        } else if (com.vayunmathur.communicate.data.rcs.RcsFeature.enabled) {
                            withContext(Dispatchers.IO) {
                                hostRcsGroupFocus(groupId, subject, contacts)
                            }
                        }
                        onOpenThread(thread)
                    }
                    else -> AppMessages.show("Groups aren't supported on this line")
                }
            }
        },
    )
}
