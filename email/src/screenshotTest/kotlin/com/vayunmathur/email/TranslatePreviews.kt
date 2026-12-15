package com.vayunmathur.email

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.email.data.EmailAccount
import com.vayunmathur.email.data.EmailMessage
import com.vayunmathur.email.data.EmailPreview
import com.vayunmathur.email.data.OutboxEntry
import com.vayunmathur.email.data.UnsubscribeMethod
import com.vayunmathur.email.platform.EmlAttachment
import com.vayunmathur.email.platform.MessageListActions
import com.vayunmathur.email.platform.MessageListUiState
import com.vayunmathur.email.platform.MessageThreadActions
import com.vayunmathur.email.platform.ParsedEml
import com.vayunmathur.email.ui.AddAccountFormScreen
import com.vayunmathur.email.ui.ComposerForm
import com.vayunmathur.email.ui.DraftsContent
import com.vayunmathur.email.ui.EmailColorPickerDialog
import com.vayunmathur.email.ui.EmailComposerFormatToolbar
import com.vayunmathur.email.ui.EmlViewerContent
import com.vayunmathur.email.ui.EmlViewerErrorState
import com.vayunmathur.email.ui.MessageListScreen
import com.vayunmathur.email.ui.MessageThreadScreen
import com.vayunmathur.email.ui.OutboxContent
import com.vayunmathur.email.ui.RemoteImagesBlockedBanner
import com.vayunmathur.email.ui.SettingsContent
import com.vayunmathur.email.ui.composer.EmailHtmlEditorController
import com.vayunmathur.email.ui.composer.InlineImage
import com.vayunmathur.email.ui.dialogs.MessageDetailsSheetBody
import com.vayunmathur.email.ui.dialogs.UnsubscribeDialogContent
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconFormatAlignCenter
import com.vayunmathur.library.ui.IconFormatAlignJustify
import com.vayunmathur.library.ui.IconFormatAlignLeft
import com.vayunmathur.library.ui.IconFormatAlignRight
import com.vayunmathur.library.ui.IconInbox
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

private const val T_ME = "sam.whitfield@fastmail.com"
private const val T_WORK = "s.whitfield@northgate.co.uk"
private const val T_OUTLOOK = "sam.whitfield@outlook.com"
private const val T_FIXED_TIME = 1_785_566_534_600L

/**
 * Translator-context screenshots (`group = "translate"`) for `:email`.
 *
 * Covers non-store states (selection mode, empty states, dialogs, error views,
 * dropdown menus, formatting toolbar, and snackbars) so `metadata_data/photos/email/strings.json`
 * carries an exact red-box bounding rect for every UI string in `strings.xml`.
 */
@OptIn(ExperimentalMaterial3Api::class)
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-message-list-selection", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90MessageListSelection() {
        DynamicTheme(darkTheme = true) {
            MessageListScreen(
                state = MessageListUiState(
                    messages = TRANSLATE_INBOX,
                    selectedUids = setOf(5121L, 4407L),
                ),
                actions = MessageListActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-message-list-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91MessageListEmpty() {
        DynamicTheme(darkTheme = true) {
            MessageListScreen(
                state = MessageListUiState(messages = emptyList()),
                actions = MessageListActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-message-list-no-match", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92MessageListNoMatch() {
        DynamicTheme(darkTheme = true) {
            MessageListScreen(
                state = MessageListUiState(
                    messages = emptyList(),
                    searchQuery = "quarterly",
                ),
                actions = MessageListActions.Noop,
                initialSearching = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-message-list-summary-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93MessageListSummaryLoading() {
        DynamicTheme(darkTheme = true) {
            MessageListScreen(
                state = MessageListUiState(
                    messages = TRANSLATE_INBOX,
                    searchQuery = "invoice",
                    aiSummaryLoading = true,
                ),
                actions = MessageListActions.Noop,
                initialSearching = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-message-thread-quotes", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94MessageThreadQuotes() {
        DynamicTheme(darkTheme = true) {
            MessageThreadScreen(
                messages = TRANSLATE_THREAD,
                actions = MessageThreadActions.Noop,
                threadId = "thread-review",
                initialShowQuotes = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-message-thread-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95MessageThreadEmpty() {
        DynamicTheme(darkTheme = true) {
            MessageThreadScreen(
                messages = emptyList(),
                actions = MessageThreadActions.Noop,
                threadId = "",
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-message-thread-menus", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96MessageThreadMenus() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = "Northgate newsletter",
                onNavigateBack = {},
            ) { padding ->
                Column(
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RemoteImagesBlockedBanner(onLoadImages = {})
                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PreviewMenuSurface(modifier = Modifier.weight(1f)) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.later_today_6_pm)) }, onClick = {})
                            DropdownMenuItem(text = { Text(stringResource(R.string.tomorrow_8_am)) }, onClick = {})
                            DropdownMenuItem(text = { Text(stringResource(R.string.in_1_week)) }, onClick = {})
                        }
                        PreviewMenuSurface(modifier = Modifier.weight(1f)) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.save_as_eml)) },
                                leadingIcon = { IconSave(modifier = Modifier.size(20.dp)) },
                                onClick = {},
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-message-details-sheet", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97MessageDetailsSheet() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "Northgate rebrand", onNavigateBack = {}) { padding ->
                Box(
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxSize(),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Surface(
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        tonalElevation = 3.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        MessageDetailsSheetBody(
                            accountEmail = T_WORK,
                            senderName = "Priya Raman",
                            senderEmail = "priya.raman@northgate.co.uk",
                            date = "Tue Jul 28 09:14:02 GMT 2026",
                            folderName = "INBOX",
                            toEmail = T_WORK,
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-unsubscribe-post", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98UnsubscribePost() {
        DynamicTheme(darkTheme = true) {
            UnsubscribeDialogContent(
                method = UnsubscribeMethod.OneClickPost("https://example.com/unsubscribe"),
                onDismiss = {},
                onConfirm = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-unsubscribe-mail", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99UnsubscribeMail() {
        DynamicTheme(darkTheme = true) {
            UnsubscribeDialogContent(
                method = UnsubscribeMethod.SendMail("unsub@example.com"),
                onDismiss = {},
                onConfirm = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "910-add-account-outlook", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview910AddAccountOutlook() {
        DynamicTheme(darkTheme = true) {
            AddAccountFormScreen(providerId = "outlook", onBack = {}, onAccountAdded = {})
        }
    }

    @PreviewTest
    @Preview(name = "911-add-account-custom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview911AddAccountCustom() {
        DynamicTheme(darkTheme = true) {
            AddAccountFormScreen(
                providerId = "custom",
                onBack = {},
                onAccountAdded = {},
                initialUseDifferentUsername = true,
                initialPasswordVisible = true,
                initialWorking = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "912-composer-cc-bcc-schedule", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview912ComposerCcBccSchedule() {
        DynamicTheme(darkTheme = true) {
            val controller = remember { EmailHtmlEditorController("") }
            AppScaffold(
                title = stringResource(R.string.compose),
                onNavigateBack = {},
                actions = {
                    TextButton(onClick = {}) { Text(stringResource(R.string.later)) }
                },
            ) { padding ->
                Box(modifier = Modifier.fillMaxSize()) {
                    ComposerForm(
                        padding = padding,
                        accounts = listOf(EmailAccount(email = T_WORK)),
                        fromAccount = null,
                        showAccountPicker = false,
                        onOpenAccountPicker = {},
                        onDismissAccountPicker = {},
                        onSelectAccount = {},
                        to = "priya.raman@northgate.co.uk",
                        onToChange = {},
                        cc = "tomasz@northgate.co.uk",
                        onCcChange = {},
                        bcc = "archive@northgate.co.uk",
                        onBccChange = {},
                        showCcBcc = true,
                        onToggleCcBcc = {},
                        onPickContact = {},
                        subject = "",
                        onSubjectChange = {},
                        draftId = null,
                        bodyController = controller,
                        context = LocalContext.current,
                        attachments = emptyList(),
                        onRemoveAttachment = {},
                    )
                    Text(
                        text = stringResource(R.string.body_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 24.dp, top = 72.dp),
                    )
                    PreviewMenuSurface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(padding)
                            .padding(top = 4.dp, end = 12.dp)
                            .width(220.dp),
                    ) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.in_1_hour)) }, onClick = {})
                        DropdownMenuItem(text = { Text(stringResource(R.string.this_evening_6_pm)) }, onClick = {})
                        DropdownMenuItem(text = { Text(stringResource(R.string.tomorrow_8_am)) }, onClick = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "913-composer-sender-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview913ComposerSenderDialog() {
        DynamicTheme(darkTheme = true) {
            val accounts = listOf(EmailAccount(email = T_ME), EmailAccount(email = T_WORK))
            val controller = remember { EmailHtmlEditorController("<p>Draft</p>") }
            ComposerForm(
                padding = PaddingValues(),
                accounts = accounts,
                fromAccount = accounts.first(),
                showAccountPicker = true,
                onOpenAccountPicker = {},
                onDismissAccountPicker = {},
                onSelectAccount = {},
                to = "priya.raman@northgate.co.uk",
                onToChange = {},
                cc = "",
                onCcChange = {},
                bcc = "",
                onBccChange = {},
                showCcBcc = false,
                onToggleCcBcc = {},
                onPickContact = {},
                subject = "Update",
                onSubjectChange = {},
                draftId = null,
                bodyController = controller,
                context = LocalContext.current,
                attachments = emptyList(),
                onRemoveAttachment = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "914-composer-attachments", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview914ComposerAttachments() {
        DynamicTheme(darkTheme = true) {
            val account = EmailAccount(email = T_WORK)
            val controller = remember {
                EmailHtmlEditorController("<p>See attached files.</p>").apply {
                    inlineImages.add(
                        InlineImage(
                            cid = "preview-1@inline.local",
                            localUri = "content://com.vayunmathur.email.preview/wordmark.png".toUri(),
                            mimeType = "image/png",
                            fileName = "wordmark.png",
                            sizeBytes = 24_576L,
                        ),
                    )
                }
            }
            AppScaffold(title = stringResource(R.string.compose), onNavigateBack = {}) { padding ->
                ComposerForm(
                    padding = padding,
                    accounts = listOf(account),
                    fromAccount = account,
                    showAccountPicker = false,
                    onOpenAccountPicker = {},
                    onDismissAccountPicker = {},
                    onSelectAccount = {},
                    to = "priya.raman@northgate.co.uk",
                    onToChange = {},
                    cc = "",
                    onCcChange = {},
                    bcc = "",
                    onBccChange = {},
                    showCcBcc = false,
                    onToggleCcBcc = {},
                    onPickContact = {},
                    subject = "Print package",
                    onSubjectChange = {},
                    draftId = null,
                    bodyController = controller,
                    context = LocalContext.current,
                    attachments = listOf("content://com.vayunmathur.email.preview/print-files.zip".toUri()),
                    onRemoveAttachment = {},
                    overrideTotalBytes = 28L * 1024 * 1024,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "915-composer-toolbar", device = EXPANDED, group = "translate", showSystemUi = true)
    @Composable
    fun Preview915ComposerToolbar() {
        DynamicTheme(darkTheme = true) {
            val controller = remember { EmailHtmlEditorController("<p>Formatting preview.</p>") }
            AppScaffold(
                title = stringResource(R.string.compose),
                onNavigateBack = {},
                bottomBar = {
                    EmailComposerFormatToolbar(
                        controller = controller,
                        onInsertImage = {},
                    )
                },
            ) { padding ->
                Row(
                    modifier = Modifier
                        .padding(padding)
                        .padding(16.dp)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    PreviewMenuSurface(modifier = Modifier.weight(1f)) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.normal)) }, onClick = {})
                        DropdownMenuItem(text = { Text(stringResource(R.string.heading_1)) }, onClick = {})
                        DropdownMenuItem(text = { Text(stringResource(R.string.heading_2)) }, onClick = {})
                        DropdownMenuItem(text = { Text(stringResource(R.string.heading_3)) }, onClick = {})
                    }
                    PreviewMenuSurface(modifier = Modifier.weight(1f)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.left)) },
                            leadingIcon = { IconFormatAlignLeft() },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.center)) },
                            leadingIcon = { IconFormatAlignCenter() },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.right)) },
                            leadingIcon = { IconFormatAlignRight() },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.justify)) },
                            leadingIcon = { IconFormatAlignJustify() },
                            onClick = {},
                        )
                    }
                    PreviewMenuSurface(modifier = Modifier.weight(1f)) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.small)) }, onClick = {})
                        DropdownMenuItem(text = { Text(stringResource(R.string.large)) }, onClick = {})
                        DropdownMenuItem(text = { Text(stringResource(R.string.extra_large)) }, onClick = {})
                    }
                    PreviewMenuSurface(modifier = Modifier.weight(1f)) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.font_default)) }, onClick = {})
                        DropdownMenuItem(text = { Text(stringResource(R.string.sans)) }, onClick = {})
                        DropdownMenuItem(text = { Text(stringResource(R.string.serif)) }, onClick = {})
                        DropdownMenuItem(text = { Text(stringResource(R.string.monospace)) }, onClick = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "916-composer-text-color", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview916ComposerTextColor() {
        DynamicTheme(darkTheme = true) {
            EmailColorPickerDialog(
                title = stringResource(R.string.text_color),
                onDismiss = {},
                onColorSelected = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "917-composer-highlight", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview917ComposerHighlight() {
        DynamicTheme(darkTheme = true) {
            EmailColorPickerDialog(
                title = stringResource(R.string.highlight),
                onDismiss = {},
                onColorSelected = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "918-outbox-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview918OutboxFailed() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.outbox),
                onNavigateBack = {},
                actions = {
                    TextButton(onClick = {}) { Text(stringResource(R.string.send_now)) }
                },
            ) { padding ->
                OutboxContent(
                    outbox = listOf(
                        OutboxEntry(
                            id = 1,
                            accountEmail = T_WORK,
                            to = "priya.raman@northgate.co.uk",
                            subject = "",
                            body = "Attached are the final files.",
                            createdAt = T_FIXED_TIME,
                            attemptCount = 0,
                            lastError = "Auth error",
                        ),
                    ),
                    hasLoaded = true,
                    onDelete = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "919-outbox-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview919OutboxEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.outbox), onNavigateBack = {}) { padding ->
                OutboxContent(
                    outbox = emptyList(),
                    hasLoaded = true,
                    onDelete = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "920-drafts-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview920DraftsEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.drafts), onNavigateBack = {}) { padding ->
                DraftsContent(
                    drafts = emptyList(),
                    hasLoaded = true,
                    onOpenDraft = {},
                    onDelete = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "921-settings-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview921SettingsPlaceholder() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.settings), onNavigateBack = {}) { padding ->
                Box(modifier = Modifier.padding(padding).padding(16.dp)) {
                    SettingsContent(
                        accounts = listOf(
                            EmailAccount(
                                email = T_WORK,
                                signature = "",
                                passwordEncrypted = byteArrayOf(1),
                                passwordIv = byteArrayOf(1),
                            ),
                        ),
                        blocked = emptyList(),
                        loadRemoteImages = false,
                        onLoadRemoteImagesChange = {},
                        onSaveSignature = { _, _ -> },
                        onAllowInsecureChange = { _, _ -> },
                        onUnblock = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "922-eml-viewer-details", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview922EmlViewerDetails() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.e_mail_file), onNavigateBack = {}) { padding ->
                EmlViewerContent(
                    parsed = ParsedEml(
                        message = EmailMessage(
                            accountEmail = T_WORK,
                            folderName = "INBOX",
                            id = 7002,
                            subject = "Signed copy",
                            from = "Hannah Boyce <h.boyce@ashgrovelegal.com>",
                            to = T_WORK,
                            cc = "tomasz@northgate.co.uk",
                            date = "Mon Jul 27 10:05:52 GMT 2026",
                            body = null,
                            isRead = true,
                            hasAttachments = true,
                        ),
                        emlAttachments = listOf(
                            EmlAttachment("contract.pdf", "application/pdf", ByteArray(2048)),
                        ),
                    ),
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "923-eml-viewer-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview923EmlViewerError() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.e_mail_file), onNavigateBack = {}) { padding ->
                Box(modifier = Modifier.padding(padding).fillMaxSize()) {
                    EmlViewerErrorState(error = null, onRetry = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "924-widget-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview924WidgetEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.unified_inbox_label)) { padding ->
                Box(
                    modifier = Modifier
                        .padding(padding)
                        .padding(24.dp)
                        .fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Card(modifier = Modifier.fillMaxWidth().height(220.dp)) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconInbox(modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    stringResource(R.string.unified_inbox_label),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                IconEdit(modifier = Modifier.size(20.dp))
                            }
                            HorizontalDivider()
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(R.string.no_recent_emails),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "925-snackbars-account", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview925SnackbarsAccount() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.settings), onNavigateBack = {}) { padding ->
                Column(
                    modifier = Modifier
                        .padding(padding)
                        .padding(16.dp)
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                ) {
                    PreviewSnackbar(stringResource(R.string.account_added))
                    PreviewSnackbar(stringResource(R.string.added, T_OUTLOOK))
                    PreviewSnackbar(stringResource(R.string.oauth_sign_in_failed))
                    PreviewSnackbar(stringResource(R.string.signature_saved))
                    PreviewSnackbar(stringResource(R.string.password_saved))
                    PreviewSnackbar(stringResource(R.string.accounts_restored_need_password))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "926-snackbars-messages", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview926SnackbarsMessages() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.unified_inbox_label)) { padding ->
                Column(
                    modifier = Modifier
                        .padding(padding)
                        .padding(16.dp)
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                ) {
                    PreviewSnackbar(
                        message = stringResource(R.string.message_deleted),
                        actionLabel = stringResource(R.string.undo),
                    )
                    PreviewSnackbar(stringResource(R.string.snoozed))
                    PreviewSnackbar(stringResource(R.string.sender_blocked))
                    PreviewSnackbar(stringResource(R.string.saved_as_eml))
                    PreviewSnackbar(stringResource(R.string.save_failed, "Disk full"))
                    PreviewSnackbar(stringResource(R.string.no_app_can_open_this_file))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "927-snackbars-unsubscribe", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview927SnackbarsUnsubscribe() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.conversation), onNavigateBack = {}) { padding ->
                Column(
                    modifier = Modifier
                        .padding(padding)
                        .padding(16.dp)
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                ) {
                    PreviewSnackbar(stringResource(R.string.unsubscribing))
                    PreviewSnackbar(stringResource(R.string.unsubscribed))
                    PreviewSnackbar(stringResource(R.string.unsubscribe_failed))
                    PreviewSnackbar(stringResource(R.string.couldn_t_open_unsubscribe_page))
                    PreviewSnackbar(stringResource(R.string.saved_to_downloads))
                    PreviewSnackbar(stringResource(R.string.download_failed, "Network error"))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "928-snackbars-compose", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview928SnackbarsCompose() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.outbox), onNavigateBack = {}) { padding ->
                Column(
                    modifier = Modifier
                        .padding(padding)
                        .padding(16.dp)
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                ) {
                    PreviewSnackbar(stringResource(R.string.scheduled))
                    PreviewSnackbar(stringResource(R.string.message_sent))
                    PreviewSnackbar(stringResource(R.string.saved_to_outbox, "No network"))
                    PreviewSnackbar(pluralStringResource(R.plurals.retrying_pending_messages, 2, 2))
                    PreviewSnackbar(stringResource(R.string.deleted_from_outbox))
                }
            }
        }
    }
}

@Composable
private fun PreviewMenuSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            content()
        }
    }
}

@Composable
private fun PreviewSnackbar(
    message: String,
    actionLabel: String? = null,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null) {
                TextButton(onClick = {}) {
                    Text(
                        text = actionLabel,
                        color = MaterialTheme.colorScheme.inversePrimary,
                    )
                }
            }
        }
    }
}

private val TRANSLATE_INBOX = listOf(
    EmailPreview(
        accountEmail = T_WORK,
        folderName = "INBOX",
        id = 5121,
        subject = "",
        from = "Priya Raman <priya.raman@northgate.co.uk>",
        date = "Tue Jul 28 09:14:02 GMT 2026",
        isRead = false,
        peekContent = "The board signed off on option B this morning.",
    ),
    EmailPreview(
        accountEmail = T_ME,
        folderName = "INBOX",
        id = 4407,
        subject = "Your invoice for July is ready",
        from = "Fastmail Billing <billing@fastmail.com>",
        date = "Tue Jul 28 07:02:40 GMT 2026",
        isRead = true,
        hasAttachments = true,
        peekContent = "Invoice FM-2026-07 has been paid.",
    ),
)

private val TRANSLATE_THREAD = listOf(
    EmailMessage(
        accountEmail = T_WORK,
        folderName = "INBOX",
        id = 5119,
        threadId = "thread-review",
        subject = "Re: Northgate rebrand — final round",
        from = "Sam Whitfield <s.whitfield@northgate.co.uk>",
        to = T_WORK,
        date = "Tue Jul 28 09:14:02 GMT 2026",
        body = "Agreed on B. One change: shorten the descender slightly.\n\n" +
            "On Mon Jul 27 Priya Raman wrote:\n" +
            "> Sam — three options attached from the studio.",
        isRead = true,
    ),
)
