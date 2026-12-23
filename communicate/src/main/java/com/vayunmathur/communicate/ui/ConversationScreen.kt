package com.vayunmathur.communicate.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateAttachment
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.LineChoice
import com.vayunmathur.communicate.data.ResolvedContact
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.canSendPoll
import com.vayunmathur.communicate.data.canShareContact
import com.vayunmathur.communicate.data.findContactName
import com.vayunmathur.communicate.data.isDialablePhoneAddress
import com.vayunmathur.communicate.data.resolveContact
import com.vayunmathur.communicate.data.sendMessage
import com.vayunmathur.communicate.data.shareContact
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ConversationScreen(
    threadId: Long,
    address: String,
    line: CommunicateLine,
    remoteId: String?,
    subscriptionId: Int? = null,
    isGroup: Boolean = false,
    participants: List<String> = emptyList(),
    groupTitle: String? = null,
    /** Shared text/attachments seeding the composer (Direct Share); empty for a plain open. */
    initialDraft: String = "",
    initialAttachmentUris: List<String> = emptyList(),
    onBack: () -> Unit,
    onOpenRcsVerify: (String) -> Unit = {}, onOpenRcsGroupMembers: (String) -> Unit = {},
    onOpenPollComposer: () -> Unit = {},
    onDeleteConversationRequest: () -> Unit = {},
) {
    val context = LocalContext.current
    val simLineLabel = stringResource(R.string.account_sim)
    val contactShareFailedMessage = stringResource(R.string.contact_share_failed)
    val conversationTitleLabel = stringResource(R.string.conversation_title)
    val gvSendFailedMessage = stringResource(R.string.gv_send_failed)
    val sendFailedMessage = stringResource(R.string.send_failed)
    val pickerUnavailableMessage = stringResource(R.string.picker_unavailable)
    val scope = rememberCoroutineScope()
    // Contextual notification ask (todo/files pattern: system request only at first
    // use, never on first frame): after the first successful send the user has shown
    // messages matter to them, so ask once there and persist that we asked.
    val notificationsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}
    // The send below only flips this flag; the ask itself runs in a
    // LaunchedEffect (the cast/email/taxi/fooddelivery pattern), so it can
    // only run while this composition — and therefore the launcher's
    // registration — is alive. Launching directly from the send-success
    // coroutine instead could outlive the composition: rememberCoroutineScope
    // cancellation is cooperative, and a send resuming off the main thread
    // raced unregistering the launcher (observed crashing the Y2 screen
    // tests with "unregistered ActivityResultLauncher"). The ask is
    // best-effort, so any residual unregistered state skips it silently
    // rather than crashing a successful send.
    var notificationsAskRequested by remember { mutableStateOf(false) }
    LaunchedEffect(notificationsAskRequested) {
        if (!notificationsAskRequested) return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val alreadyAsked = runCatching {
                val prefs = context.getSharedPreferences(
                    "communicate_notifications", Context.MODE_PRIVATE,
                )
                val asked = prefs.getBoolean("has_asked_notifications", false)
                if (!asked) prefs.edit().putBoolean("has_asked_notifications", true).apply()
                asked
            }.getOrDefault(false)
            if (!alreadyAsked && ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                runCatching {
                    notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
    var draft by rememberSaveable(threadId, initialDraft) { mutableStateOf(initialDraft) }
    var selectedAttachmentUris by rememberSaveable(threadId, initialAttachmentUris) {
        mutableStateOf(initialAttachmentUris)
    }
    val selectedAttachments by produceState(
        initialValue = emptyList<CommunicateAttachment>(),
        selectedAttachmentUris,
    ) {
        value = if (selectedAttachmentUris.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) { resolveAttachments(context, selectedAttachmentUris) }
        }
    }
    // Bumped after a send to re-fetch the thread.
    var refresh by remember(threadId) { mutableIntStateOf(0) }
    var isSending by remember(threadId, address, remoteId) { mutableStateOf(false) }
    val lineChoices = rememberLineChoices()
    val fixedLineChoice = remember(line, subscriptionId, lineChoices) {
        when (line) {
            CommunicateLine.GoogleVoice -> LineChoice.GoogleVoice
            CommunicateLine.WhatsApp -> LineChoice.WhatsApp
            CommunicateLine.Signal -> LineChoice.Signal
            CommunicateLine.Rcs -> LineChoice.Rcs
            CommunicateLine.Sim -> lineChoices
                .filterIsInstance<LineChoice.Sim>()
                .firstOrNull { subscriptionId == null || it.subscriptionId == subscriptionId }
                ?: LineChoice.Sim(subscriptionId ?: -1, simLineLabel)
        }
    }
    // Contact picker, offered only on lines that support it. (The poll
    // composer is a dialog route, opened via onOpenPollComposer.)
    val contactPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickContact(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val shared = withContext(Dispatchers.IO) { readSharedContact(context, uri) }
            if (shared == null) {
                AppMessages.show(contactShareFailedMessage)
                return@launch
            }
            val ok = CommunicateRepository.shareContact(
                context = context,
                line = line,
                conversationId = remoteId ?: address,
                contact = shared,
            )
            if (!ok) AppMessages.show(contactShareFailedMessage)
        }
    }

    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        selectedAttachmentUris = uris.map { it.toString() }
    }
    val thread = remember(threadId, address, line, remoteId, isGroup, participants, groupTitle) {
        SmsThread(
            threadId = threadId,
            address = address,
            displayName = null,
            snippet = "",
            timestampMillis = 0,
            unreadCount = 0,
            line = line,
            remoteId = remoteId,
            isGroup = isGroup,
            participants = participants,
            groupTitle = groupTitle,
        )
    }
    val contact by produceState(ResolvedContact.EMPTY, address, rememberResumeRevision()) {
        value = withContext(Dispatchers.IO) { CommunicateRepository.resolveContact(context, address) }
    }
    val title = contact.displayName ?: address.ifBlank { conversationTitleLabel }
    val canOpenContact = !isGroup && participants.size <= 1 &&
        (contact.lookupUri != null || isDialablePhoneAddress(address))
    // For groups, resolve a "Alice, Bob +N" subtitle from the participant addresses (contact names
    // where available). Cheap: runs once off the main thread.
    val groupSubtitle = produceState<String?>(initialValue = null, isGroup, participants) {
        if (!isGroup || participants.isEmpty()) {
            value = null
        } else {
            value = withContext(Dispatchers.IO) {
                val names = participants.take(3).map { p ->
                    CommunicateRepository.findContactName(context, p) ?: p
                }
                val extra = participants.size - names.size
                if (extra > 0) names.joinToString(", ") + " +$extra" else names.joinToString(", ")
            }
        }
    }

    // Per-line mark-read dispatch + foreground polling (no realtime channel
    // yet on GV/WhatsApp/Signal). Extracted to keep this file under the limit.
    ConversationReadEffects(
        context = context,
        line = line,
        threadId = threadId,
        remoteId = remoteId,
        address = address,
        onRefreshTick = { refresh++ },
    )

    // RCS peer typing indicator (§4.1): collect the typing flow for 1:1
    // threads (keyed by sender E.164 = remoteId/address).
    val isPeerTyping = rememberRcsPeerTyping(line, isGroup, remoteId, address)

    AppScaffold(
        title = {
            ConversationTitle(
                threadId = threadId,
                isGroup = isGroup,
                groupTitle = groupTitle,
                title = title,
                groupSubtitle = groupSubtitle.value,
                address = address,
                line = line,
                isPeerTyping = isPeerTyping,
                onOpenContact = if (canOpenContact) {
                    { ContactIntents.openContact(context, scope, contact.lookupUri, address) }
                } else {
                    null
                },
            )
        },
        onNavigateBack = onBack,
        actions = {
            ConversationActions(
                threadId = threadId,
                address = address,
                line = line,
                remoteId = remoteId,
                isGroup = isGroup,
                participants = participants,
                groupTitle = groupTitle,
                isUnknownContact = contact.isUnknownContact,
                onBack = onBack,
                onOpenRcsVerify = onOpenRcsVerify,
                onOpenRcsGroupMembers = onOpenRcsGroupMembers,
                onDeleteConversationRequest = onDeleteConversationRequest,
            )
        },
        bottomBar = {
            ComposeSmsRow(
                draft = draft,
                onDraftChange = {
                    draft = it
                    // Outbound typing (§4.1): throttled active/idle reports
                    // on the RCS 1:1 line only.
                    scope.sendRcsTyping(line, isGroup, remoteId, address, it)
                },
                attachments = selectedAttachments,
                // Media and documents both: every line's send path already accepts an arbitrary content type,
                // only this filter was stopping documents from being picked.
                onAttachMedia = {
                    runCatching { attachmentPicker.launch(arrayOf("image/*", "video/*")) }.onFailure { error ->
                        Log.status("ConversationScreen", "Media picker unavailable", error)
                        AppMessages.show(pickerUnavailableMessage)
                    }
                },
                onAttachFile = {
                    runCatching { attachmentPicker.launch(arrayOf("*/*")) }.onFailure { error ->
                        Log.status("ConversationScreen", "File picker unavailable", error)
                        AppMessages.show(pickerUnavailableMessage)
                    }
                },
                onCreatePoll = if (CommunicateRepository.canSendPoll(line)) {
                    onOpenPollComposer
                } else {
                    null
                },
                onShareContact = if (CommunicateRepository.canShareContact(line)) {
                    {
                        runCatching { contactPicker.launch(null) }.onFailure { error ->
                            Log.status("ConversationScreen", "Contact picker unavailable", error)
                            AppMessages.show(pickerUnavailableMessage)
                        }
                    }
                } else {
                    null
                },
                onRemoveAttachment = { attachment ->
                    selectedAttachmentUris = selectedAttachmentUris.filterNot { it == attachment.contentUri }
                },
                onSend = {
                    if (isSending) return@ComposeSmsRow
                    val text = draft.trim()
                    val sentDraft = draft
                    val sentUris = selectedAttachmentUris
                    val attachments = selectedAttachments
                    if (text.isEmpty() && attachments.isEmpty()) return@ComposeSmsRow
                    // Keep the draft and attachments in place until the send
                    // succeeds: clearing them up front lost the composed
                    // message entirely when the send failed.
                    isSending = true
                    scope.launch {
                        try {
                            val ok = CommunicateRepository.sendMessage(
                                context,
                                fixedLineChoice,
                                address,
                                text,
                                if (fixedLineChoice is LineChoice.Sim) null else remoteId,
                                attachments,
                                participants = if (isGroup) participants else emptyList(),
                            )
                            if (ok) {
                                notificationsAskRequested = true
                                // Clear only what was sent; anything the user
                                // typed or attached while sending survives.
                                if (draft == sentDraft) draft = ""
                                if (selectedAttachmentUris == sentUris) {
                                    selectedAttachmentUris = emptyList()
                                }
                                refresh++
                            } else {
                                AppMessages.show(
                                    if (line == CommunicateLine.GoogleVoice) gvSendFailedMessage else sendFailedMessage,
                                )
                            }
                        } finally {
                            isSending = false
                        }
                    }
                },
            )
        },
    ) { padding ->
        ConversationBody(
            padding = padding,
            line = line,
            remoteId = remoteId,
            address = address,
            refresh = refresh,
            onRefresh = { refresh++ },
            thread = thread,
        )
    }
}
