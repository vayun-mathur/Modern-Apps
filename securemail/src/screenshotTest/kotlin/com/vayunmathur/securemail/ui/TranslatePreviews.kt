package com.vayunmathur.securemail.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.securemail.R
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.MailIdentity
import com.vayunmathur.securemail.data.OutboxMessage
import com.vayunmathur.securemail.data.StoredMessage
import com.vayunmathur.securemail.data.StoredMessagePreview
import com.vayunmathur.securemail.platform.MailUiState
import com.vayunmathur.securemail.ui.dialogs.DeleteForeverDialog
import com.vayunmathur.securemail.ui.dialogs.MessageDetailsSheetContent

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_DATE_MILLIS = 1_792_772_800_000L
private const val FIXED_EARLIER_MILLIS = 1_792_770_000_000L

/**
 * Translation-only (`group = "translate"`) screenshot previews for `:securemail`.
 *
 * Covers non-store states (empty folders, errors, selection bars, reader trust
 * variants, HTML remote-content banner, quoted text toggles, settings identity
 * rows, message details sheet, and snackbars) so every translatable UI string
 * gets an exact red-box bounding rect in `metadata_data/photos/securemail/strings.json`.
 */
class TranslatePreviews {

    private val primaryIdentity = MailIdentity(
        address = "alice@maemail.org",
        label = "",
        publicArmor = "",
        fingerprintHex = "A1B2C3D4E5F607189900AABBCCDDEEFF",
        secretArmor = "",
        isPrimary = true,
        disabled = false,
        createdMillis = FIXED_EARLIER_MILLIS,
    )

    private val aliasNoLabelIdentity = MailIdentity(
        address = "shop-42@maemail.org",
        label = "",
        publicArmor = "",
        fingerprintHex = "11223344556677889900AABBCCDDEEFF",
        secretArmor = "",
        isPrimary = false,
        disabled = false,
        createdMillis = FIXED_DATE_MILLIS,
    )

    private val disabledAliasIdentity = MailIdentity(
        address = "old-99@maemail.org",
        label = "Newsletters",
        publicArmor = "",
        fingerprintHex = "FFEEDDCCBBAA00998877665544332211",
        secretArmor = "",
        isPrimary = false,
        disabled = true,
        createdMillis = FIXED_DATE_MILLIS,
    )

    private val noopFolderActions = FolderActions(
        onOpen = {},
        onCompose = {},
        onSetRead = { _, _ -> },
        onTrash = {},
        onMoveTo = { _, _ -> },
        onRestore = {},
        onDeleteForever = {},
        onEmptyTrash = {},
        onConsumeMessage = {},
    )

    private val noopOutActions = OutActions(
        onCompose = {},
        onOpenDraft = {},
        onDeleteDraft = {},
        onRestoreDraft = {},
        onRetryOutbox = {},
        onOpenSent = {},
        onTrashSent = {},
        onUntrashSent = {},
        onSetRead = { _, _ -> },
    )

    private val sampleMessages = listOf(
        StoredMessagePreview(
            id = "m_1",
            from = "bob@proton.me",
            toJson = "alice@maemail.org",
            dateMillis = FIXED_DATE_MILLIS,
            messageId = "m_1",
            decryptedSubject = "Hello from Proton",
            verifiedSigner = "A1B2C3D4E5F60718",
            preview = "Lunch tomorrow?",
            hasDecryptedBody = true,
        ),
        StoredMessagePreview(
            id = "m_2",
            from = "",
            toJson = "alice@maemail.org",
            dateMillis = FIXED_EARLIER_MILLIS,
            messageId = "m_2",
            decryptedSubject = "",
            hasDecryptedBody = true,
            preview = "Encrypted sender preview",
        ),
    )

    private val verifiedMessage = StoredMessage(
        id = "m_1",
        from = "bob@proton.me",
        toJson = "alice@maemail.org",
        dateMillis = FIXED_DATE_MILLIS,
        messageId = "m_1",
        blobBase64 = "",
        decryptedSubject = "Hello from Proton",
        decryptedBody = "Lunch tomorrow?",
        verifiedSigner = "A1B2C3D4E5F60718",
        folder = MailFolder.INBOX,
    )

    @Composable
    private fun WithBottomBar(tab: MailTab, content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { content() }
            MailBottomBar(selected = tab, outboxCount = 1, onSelect = {})
        }
    }

    @Composable
    private fun WithSnackbar(
        message: String,
        actionLabel: String? = null,
        content: @Composable () -> Unit,
    ) {
        Box(Modifier.fillMaxSize()) {
            content()
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp),
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (actionLabel != null) {
                        TextButton(onClick = {}) {
                            Text(
                                actionLabel,
                                color = MaterialTheme.colorScheme.inversePrimary,
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "90-onboarding-generating", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90OnboardingGenerating() {
        DynamicTheme(darkTheme = true) {
            OnboardingScreen(
                state = MailUiState(busy = true),
                onClaim = { _, _ -> },
                onDismissMessages = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-inbox-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91InboxEmpty() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.INBOX) {
                InboxScreen(
                    state = MailUiState(address = "alice@maemail.org", socketConnected = true),
                    folder = MailFolder.INBOX,
                    actions = noopFolderActions,
                    messages = emptyList(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-inbox-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92InboxError() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.INBOX) {
                InboxScreen(
                    state = MailUiState(
                        address = "alice@maemail.org",
                        error = "Could not connect to relay.",
                    ),
                    folder = MailFolder.INBOX,
                    actions = noopFolderActions,
                    messages = emptyList(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-spam-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93SpamEmpty() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.SPAM) {
                InboxScreen(
                    state = MailUiState(address = "alice@maemail.org", socketConnected = true),
                    folder = MailFolder.SPAM,
                    actions = noopFolderActions,
                    messages = emptyList(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-trash-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94TrashEmpty() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.TRASH) {
                InboxScreen(
                    state = MailUiState(address = "alice@maemail.org", socketConnected = true),
                    folder = MailFolder.TRASH,
                    actions = noopFolderActions,
                    messages = emptyList(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-trash-messages", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95TrashMessages() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.TRASH) {
                InboxScreen(
                    state = MailUiState(address = "alice@maemail.org", socketConnected = true),
                    folder = MailFolder.TRASH,
                    actions = noopFolderActions,
                    messages = sampleMessages,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-out-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96OutEmpty() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.OUT) {
                OutScreen(
                    drafts = emptyList(),
                    outbox = emptyList(),
                    sent = emptyList(),
                    actions = noopOutActions,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-out-active", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97OutActive() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.OUT) {
                OutScreen(
                    drafts = listOf(
                        StoredMessage(
                            id = "draft-empty",
                            from = "alice@maemail.org",
                            toJson = "{}",
                            dateMillis = FIXED_DATE_MILLIS,
                            messageId = "draft-empty",
                            blobBase64 = "",
                            decryptedSubject = "",
                            decryptedBody = "Notes for later.",
                            folder = MailFolder.DRAFTS,
                        ),
                    ),
                    outbox = listOf(
                        OutboxMessage(
                            rowId = 1L,
                            toJson = "bob@proton.me",
                            subject = "Weekly report",
                            body = "Attached.",
                            createdMillis = FIXED_DATE_MILLIS,
                            lastError = "Relay temporarily unavailable",
                            attemptCount = 2,
                        ),
                    ),
                    sent = emptyList(),
                    actions = noopOutActions,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-compose-sending", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98ComposeSending() {
        DynamicTheme(darkTheme = true) {
            ComposeScreen(
                state = MailUiState(address = "alice@maemail.org", busy = true),
                identities = listOf(primaryIdentity, aliasNoLabelIdentity),
                draftFrom = primaryIdentity.address,
                onSelectFrom = {},
                draftTo = listOf("bob@proton.me"),
                draftCc = emptyList(),
                draftBcc = emptyList(),
                initialSubject = "Encrypted note",
                initialBody = "Sending now.",
                onAddRecipient = { _, _ -> true },
                onRemoveRecipient = { _, _ -> },
                onSend = { _, _, _, _, _, _ -> },
                onLeave = { _, _ -> },
                onDiscard = {},
                focusToField = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-delete-forever-single", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DeleteForeverSingle() {
        DynamicTheme(darkTheme = true) {
            DeleteForeverDialog(
                messageCount = 1,
                emptyTrash = false,
                onDismiss = {},
                onConfirm = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-reader-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100ReaderNotFound() {
        DynamicTheme(darkTheme = true) {
            ReaderScreen(
                state = MailUiState(address = "alice@maemail.org"),
                onReply = {},
                onBack = {},
                message = null,
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-reader-sent-encrypted", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101ReaderSentEncrypted() {
        DynamicTheme(darkTheme = true) {
            ReaderScreen(
                state = MailUiState(address = "alice@maemail.org"),
                onReply = {},
                onBack = {},
                message = StoredMessage(
                    id = "m_sent_enc",
                    from = "alice@maemail.org",
                    toJson = "",
                    dateMillis = FIXED_DATE_MILLIS,
                    messageId = "m_sent_enc",
                    blobBase64 = "",
                    decryptedSubject = "Project notes",
                    decryptedBody = "Here are the notes.\n\nOn Mon, Bob wrote:\n> Could you send the notes?",
                    folder = MailFolder.SENT,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-reader-sent-unencrypted", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102ReaderSentUnencrypted() {
        DynamicTheme(darkTheme = true) {
            ReaderScreen(
                state = MailUiState(address = "alice@maemail.org"),
                onReply = {},
                onBack = {},
                message = StoredMessage(
                    id = "m_sent_plain",
                    from = "alice@maemail.org",
                    toJson = "bob@example.com",
                    dateMillis = FIXED_DATE_MILLIS,
                    messageId = "m_sent_plain",
                    blobBase64 = "",
                    decryptedSubject = "Dinner tonight",
                    decryptedBody = "See you at 7.",
                    unencrypted = true,
                    folder = MailFolder.SENT,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "103-reader-not-encrypted", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103ReaderNotEncrypted() {
        DynamicTheme(darkTheme = true) {
            ReaderScreen(
                state = MailUiState(address = "alice@maemail.org"),
                onReply = {},
                onBack = {},
                message = StoredMessage(
                    id = "m_plain",
                    from = "news@example.com",
                    toJson = "alice@maemail.org",
                    dateMillis = FIXED_DATE_MILLIS,
                    messageId = "m_plain",
                    blobBase64 = "",
                    decryptedSubject = "Weekly digest",
                    decryptedBody = "Top stories this week.",
                    unencrypted = true,
                    folder = MailFolder.INBOX,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "104-reader-unverified", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104ReaderUnverified() {
        DynamicTheme(darkTheme = true) {
            ReaderScreen(
                state = MailUiState(address = "alice@maemail.org"),
                onReply = {},
                onBack = {},
                message = StoredMessage(
                    id = "m_unverified",
                    from = "carol@example.com",
                    toJson = "alice@maemail.org",
                    dateMillis = FIXED_DATE_MILLIS,
                    messageId = "m_unverified",
                    blobBase64 = "",
                    decryptedSubject = "Quick question",
                    decryptedBody = "Encrypted without a trusted signer key.",
                    verifiedSigner = null,
                    folder = MailFolder.INBOX,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "105-reader-decrypting", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105ReaderDecrypting() {
        DynamicTheme(darkTheme = true) {
            ReaderScreen(
                state = MailUiState(address = "alice@maemail.org"),
                onReply = {},
                onBack = {},
                message = StoredMessage(
                    id = "m_locked",
                    from = "carol@example.com",
                    toJson = "alice@maemail.org",
                    dateMillis = FIXED_DATE_MILLIS,
                    messageId = "m_locked",
                    blobBase64 = "",
                    decryptedSubject = "Encrypted message",
                    decryptedBody = null,
                    decryptedHtml = null,
                    verifiedSigner = null,
                    folder = MailFolder.INBOX,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "106-reader-html-remote", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106ReaderHtmlRemote() {
        DynamicTheme(darkTheme = true) {
            ReaderScreen(
                state = MailUiState(address = "alice@maemail.org"),
                onReply = {},
                onBack = {},
                message = StoredMessage(
                    id = "m_html",
                    from = "news@example.com",
                    toJson = "alice@maemail.org",
                    dateMillis = FIXED_DATE_MILLIS,
                    messageId = "m_html",
                    blobBase64 = "",
                    decryptedSubject = "Monthly newsletter",
                    decryptedBody = "Monthly newsletter update.",
                    decryptedHtml = "<p>Monthly newsletter update.</p>" +
                        "<img src=\"https://example.com/banner.png\"/>" +
                        "<blockquote>Previous message</blockquote>",
                    verifiedSigner = "A1B2C3D4E5F60718",
                    folder = MailFolder.INBOX,
                ),
                initialShowQuotes = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "107-settings-identities", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107SettingsIdentities() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.SETTINGS) {
                SettingsScreen(
                    state = MailUiState(
                        address = "alice@maemail.org",
                        socketConnected = true,
                        busy = true,
                        exportArmor = "-----BEGIN PGP PUBLIC KEY BLOCK-----\n" +
                            "mQENBF9xYzABCAD0123456789abcdef\n" +
                            "-----END PGP PUBLIC KEY BLOCK-----",
                    ),
                    identities = listOf(primaryIdentity, aliasNoLabelIdentity, disabledAliasIdentity),
                    onCreateAlias = {},
                    onSetAliasDisabled = { _, _ -> },
                    onExportPublicKey = {},
                    onForget = {},
                    onDismissMessages = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "108-settings-offline", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108SettingsOffline() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.SETTINGS) {
                SettingsScreen(
                    state = MailUiState(
                        address = "alice@maemail.org",
                        socketConnected = false,
                        busy = false,
                    ),
                    identities = listOf(primaryIdentity),
                    onCreateAlias = {},
                    onSetAliasDisabled = { _, _ -> },
                    onExportPublicKey = {},
                    onForget = {},
                    onDismissMessages = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "109-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109DetailPlaceholder() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                MailDetailPlaceholder()
            }
        }
    }

    @PreviewTest
    @Preview(name = "110-inbox-selection", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110InboxSelection() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.INBOX) {
                InboxScreen(
                    state = MailUiState(address = "alice@maemail.org", socketConnected = true),
                    folder = MailFolder.INBOX,
                    actions = noopFolderActions,
                    messages = sampleMessages,
                    initialSelected = setOf("m_1"),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "111-trash-selection", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111TrashSelection() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.TRASH) {
                InboxScreen(
                    state = MailUiState(address = "alice@maemail.org", socketConnected = true),
                    folder = MailFolder.TRASH,
                    actions = noopFolderActions,
                    messages = sampleMessages,
                    initialSelected = setOf("m_1"),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "112-message-details-sheet", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112MessageDetailsSheet() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ReaderScreen(
                    state = MailUiState(address = "alice@maemail.org"),
                    onReply = {},
                    onBack = {},
                    message = verifiedMessage,
                )
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 2.dp,
                ) {
                    MessageDetailsSheetContent(
                        message = verifiedMessage,
                        ownAddress = "alice@maemail.org",
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "113-inbox-trash-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113InboxTrashSnackbar() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(
                message = pluralStringResource(R.plurals.moved_to_trash, 2, 2),
                actionLabel = stringResource(R.string.undo),
            ) {
                InboxScreen(
                    state = MailUiState(address = "alice@maemail.org", socketConnected = true),
                    folder = MailFolder.INBOX,
                    actions = noopFolderActions,
                    messages = sampleMessages,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "114-inbox-draft-saved-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114InboxDraftSavedSnackbar() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(message = stringResource(R.string.draft_saved)) {
                InboxScreen(
                    state = MailUiState(address = "alice@maemail.org", socketConnected = true),
                    folder = MailFolder.INBOX,
                    actions = noopFolderActions,
                    messages = sampleMessages,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "115-out-draft-deleted-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115OutDraftDeletedSnackbar() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(
                message = stringResource(R.string.out_draft_deleted),
                actionLabel = stringResource(R.string.undo),
            ) {
                OutScreen(
                    drafts = emptyList(),
                    outbox = emptyList(),
                    sent = emptyList(),
                    actions = noopOutActions,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "116-compose-invalid-addr-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116ComposeInvalidAddressSnackbar() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(message = stringResource(R.string.compose_invalid_or_duplicate_address)) {
                ComposeScreen(
                    state = MailUiState(address = "alice@maemail.org"),
                    identities = emptyList(),
                    draftFrom = null,
                    onSelectFrom = {},
                    draftTo = listOf("bob@proton.me"),
                    draftCc = emptyList(),
                    draftBcc = emptyList(),
                    initialSubject = "Hello",
                    initialBody = "Draft body.",
                    onAddRecipient = { _, _ -> true },
                    onRemoveRecipient = { _, _ -> },
                    onSend = { _, _, _, _, _, _ -> },
                    onLeave = { _, _ -> },
                    onDiscard = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "117-compose-invalid-email-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117ComposeInvalidEmailSnackbar() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(message = stringResource(R.string.compose_enter_valid_email)) {
                ComposeScreen(
                    state = MailUiState(address = "alice@maemail.org"),
                    identities = emptyList(),
                    draftFrom = null,
                    onSelectFrom = {},
                    draftTo = emptyList(),
                    draftCc = emptyList(),
                    draftBcc = emptyList(),
                    initialSubject = "Hello",
                    initialBody = "Draft body.",
                    onAddRecipient = { _, _ -> true },
                    onRemoveRecipient = { _, _ -> },
                    onSend = { _, _, _, _, _, _ -> },
                    onLeave = { _, _ -> },
                    onDiscard = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "118-compose-no-contacts-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118ComposeNoContactsSnackbar() {
        DynamicTheme(darkTheme = true) {
            WithSnackbar(message = stringResource(R.string.compose_no_contacts_app)) {
                ComposeScreen(
                    state = MailUiState(address = "alice@maemail.org"),
                    identities = emptyList(),
                    draftFrom = null,
                    onSelectFrom = {},
                    draftTo = emptyList(),
                    draftCc = emptyList(),
                    draftBcc = emptyList(),
                    initialSubject = "Hello",
                    initialBody = "Draft body.",
                    onAddRecipient = { _, _ -> true },
                    onRemoveRecipient = { _, _ -> },
                    onSend = { _, _, _, _, _, _ -> },
                    onLeave = { _, _ -> },
                    onDiscard = {},
                )
            }
        }
    }
}
