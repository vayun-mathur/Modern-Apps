package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.call.requiresInAppCallPermissions
import com.vayunmathur.communicate.data.canPlaceCall
import com.vayunmathur.communicate.data.canPlaceGroupCall
import com.vayunmathur.communicate.data.canPlaceVideoCall
import com.vayunmathur.communicate.data.placeCallForLine
import com.vayunmathur.communicate.data.updateGoogleVoiceThread
import com.vayunmathur.library.ui.IconArchive
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.launch

@Composable
internal fun ConversationActions(
    threadId: Long,
    address: String,
    line: CommunicateLine,
    remoteId: String?,
    isGroup: Boolean,
    participants: List<String>,
    groupTitle: String?,
    isUnknownContact: Boolean,
    onBack: () -> Unit,
    onOpenRcsVerify: (String) -> Unit = {},
    onOpenRcsGroupMembers: (String) -> Unit = {},
    onDeleteConversationRequest: () -> Unit = {},
) {
    val context = LocalContext.current
    val callFailedMessage = stringResource(R.string.call_failed)
    val gvActionFailedMessage = stringResource(R.string.gv_action_failed)
    val rcsEncryptedStartedMessage = stringResource(R.string.rcs_encrypted_started)
    val rcsEncryptedFailedMessage = stringResource(R.string.rcs_encrypted_failed)
    val scope = rememberCoroutineScope()
    val callAudioRationale = stringResource(R.string.permission_call_audio_message)
    val callVideoRationale = stringResource(R.string.permission_call_video_message)
    val callAudioDenied = stringResource(R.string.call_not_started_no_audio_permission)
    val callVideoDenied = stringResource(R.string.call_not_started_no_video_permission)
    // In-app media lines (Google Voice / WhatsApp / Signal) capture mic/camera in-process, so a
    // call must not start until that permission is granted; Telecom (SIM) calls need none of it.
    val startCallWithPermission = rememberInAppCallPermissionStarter(
        onRationale = { video -> AppMessages.show(if (video) callVideoRationale else callAudioRationale) },
        onDenied = { video -> AppMessages.show(if (video) callVideoDenied else callAudioDenied) },
    )
    val callLabel = stringResource(R.string.call_action)
    val videoCallLabel = stringResource(R.string.video_call_action)
    val archiveLabel = stringResource(R.string.archive_conversation)
    // Calling is per line: SIM and Google Voice hand off to Telecom, WhatsApp and Signal place an
    // in-app WebRTC call. Signal groups call the SFU; other lines have no group calling.
    val canCall = address.isNotBlank() && CommunicateRepository.canPlaceCall(line) &&
        (!isGroup || CommunicateRepository.canPlaceGroupCall(line))
    if (canCall) {
        fun placeCall(video: Boolean) {
            val start: () -> Unit = {
                scope.launch {
                    val placed = CommunicateRepository.placeCallForLine(
                        context = context,
                        line = line,
                        address = address,
                        remoteId = remoteId,
                        video = video,
                    )
                    if (!placed) AppMessages.show(callFailedMessage)
                }
            }
            if (line.requiresInAppCallPermissions()) startCallWithPermission(video, start) else start()
        }
        IconButton(
            onClick = { placeCall(video = false) },
            modifier = Modifier.semantics { contentDescription = callLabel },
        ) { com.vayunmathur.library.ui.IconCall() }
        // Only the in-app WebRTC lines can carry video; Telecom lines cannot.
        if (CommunicateRepository.canPlaceVideoCall(line)) {
            IconButton(
                onClick = { placeCall(video = true) },
                modifier = Modifier.semantics { contentDescription = videoCallLabel },
            ) {
                com.vayunmathur.library.ui.IconVideoCamera()
            }
        }
    }
    if (line == CommunicateLine.GoogleVoice && remoteId != null) {
        IconButton(
            onClick = {
                scope.launch {
                    val ok = CommunicateRepository.updateGoogleVoiceThread(
                        context, remoteId,
                        com.vayunmathur.communicate.data.googlevoice.GoogleVoiceParser.ThreadAction.Archive,
                    )
                    if (ok) onBack() else AppMessages.show(gvActionFailedMessage)
                }
            },
            modifier = Modifier.semantics { contentDescription = archiveLabel },
        ) { IconArchive() }
    }
    com.vayunmathur.library.ui.OverflowMenu(icon = { com.vayunmathur.library.ui.IconMoreVert() }) {
        // Only worth offering when the address is a bare number we could not resolve to a contact.
        if (!isGroup && isUnknownContact) {
            Item(
                text = stringResource(R.string.contact_create_new),
                leadingIcon = { com.vayunmathur.library.ui.IconPersonAdd() },
                onClick = { ContactIntents.createNew(context, address) },
            )
            Item(
                text = stringResource(R.string.contact_add_to_existing),
                leadingIcon = { com.vayunmathur.library.ui.IconPerson() },
                onClick = { ContactIntents.addToExisting(context, address) },
            )
        }
        // Closed-loop MLS encryption for 1:1 RCS threads (our-app-to-our-app).
        if (!isGroup && line == CommunicateLine.Rcs &&
            com.vayunmathur.communicate.data.rcs.RcsFeature.enabled
        ) {
            Item(
                text = stringResource(R.string.rcs_start_encrypted),
                leadingIcon = { com.vayunmathur.library.ui.IconLock() },
                onClick = {
                    scope.launch {
                        val ok = startRcsEncryptedChat(context, remoteId, address)
                        AppMessages.show(
                            if (ok) rcsEncryptedStartedMessage else rcsEncryptedFailedMessage,
                        )
                    }
                },
            )
        }
        // Safety-number verification (1:1 RCS only).
        if (!isGroup && line == CommunicateLine.Rcs &&
            com.vayunmathur.communicate.data.rcs.RcsFeature.enabled
        ) {
            val peer = remoteId?.takeIf { it.isNotBlank() } ?: address
            Item(
                text = stringResource(R.string.rcs_verify_title),
                leadingIcon = { com.vayunmathur.library.ui.IconLock() },
                onClick = { onOpenRcsVerify(peer) },
            )
        }
        // Group member management (RCS groups only).
        if (isGroup && line == CommunicateLine.Rcs &&
            com.vayunmathur.communicate.data.rcs.RcsFeature.enabled
        ) {
            val cid = remoteId?.takeIf { it.isNotBlank() } ?: address
            Item(
                text = stringResource(R.string.rcs_group_members_title),
                leadingIcon = { com.vayunmathur.library.ui.IconPerson() },
                onClick = { onOpenRcsGroupMembers(cid) },
            )
        }
        Item(
            text = stringResource(com.vayunmathur.library.ui.R.string.delete),
            leadingIcon = { com.vayunmathur.library.ui.IconDelete() },
            onClick = { onDeleteConversationRequest() },
        )
    }
}
