package com.vayunmathur.securemail.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.StoredMessage
import com.vayunmathur.securemail.data.StoredMessagePreview
import com.vayunmathur.securemail.platform.MailUiState
import com.vayunmathur.securemail.ui.dialogs.DeleteForeverDialog
import com.vayunmathur.securemail.ui.dialogs.MessageDetailsDialog

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Store-listing images for `:securemail`, rendered from Compose previews.
 *
 * `./gradlew :securemail:metadata` renders these and copies the PNGs into
 * `metadata_data/photos/securemail/`, where `release.sh` picks them up.
 *
 * Each preview must carry @PreviewTest as well as @Preview and be a member of a class
 * (not a top-level function) or the screenshot engine silently skips it. Everything is
 * a literal so the output is reproducible from a clean checkout.
 */
class MetadataPreviews {

    @PreviewTest
    @Preview(name = "1-onboarding", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Onboarding() {
        DynamicTheme(darkTheme = true) {
            OnboardingScreen(
                state = MailUiState(),
                onClaim = { _, _ -> },
                onDismissMessages = {},
            )
        }
    }

    @Composable
    private fun WithBottomBar(tab: MailTab, content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { content() }
            MailBottomBar(selected = tab, outboxCount = 2, onSelect = {})
        }
    }

    @Composable
    private fun InboxPreviewContent() {
        InboxScreen(
            state = MailUiState(
                address = "alice@maemail.org",
                socketConnected = true,
            ),
            folder = MailFolder.INBOX,
            actions = FolderActions(
                onOpen = {},
                onCompose = {},
                onSetRead = { _, _ -> },
                onTrash = {},
                onMoveTo = { _, _ -> },
                onRestore = {},
                onDeleteForever = {},
                onEmptyTrash = {},
                onConsumeMessage = {},
            ),
            messages = listOf(
                StoredMessagePreview(
                    id = "m_1",
                    from = "bob@proton.me",
                    toJson = "alice@maemail.org",
                    dateMillis = 1_792_772_800_000L,
                    messageId = "m_1",
                    decryptedSubject = "Hello from Proton",
                    verifiedSigner = "A1B2C3D4E5F60718",
                    preview = "Lunch tomorrow?",
                    hasDecryptedBody = true,
                ),
                StoredMessagePreview(
                    id = "m_2",
                    from = "carol@maemail.org",
                    toJson = "alice@maemail.org",
                    dateMillis = 1_792_770_000_000L,
                    messageId = "m_2",
                ),
            ),
        )
    }

    @PreviewTest
    @Preview(name = "2-inbox", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Inbox() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.INBOX) { InboxPreviewContent() }
        }
    }

    @PreviewTest
    @Preview(name = "3-compose", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Compose() {
        DynamicTheme(darkTheme = true) {
            ComposeScreen(
                state = MailUiState(address = "alice@maemail.org"),
                identities = emptyList(),
                draftFrom = null,
                onSelectFrom = {},
                draftTo = listOf("bob@proton.me"),
                draftCc = emptyList(),
                draftBcc = emptyList(),
                initialSubject = "Hello from SecureMail",
                initialBody = "This message is end-to-end encrypted with PGP.",
                onAddRecipient = { _, _ -> true },
                onRemoveRecipient = { _, _ -> },
                onSend = { _, _, _, _, _, _ -> },
                onLeave = { _, _ -> },
                onDiscard = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-out", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Out() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.OUT) {
                OutScreen(
                    drafts = listOf(
                        StoredMessage(
                            id = "draft-1",
                            from = "alice@maemail.org",
                            toJson = "{\"to\":[\"bob@proton.me\"]}",
                            dateMillis = 1_792_772_800_000L,
                            messageId = "draft-1",
                            blobBase64 = "",
                            decryptedSubject = "Trip plans",
                            decryptedBody = "Thinking we leave Friday morning.",
                            folder = MailFolder.DRAFTS,
                        ),
                    ),
                    outbox = emptyList(),
                    sent = listOf(
                        StoredMessagePreview(
                            id = "sent-1",
                            from = "alice@maemail.org",
                            toJson = "carol@maemail.org",
                            dateMillis = 1_792_770_000_000L,
                            messageId = "sent-1",
                            decryptedSubject = "Re: Lunch",
                            preview = "Sounds good, see you at noon.",
                            hasDecryptedBody = true,
                            isRead = true,
                            folder = MailFolder.SENT,
                        ),
                    ),
                    actions = OutActions(
                        onCompose = {},
                        onOpenDraft = {},
                        onDeleteDraft = {},
                        onRestoreDraft = {},
                        onRetryOutbox = {},
                        onOpenSent = {},
                        onTrashSent = {},
                        onUntrashSent = {},
                        onSetRead = { _, _ -> },
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "5-lock", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Lock() {
        DynamicTheme(darkTheme = true) {
            LockScreen(
                state = MailUiState(address = "alice@maemail.org"),
                onUnlock = {},
                onDismissMessages = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-composer", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Composer() {
        DynamicTheme(darkTheme = true) {
            ComposeScreen(
                state = MailUiState(address = "alice@maemail.org"),
                identities = emptyList(),
                draftFrom = null,
                onSelectFrom = {},
                draftTo = listOf("bob@proton.me"),
                draftCc = emptyList(),
                draftBcc = emptyList(),
                initialSubject = "Hello from SecureMail",
                initialBody = "This message is end-to-end encrypted with PGP.",
                onAddRecipient = { _, _ -> true },
                onRemoveRecipient = { _, _ -> },
                onSend = { _, _, _, _, _, _ -> },
                onLeave = { _, _ -> },
                onDiscard = {},
            )
        }
    }

    private val readerMessage = StoredMessage(
        id = "m_1",
        from = "bob@proton.me",
        toJson = "alice@maemail.org",
        dateMillis = 1_792_772_800_000L,
        messageId = "m_1",
        blobBase64 = "",
        decryptedSubject = "Hello from Proton",
        decryptedBody = "Lunch tomorrow?",
        verifiedSigner = "A1B2C3D4E5F60718",
        folder = MailFolder.INBOX,
    )

    @PreviewTest
    @Preview(name = "7-reader", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7Reader() {
        DynamicTheme(darkTheme = true) {
            ReaderScreen(
                state = MailUiState(address = "alice@maemail.org"),
                onReply = {},
                onBack = {},
                message = readerMessage,
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-settings", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8Settings() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.SETTINGS) {
                SettingsScreen(
                    state = MailUiState(
                        address = "alice@maemail.org",
                        socketConnected = true,
                    ),
                    identities = emptyList(),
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
    @Preview(name = "9-delete-forever-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9DeleteForeverDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteForeverDialog(
                messageCount = 2,
                emptyTrash = true,
                onDismiss = {},
                onConfirm = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "10-message-details-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10MessageDetailsDialog() {
        DynamicTheme(darkTheme = true) {
            MessageDetailsDialog(
                message = readerMessage,
                ownAddress = "alice@maemail.org",
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11Loading() {
        DynamicTheme(darkTheme = true) {
            WithBottomBar(MailTab.INBOX) {
                SecureMailLoadingScreen(onCompose = {})
            }
        }
    }
}
