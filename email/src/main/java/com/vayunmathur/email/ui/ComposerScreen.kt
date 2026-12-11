package com.vayunmathur.email.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.email.R
import com.vayunmathur.email.platform.EmailDraftActions
import com.vayunmathur.email.platform.EmailViewModel
import com.vayunmathur.email.ui.composer.EmailHtmlEditorController
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconAttachment
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSend
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, kotlinx.coroutines.FlowPreview::class)
@Composable
fun ComposerScreen(
    viewModel: EmailViewModel,
    initialTo: String = "",
    initialSubject: String = "",
    initialBody: String = "",
    inReplyTo: String? = null,
    references: String? = null,
    draftId: Long? = null,
    onBack: () -> Unit,
) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle(emptyList())
    val selectedAccount by viewModel.selectedAccount.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    var fromAccountEmail by rememberSaveable { mutableStateOf<String?>(null) }
    val fromAccount = remember(fromAccountEmail, selectedAccount, accounts) {
        accounts.firstOrNull { it.email == fromAccountEmail } ?: selectedAccount ?: accounts.firstOrNull()
    }

    var to by rememberSaveable { mutableStateOf(initialTo) }
    var cc by rememberSaveable { mutableStateOf("") }
    var bcc by rememberSaveable { mutableStateOf("") }
    var showCcBcc by rememberSaveable { mutableStateOf(false) }
    var subject by rememberSaveable { mutableStateOf(initialSubject) }
    var savedBodyHtml by rememberSaveable { mutableStateOf(initialBody) }
    var savedInlineJson by rememberSaveable { mutableStateOf("[]") }
    val bodyController = remember {
        EmailHtmlEditorController(savedBodyHtml).apply {
            val restored = EmailDraftActions.decodeInlineImages(
                com.vayunmathur.email.data.DraftEntry(accountEmail = "", inlineImageJson = savedInlineJson),
            )
            if (restored.isNotEmpty()) restoreInlineImages(restored)
        }
    }
    var sending by remember { mutableStateOf(false) }
    var attachmentUriStrings by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val attachments = remember(attachmentUriStrings) { attachmentUriStrings.map { it.toUri() } }

    var showAccountPicker by rememberSaveable { mutableStateOf(false) }
    var showSchedule by rememberSaveable { mutableStateOf(false) }

    var pickTarget by rememberSaveable { mutableIntStateOf(0) }
    val contactPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val contactUri = result.data?.data ?: return@rememberLauncherForActivityResult
            scope.launch {
                val email = withContext(Dispatchers.IO) { contactEmail(context, contactUri) }
                if (!email.isNullOrBlank()) {
                    when (pickTarget) {
                        0 -> to = appendRecipient(to, email)
                        1 -> cc = appendRecipient(cc, email)
                        2 -> bcc = appendRecipient(bcc, email)
                    }
                }
            }
        }
    }
    val pickContact: (Int) -> Unit = { target ->
        pickTarget = target
        runCatching {
            contactPicker.launch(
                Intent(Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Email.CONTENT_URI),
            )
        }.onFailure { e ->
            Log.status("Composer", "Contact picker unavailable: ${e.message}", e)
            AppMessages.show(resources.getString(R.string.no_app_can_open_this_file))
        }
    }

    var currentDraftId by rememberSaveable { mutableStateOf(draftId) }
    var draftLoaded by rememberSaveable { mutableStateOf(draftId == null) }
    LaunchedEffect(draftId, draftLoaded) {
        if (draftId != null && !draftLoaded) {
            viewModel.draftsActions.load(draftId)?.let { d ->
                to = d.to
                cc = d.cc
                bcc = d.bcc
                if (d.cc.isNotBlank() || d.bcc.isNotBlank()) showCcBcc = true
                subject = d.subject
                savedBodyHtml = d.body
                bodyController.setHtml(d.body)
                savedInlineJson = d.inlineImageJson
                bodyController.restoreInlineImages(EmailDraftActions.decodeInlineImages(d))
                fromAccountEmail = d.accountEmail
            }
            draftLoaded = true
        }
    }

    var appliedSignature by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(fromAccount) {
        if (draftId != null) return@LaunchedEffect
        val block = signatureBlockHtml(fromAccount)
        if (block != appliedSignature) {
            val t = bodyController.html
            val newText = when {
                appliedSignature.isEmpty() -> t + block
                t.endsWith(appliedSignature) -> t.removeSuffix(appliedSignature) + block
                else -> t + block
            }
            savedBodyHtml = newText
            bodyController.setHtml(newText)
            appliedSignature = block
        }
    }

    LaunchedEffect(fromAccount, draftLoaded) {
        val acc = fromAccount
        if (!draftLoaded || acc == null) return@LaunchedEffect
        snapshotFlow {
            listOf(to, cc, bcc, subject, bodyController.html) +
                bodyController.inlineImages.map { "${it.cid}:${it.localUri}" }
        }
            .debounce(800)
            .collect {
                val hasContent = to.isNotBlank() || cc.isNotBlank() || bcc.isNotBlank() ||
                    subject.isNotBlank() || bodyController.html.isNotBlank()
                if (hasContent) {
                    viewModel.draftsActions.save(
                        currentDraftId, acc.email, to, cc, bcc, subject, bodyController.html,
                        inlineImages = bodyController.toInlineAttachments(),
                    ) { id ->
                        currentDraftId = id
                    }
                }
            }
    }

    // Keep saveable body/inline snapshots in sync and clean up orphan inline images.
    LaunchedEffect(bodyController.html, bodyController.inlineImages.size) {
        savedBodyHtml = bodyController.html
        bodyController.inlineCleanupOrphans()
        savedInlineJson = EmailDraftActions.encodeInlineImages(bodyController.toInlineAttachments())
    }

    val handleInlineUri: (Uri?) -> Unit = { uri ->
        if (uri != null) {
            scope.launch {
                val (finalUri, mime, name) = withContext(Dispatchers.IO) {
                    val resolvedMime = context.contentResolver.getType(uri) ?: "image/jpeg"
                    val resolvedName = uriName(context, uri)
                    val cached = copyInlineToCache(context, uri, resolvedName)
                    Triple(cached ?: uri, resolvedMime, resolvedName)
                }
                bodyController.insertInlineImage(context, finalUri, mime, name)
            }
        }
    }

    // Attachment launchers
    val attachmentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) attachmentUriStrings = attachmentUriStrings + uris.map { it.toString() }
    }

    // Inline image pickers: use PickVisualMedia + fallback GetContent image/*
    val inlineFallbackLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent(), handleInlineUri)
    val pickVisualLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), handleInlineUri)
    val launchInlinePicker: () -> Unit = {
        runCatching {
            pickVisualLauncher.launch(
                androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        }.onFailure {
            runCatching { inlineFallbackLauncher.launch("image/*") }.onFailure { fallbackErr ->
                Log.status("Composer", "Image picker unavailable: ${fallbackErr.message}", fallbackErr)
                AppMessages.show(resources.getString(R.string.no_app_can_open_this_file))
            }
        }
    }

    AppScaffold(
        title = stringResource(R.string.compose),
        onNavigateBack = onBack,
        actions = {
            IconButton(onClick = {
                runCatching { attachmentLauncher.launch("*/*") }.onFailure { e ->
                    Log.status("Composer", "Attachment picker unavailable: ${e.message}", e)
                    AppMessages.show(resources.getString(R.string.no_app_can_open_this_file))
                }
            }) {
                IconAttachment()
            }
            IconButton(onClick = launchInlinePicker) {
                com.vayunmathur.library.ui.IconImage()
            }
            // Mirror securemail's ComposeScreen gate: Send needs at least
            // one recipient and a non-blank body (HTML stripped for the check).
            val hasRecipient = to.isNotBlank() || cc.isNotBlank() || bcc.isNotBlank()
            val hasBody = bodyController.html.replace(Regex("<[^>]*>"), "").isNotBlank()
            val canSchedule = !sending && fromAccount != null && hasRecipient &&
                (hasBody || subject.isNotBlank() || attachments.isNotEmpty())
            Box {
                TextButton(onClick = { showSchedule = true }, enabled = canSchedule) {
                    Text(stringResource(R.string.later))
                }
                DropdownMenu(expanded = showSchedule, onDismissRequest = { showSchedule = false }) {
                    val schedule = { at: Long ->
                        showSchedule = false
                        fromAccount?.let { acc ->
                            viewModel.send.schedule(
                                account = acc, to = to.trim(), subject = subject.trim(),
                                body = bodyController.html,
                                asHtml = true,
                                cc = cc.trim().ifBlank { null }, bcc = bcc.trim().ifBlank { null },
                                attachments = attachments,
                                inlineImages = bodyController.toInlineAttachments(),
                                inReplyTo = inReplyTo,
                                references = references, scheduledAt = at,
                            ) { currentDraftId?.let { viewModel.draftsActions.delete(it) } }
                            AppMessages.show(resources.getString(R.string.scheduled))
                            onBack()
                        }
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.in_1_hour)) }, onClick = { schedule(System.currentTimeMillis() + 3_600_000L) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.this_evening_6_pm)) }, onClick = { schedule(scheduleTime(18, sameDay = true)) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.tomorrow_8_am)) }, onClick = { schedule(scheduleTime(8, sameDay = false)) })
                }
            }
            IconButton(onClick = {
                val acc = fromAccount ?: return@IconButton
                sending = true
                viewModel.send.sendFrom(
                    account = acc,
                    to = to.trim(),
                    subject = subject.trim(),
                    body = bodyController.html,
                    asHtml = true,
                    cc = cc.trim().ifBlank { null },
                    bcc = bcc.trim().ifBlank { null },
                    attachments = attachments,
                    inlineImages = bodyController.toInlineAttachments(),
                    inReplyTo = inReplyTo,
                    references = references,
                    onSuccess = {
                        sending = false
                        currentDraftId?.let { viewModel.draftsActions.delete(it) }
                        AppMessages.show(resources.getString(R.string.message_sent))
                        onBack()
                    },
                    onError = { err ->
                        sending = false
                        if (!err.endsWith("(and outbox save failed)")) {
                            currentDraftId?.let { viewModel.draftsActions.delete(it) }
                        }
                        AppMessages.show(resources.getString(R.string.saved_to_outbox, err))
                        onBack()
                    }
                )
            }, enabled = !sending && fromAccount != null && hasRecipient && hasBody) {
                // Busy affordance is the disabled state above; no spinner icon.
                IconSend()
            }
        },
        bottomBar = {
            if (bodyController.focused) {
                EmailComposerFormatToolbar(
                    controller = bodyController,
                    onInsertImage = launchInlinePicker,
                )
            }
        },
    ) { padding ->
        ComposerForm(
            padding = padding,
            accounts = accounts,
            fromAccount = fromAccount,
            showAccountPicker = showAccountPicker,
            onOpenAccountPicker = { showAccountPicker = true },
            onDismissAccountPicker = { showAccountPicker = false },
            onSelectAccount = { fromAccountEmail = it.email; showAccountPicker = false },
            to = to,
            onToChange = { to = it },
            cc = cc,
            onCcChange = { cc = it },
            bcc = bcc,
            onBccChange = { bcc = it },
            showCcBcc = showCcBcc,
            onToggleCcBcc = { showCcBcc = !showCcBcc },
            onPickContact = pickContact,
            subject = subject,
            onSubjectChange = { subject = it },
            draftId = draftId,
            bodyController = bodyController,
            context = context,
            attachments = attachments,
            onRemoveAttachment = { uri -> attachmentUriStrings = attachmentUriStrings - uri.toString() },
        )
    }
}
