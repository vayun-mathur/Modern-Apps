package com.vayunmathur.communicate.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateAttachment
import com.vayunmathur.communicate.data.CommunicateCallLogEntry
import com.vayunmathur.communicate.data.CommunicateCallType
import com.vayunmathur.communicate.data.CommunicateContact
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.LineChoice
import com.vayunmathur.communicate.data.MessageStatus
import com.vayunmathur.communicate.data.SmsMessage
import com.vayunmathur.communicate.data.VoicemailEntry
import com.vayunmathur.communicate.data.call.CallCapabilities
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallState
import com.vayunmathur.communicate.data.rcs.RcsRegistrationState
import com.vayunmathur.communicate.domain.CallBlockingMode
import com.vayunmathur.communicate.ui.call.CallHeader
import com.vayunmathur.communicate.ui.call.IncomingControls
import com.vayunmathur.communicate.ui.call.OngoingControls
import com.vayunmathur.communicate.ui.call.callStatusText
import com.vayunmathur.communicate.ui.rcs.RcsGroupMembersContent
import com.vayunmathur.communicate.ui.rcs.RcsRegistrationContent
import com.vayunmathur.communicate.ui.rcs.RcsVerifyContent
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconAttachment
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconPersonAdd
import com.vayunmathur.library.ui.IconPoll
import com.vayunmathur.library.ui.IconSms
import com.vayunmathur.library.ui.IconVoicemail
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_TS = 1_785_566_000_000L

/**
 * Translation-context screenshots (`group = "translate"`) for `:communicate`.
 *
 * Covers non-store states — empty states, permission and role prompts, dialogs,
 * accounts, call-control states, RCS management screens, menus, and snackbar
 * error/status notices — so `git.maproj.org/translate` shows every translatable
 * string with its exact red-box highlight.
 */
class TranslatePreviews {

    private val sampleContacts = listOf(
        CommunicateContact(id = 1, name = "Aisha Rahman", phoneNumber = "+14155550102", label = "Mobile"),
        CommunicateContact(id = 2, name = "Sam Whitfield", phoneNumber = "+14155550103", label = "Home"),
    )

    @PreviewTest
    @Preview(name = "90-empty-messages", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptyMessages() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.messages_title)) { padding ->
                EmptyState(
                    title = stringResource(R.string.empty_messages),
                    message = stringResource(R.string.empty_messages_hint),
                    icon = { IconSms() },
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-select-conversation-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SelectConversationPlaceholder() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.conversation_title)) { padding ->
                EmptyState(
                    title = stringResource(R.string.select_conversation_placeholder),
                    message = stringResource(R.string.select_conversation_placeholder_hint),
                    icon = { IconSms() },
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-empty-contacts", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92EmptyContacts() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.dialer_title)) { padding ->
                DialerContent(
                    contacts = emptyList(),
                    onPlace = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-no-contacts-match-digits", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93NoContactsMatchDigits() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.dialer_title)) { padding ->
                DialerContent(
                    contacts = sampleContacts,
                    onPlace = {},
                    modifier = Modifier.padding(padding),
                    initialNumber = "99999",
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-empty-call-logs", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94EmptyCallLogs() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.call_logs_title)) { padding ->
                EmptyState(
                    title = stringResource(R.string.empty_call_logs),
                    icon = { IconHistory() },
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-empty-voicemails", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95EmptyVoicemails() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.voicemail_title)) { padding ->
                EmptyState(
                    title = stringResource(R.string.empty_voicemails),
                    message = stringResource(R.string.empty_voicemails_setup),
                    icon = { IconVoicemail() },
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-call-logs-all-types", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96CallLogsAllTypes() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.call_logs_title)) { padding ->
                CallLogsContent(
                    entries = listOf(
                        CommunicateCallLogEntry(1, "Aisha Rahman", "+14155550102", CommunicateCallType.Incoming, FIXED_TS, 45, CommunicateLine.GoogleVoice),
                        CommunicateCallLogEntry(2, "Sam Whitfield", "+14155550103", CommunicateCallType.Outgoing, FIXED_TS - 60_000L, 180, CommunicateLine.Rcs),
                        CommunicateCallLogEntry(3, "Maya Chen", "+14155550105", CommunicateCallType.Missed, FIXED_TS - 120_000L, 3600, CommunicateLine.Sim),
                        CommunicateCallLogEntry(4, null, "+14155550108", CommunicateCallType.Rejected, FIXED_TS - 180_000L, 15, CommunicateLine.Sim),
                        CommunicateCallLogEntry(5, null, "+14155550109", CommunicateCallType.Blocked, FIXED_TS - 240_000L, 120, CommunicateLine.Sim),
                        CommunicateCallLogEntry(6, "Voicemail Box", "+14155550110", CommunicateCallType.Voicemail, FIXED_TS - 300_000L, 30, CommunicateLine.Sim),
                    ),
                    modifier = Modifier.padding(padding),
                    onCall = {},
                    onDelete = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-voicemail-no-audio-and-playing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97VoicemailNoAudioAndPlaying() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.voicemail_title)) { padding ->
                Column(modifier = Modifier.padding(padding).fillMaxSize()) {
                    VoicemailPlayerControls(
                        playing = true,
                        failed = false,
                        shownPosition = 12_000L,
                        durationMs = 42_000L,
                        onPlayPause = {},
                        onScrub = {},
                        onScrubFinished = {},
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    VoicemailContent(
                        entries = listOf(
                            VoicemailEntry(
                                id = 1,
                                phoneNumber = "+14155550102",
                                timestampMillis = FIXED_TS,
                                durationSeconds = 42,
                                contentUri = "content://com.android.voicemail/voicemail/1",
                                mimeType = null,
                                hasAudio = false,
                                transcript = null,
                                isRead = false,
                            ),
                        ),
                        expandedId = 1L,
                        onToggleExpand = {},
                        onDelete = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-delete-voicemail-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98DeleteVoicemailDialog() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = stringResource(R.string.delete_voicemail_title),
                message = stringResource(R.string.delete_voicemail_message),
                confirmLabel = stringResource(R.string.delete),
                dismissLabel = stringResource(R.string.cancel),
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-role-gate-sms", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99RoleGateSms() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.messages_title)) { padding ->
                RoleGatePrompt(
                    message = stringResource(R.string.default_sms_message),
                    actionLabel = stringResource(R.string.become_default_sms),
                    available = true,
                    icon = { IconSms() },
                    onRequest = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "100-role-gate-dialer", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100RoleGateDialer() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.dialer_title)) { padding ->
                RoleGatePrompt(
                    message = stringResource(R.string.default_dialer_message),
                    actionLabel = stringResource(R.string.become_default_dialer),
                    available = true,
                    icon = { IconCall() },
                    onRequest = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "101-role-gate-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101RoleGateUnavailable() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.dialer_title)) { padding ->
                RoleGatePrompt(
                    message = stringResource(R.string.default_dialer_message),
                    actionLabel = stringResource(R.string.become_default_dialer),
                    available = false,
                    icon = { IconCall() },
                    onRequest = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "102-permission-sms", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102PermissionSms() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.messages_title)) { padding ->
                PermissionGatePrompt(
                    message = stringResource(R.string.permission_sms_message),
                    onRequest = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "103-permission-contacts", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103PermissionContacts() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.dialer_title)) { padding ->
                PermissionGatePrompt(
                    message = stringResource(R.string.permission_contacts_message),
                    onRequest = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "104-permission-call-logs", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104PermissionCallLogs() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.call_logs_title)) { padding ->
                PermissionGatePrompt(
                    message = stringResource(R.string.permission_call_logs_message),
                    onRequest = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "105-permission-voicemail", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105PermissionVoicemail() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.voicemail_title)) { padding ->
                PermissionGatePrompt(
                    message = stringResource(R.string.permission_voicemail_message),
                    onRequest = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "106-settings-empty-blocked", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106SettingsEmptyBlocked() {
        DynamicTheme(darkTheme = true) {
            SettingsContent(
                blockingMode = CallBlockingMode.OFF,
                blockedNumbers = emptyList(),
                onSelectBlockingMode = {},
                onAddBlockedNumber = {},
                onRemoveNumber = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "107-unblock-confirm-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107UnblockConfirmDialog() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = "+14155550102",
                message = stringResource(R.string.unblock_confirm),
                confirmLabel = stringResource(R.string.unblock),
                dismissLabel = stringResource(R.string.cancel),
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "108-accounts-signed-out", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108AccountsSignedOut() {
        DynamicTheme(darkTheme = true) {
            AccountsContent(
                gvSignedIn = false,
                gvNumber = null,
                onBack = {},
                onGvSignIn = {},
                onGvSignOut = {},
                showSignal = true,
                signalSignedIn = false,
                signalNumber = null,
                onRegisterSignal = {},
                onSignOutSignal = {},
                showRcs = true,
                rcsStatusText = stringResource(R.string.rcs_not_available),
                onShowRcsStatus = {},
                showWhatsApp = true,
                waSignedIn = false,
                waNumber = null,
                onRegisterWhatsApp = {},
                onSignOutWhatsApp = {},
                onImportBackup = {},
                onOpenSettings = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "109-accounts-signed-in", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109AccountsSignedIn() {
        DynamicTheme(darkTheme = true) {
            AccountsContent(
                gvSignedIn = true,
                gvNumber = null,
                onBack = {},
                onGvSignIn = {},
                onGvSignOut = {},
                showSignal = true,
                signalSignedIn = true,
                signalNumber = "+14155550102",
                onRegisterSignal = {},
                onSignOutSignal = {},
                showRcs = true,
                rcsStatusText = stringResource(R.string.rcs_available),
                onShowRcsStatus = {},
                showWhatsApp = true,
                waSignedIn = true,
                waNumber = "+14155550102",
                onRegisterWhatsApp = {},
                onSignOutWhatsApp = {},
                onImportBackup = {},
                onOpenSettings = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "110-google-voice-sign-in", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110GoogleVoiceSignIn() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.gv_sign_in_title),
                onNavigateBack = {},
            ) { padding ->
                Box(
                    modifier = Modifier.padding(padding).fillMaxSize().padding(16.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Snackbar { Text(stringResource(R.string.gv_signed_in)) }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "111-conversation-rich-and-banners", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111ConversationRichAndBanners() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            ConversationTitle(
                                threadId = 1L,
                                isGroup = false,
                                groupTitle = null,
                                title = "Aisha Rahman",
                                groupSubtitle = null,
                                address = "+14155550102",
                                line = CommunicateLine.Rcs,
                                isPeerTyping = true,
                            )
                        },
                        actions = {
                            ConversationActions(
                                threadId = 1L,
                                address = "+14155550102",
                                line = CommunicateLine.WhatsApp,
                                remoteId = "wa:1",
                                isGroup = false,
                                participants = emptyList(),
                                groupTitle = null,
                                isUnknownContact = false,
                                onBack = {},
                            )
                            ConversationActions(
                                threadId = 2L,
                                address = "+14155550102",
                                line = CommunicateLine.GoogleVoice,
                                remoteId = "t.1",
                                isGroup = false,
                                participants = emptyList(),
                                groupTitle = null,
                                isUnknownContact = false,
                                onBack = {},
                            )
                        },
                    )
                },
                bottomBar = {
                    ComposeSmsRow(
                        draft = "",
                        onDraftChange = {},
                        attachments = listOf(
                            CommunicateAttachment("content://example/report.pdf", "application/pdf", "report.pdf"),
                        ),
                        onAttachMedia = {},
                        onAttachFile = {},
                        onCreatePoll = {},
                        onShareContact = {},
                        onRemoveAttachment = {},
                        onSend = {},
                    )
                },
            ) { padding ->
                Column(modifier = Modifier.padding(padding).fillMaxSize()) {
                    EncryptedChatBanner(pending = false)
                    EncryptedChatBanner(pending = true)
                    SafetyNumberBanner(
                        safetyNumber = "123456789012345678901234567890123456789012345678901234567890",
                        onAccept = {},
                    )
                    MessagesContent(
                        padding = PaddingValues(0.dp),
                        rows = listOf(
                            SmsMessage(1, 1, "+14155550102", stringResource(R.string.media_message), FIXED_TS - 240_000L, outgoing = false, read = true),
                            SmsMessage(2, 1, "+14155550102", "Sent check", FIXED_TS - 180_000L, outgoing = true, read = true, status = MessageStatus.Sent),
                            SmsMessage(3, 1, "+14155550102", "Delivered check", FIXED_TS - 120_000L, outgoing = true, read = true, status = MessageStatus.Delivered),
                            SmsMessage(4, 1, "+14155550102", "Read check", FIXED_TS - 60_000L, outgoing = true, read = true, status = MessageStatus.Read),
                            SmsMessage(5, 1, "+14155550102", "Failed check", FIXED_TS, outgoing = true, read = true, status = MessageStatus.Failed),
                        ),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "112-conversation-menus", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112ConversationMenus() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.conversation_title)) { padding ->
                Column(
                    modifier = Modifier.padding(padding).fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Surface(shape = RoundedCornerShape(12.dp), tonalElevation = 3.dp) {
                        Column {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.attach_media)) },
                                leadingIcon = { IconImage() },
                                onClick = {},
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.attach_file)) },
                                leadingIcon = { IconAttachment() },
                                onClick = {},
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.attach_poll)) },
                                leadingIcon = { IconPoll() },
                                onClick = {},
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.attach_contact)) },
                                leadingIcon = { IconPerson() },
                                onClick = {},
                            )
                        }
                    }
                    Surface(shape = RoundedCornerShape(12.dp), tonalElevation = 3.dp) {
                        Column {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.contact_create_new)) },
                                leadingIcon = { IconPersonAdd() },
                                onClick = {},
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.contact_add_to_existing)) },
                                leadingIcon = { IconPerson() },
                                onClick = {},
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.rcs_start_encrypted)) },
                                leadingIcon = { IconLock() },
                                onClick = {},
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.rcs_verify_title)) },
                                leadingIcon = { IconLock() },
                                onClick = {},
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.rcs_group_members_title)) },
                                leadingIcon = { IconPerson() },
                                onClick = {},
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "113-new-message-encrypted-group", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113NewMessageEncryptedGroup() {
        DynamicTheme(darkTheme = true) {
            NewMessagePicker(
                choices = listOf(LineChoice.Rcs, LineChoice.Sim(-1, "SIM")),
                onDismiss = {},
                onCompose = { _, _ -> },
                onCreateGroup = { _, _, _, _ -> },
                initialGroupMode = true,
                initialEncryptedGroup = true,
                forceEncryptedGroupOption = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "114-in-app-call-incoming", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114InAppCallIncoming() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.xl, vertical = Spacing.xxl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CallHeader(
                        state = InAppCallState(
                            phase = InAppCallPhase.Incoming,
                            line = null,
                            peerName = "Aisha Rahman",
                        ),
                        showMonogram = true,
                    )
                    Spacer(Modifier.weight(1f))
                    IncomingControls(onAnswer = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "115-in-app-call-ongoing-audio", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115InAppCallOngoingAudio() {
        DynamicTheme(darkTheme = true) {
            val state = InAppCallState(
                phase = InAppCallPhase.Active,
                line = CommunicateLine.GoogleVoice,
                peerName = "Aisha Rahman",
                held = true,
                capabilities = CallCapabilities(mute = true, speaker = true, hold = true, dtmf = true),
            )
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.xl, vertical = Spacing.xxl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CallHeader(state = state, showMonogram = true)
                    Spacer(Modifier.weight(1f))
                    OngoingControls(
                        state = state,
                        keypadShown = false,
                        onToggleKeypad = {},
                        onToggleScreenShare = {},
                        onToggleVideo = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "116-in-app-call-video-and-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116InAppCallVideoAndStates() {
        DynamicTheme(darkTheme = true) {
            val videoOff = InAppCallState(
                phase = InAppCallPhase.Outgoing,
                line = CommunicateLine.Signal,
                peerName = "Sam Whitfield",
                capabilities = CallCapabilities(mute = true, speaker = true, video = true, screenShare = true),
                localVideoEnabled = false,
            )
            val videoOn = videoOff.copy(localVideoEnabled = true)
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.xl, vertical = Spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    CallHeader(state = videoOff, showMonogram = false)
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
                        Text(callStatusText(InAppCallState(phase = InAppCallPhase.Connecting, line = CommunicateLine.Signal)))
                        Text(callStatusText(InAppCallState(phase = InAppCallPhase.Ended, line = CommunicateLine.WhatsApp)))
                    }
                    Spacer(Modifier.weight(1f))
                    OngoingControls(
                        state = videoOff,
                        keypadShown = false,
                        onToggleKeypad = {},
                        onToggleScreenShare = {},
                        onToggleVideo = {},
                    )
                    Spacer(Modifier.height(Spacing.md))
                    OngoingControls(
                        state = videoOn,
                        keypadShown = false,
                        onToggleKeypad = {},
                        onToggleScreenShare = {},
                        onToggleVideo = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "117-rcs-status-screen", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117RcsStatusScreen() {
        DynamicTheme(darkTheme = true) {
            RcsRegistrationContent(
                transportState = RcsRegistrationState.Provisioning,
                provisioningState = RcsRegistrationState.Provisioning,
                activeLeg = "IMS",
                probing = true,
                lastUrl = null,
                probeRuns = 0,
                mediaState = null,
                onBack = {},
                onRetry = {},
                onProbe = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "118-rcs-verify-screen", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118RcsVerifyScreen() {
        DynamicTheme(darkTheme = true) {
            RcsVerifyContent(
                peerE164 = "+14155550102",
                myFingerprint = "12345 67890 12345 67890",
                peerFingerprint = "12345 67890 12345 67890",
                verified = false,
                onBack = {},
                onMarkVerified = {},
                onClearVerification = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "119-rcs-group-members-screen", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119RcsGroupMembersScreen() {
        DynamicTheme(darkTheme = true) {
            RcsGroupMembersContent(
                members = listOf("+14155550102", "+14155550103"),
                newMember = "+14155550104",
                onNewMemberChange = {},
                onBack = {},
                onRemoveMember = {},
                onSubmitMember = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "120-conversation-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview120ConversationSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarStackPreview(
                title = stringResource(R.string.conversation_title),
                messages = listOf(
                    stringResource(R.string.send_failed),
                    stringResource(R.string.gv_send_failed),
                    stringResource(R.string.gv_action_failed),
                    stringResource(R.string.contact_share_failed),
                    stringResource(R.string.picker_unavailable),
                    stringResource(R.string.poll_send_failed),
                    stringResource(R.string.signal_safety_number_accept_failed),
                    stringResource(R.string.deep_link_group_unsupported),
                    stringResource(R.string.delete_failed),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "121-call-permission-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview121CallPermissionSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarStackPreview(
                title = stringResource(R.string.dialer_title),
                messages = listOf(
                    stringResource(R.string.call_failed),
                    stringResource(R.string.screen_share_failed),
                    stringResource(R.string.permission_call_audio_message),
                    stringResource(R.string.permission_call_video_message),
                    stringResource(R.string.call_not_started_no_audio_permission),
                    stringResource(R.string.call_not_started_no_video_permission),
                    stringResource(R.string.no_voicemail_number),
                    stringResource(R.string.role_request_failed),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "122-rcs-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview122RcsSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarStackPreview(
                title = stringResource(R.string.rcs_status_title),
                messages = listOf(
                    stringResource(R.string.rcs_fallback_sms),
                    stringResource(R.string.rcs_encrypted_started),
                    stringResource(R.string.rcs_encrypted_failed),
                    stringResource(R.string.rcs_verify_done),
                    stringResource(R.string.rcs_verify_no_key),
                    stringResource(R.string.rcs_verify_cleared),
                    stringResource(R.string.rcs_member_added),
                    stringResource(R.string.rcs_member_add_failed),
                    stringResource(R.string.rcs_member_removed),
                    stringResource(R.string.rcs_member_remove_failed),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "123-account-and-voicemail-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview123AccountAndVoicemailSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarStackPreview(
                title = stringResource(R.string.accounts_title),
                messages = listOf(
                    stringResource(R.string.gv_signed_out),
                    stringResource(R.string.block_number_added, "+14155550102"),
                    stringResource(R.string.invalid_phone_number),
                    stringResource(R.string.voicemail_play_failed),
                    stringResource(R.string.voicemail_mark_read_failed),
                    stringResource(R.string.permission_write_call_log_message),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "124-unsaved-caller-details", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview124UnsavedCallerDetails() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.xl, vertical = Spacing.xxl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    CallHeader(
                        state = InAppCallState(
                            phase = InAppCallPhase.Incoming,
                            line = CommunicateLine.Sim,
                            peerId = "+14155550109",
                            peerName = "+14155550109",
                        ),
                        showMonogram = true,
                    )
                    Spacer(Modifier.height(Spacing.lg))
                    listOf(
                        R.string.caller_type_toll_free to " · United States",
                        R.string.caller_type_premium_rate to " · United States",
                        R.string.caller_type_voip to " · United Kingdom",
                        R.string.caller_type_mobile to " · United Kingdom",
                        R.string.caller_type_landline to " · Singapore",
                        R.string.caller_type_short_code to "",
                    ).forEach { (labelRes, suffix) ->
                        Row {
                            Text(
                                stringResource(labelRes),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (suffix.isNotEmpty()) {
                                Text(
                                    suffix,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IncomingControls(onAnswer = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "125-settings-block-non-contacts", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview125SettingsBlockNonContacts() {
        DynamicTheme(darkTheme = true) {
            SettingsContent(
                blockingMode = CallBlockingMode.BLOCK_NON_CONTACTS,
                blockedNumbers = emptyList(),
                onSelectBlockingMode = {},
                onAddBlockedNumber = {},
                onRemoveNumber = {},
                onBack = {},
            )
        }
    }
}

@Composable
private fun SnackbarStackPreview(
    title: String,
    messages: List<String>,
) {
    AppScaffold(title = title) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
        ) {
            messages.forEach { msg ->
                Snackbar { Text(msg) }
            }
        }
    }
}
