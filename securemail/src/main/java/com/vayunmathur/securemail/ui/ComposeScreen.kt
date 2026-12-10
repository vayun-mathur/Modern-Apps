package com.vayunmathur.securemail.ui

import android.app.Activity
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.securemail.R
import com.vayunmathur.securemail.data.MailIdentity
import com.vayunmathur.securemail.platform.MailUiState
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/**
 * Compose: no top app bar (full-bleed form); recipients as Enter-to-add
 * chips (To/Cc/Bcc) with a contacts-picker `+`; subject single-line
 * (`Next`), body multi-line (`Done`). Draft recipients live in the ViewModel
 * so picker navigation doesn't wipe them.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
@Composable
fun ComposeScreen(
    state: MailUiState,
    identities: List<MailIdentity>,
    draftFrom: String?,
    onSelectFrom: (String) -> Unit,
    draftTo: List<String>,
    draftCc: List<String>,
    draftBcc: List<String>,
    initialSubject: String,
    initialBody: String,
    onAddRecipient: (Int, String) -> Boolean,
    onRemoveRecipient: (Int, String) -> Unit,
    onSend: (List<String>, List<String>, List<String>, String, String, String?) -> Unit,
    onLeave: (subject: String, body: String) -> Unit,
    onDiscard: () -> Unit,
    onAutosave: (subject: String, body: String) -> Unit = { _, _ -> },
    onConsumeMessage: () -> Unit = {},
) {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val invalidOrDuplicateAddress = stringResource(R.string.compose_invalid_or_duplicate_address)
    val enterValidEmail = stringResource(R.string.compose_enter_valid_email)
    ConsumeMessage(state.message, messenger, onConsumeMessage)
    var subject by remember { mutableStateOf(initialSubject) }
    var body by remember { mutableStateOf(initialBody) }
    val scope = rememberCoroutineScope()
    var pickTarget by remember { mutableIntStateOf(0) }
    var pickTick by remember { mutableIntStateOf(0) }
    val contactPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val email = result.data?.data?.let { contactEmail(context, it) }
            if (!email.isNullOrBlank()) {
                if (!onAddRecipient(pickTarget, email)) {
                    scope.launch { messenger.show(invalidOrDuplicateAddress) }
                }
            }
        }
    }
    LaunchedEffect(pickTick) {
        if (pickTick > 0) {
            contactPicker.launch(
                Intent(
                    Intent.ACTION_PICK,
                    ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                ),
            )
        }
    }
    val allRecipients = draftTo + draftCc + draftBcc
    // Draft autosave: debounce subject/body edits and persist the draft
    // (mirrors email's 800ms autosave) so process death doesn't lose work.
    // The first emission is the initial composition, which needs no save.
    val currentTo = rememberUpdatedState(draftTo)
    val currentCc = rememberUpdatedState(draftCc)
    val currentBcc = rememberUpdatedState(draftBcc)
    val currentFrom = rememberUpdatedState(draftFrom)
    LaunchedEffect(Unit) {
        var isInitial = true
        snapshotFlow {
            listOf(subject, body, currentTo.value, currentCc.value, currentBcc.value, currentFrom.value)
        }
            .debounce(800)
            .collect {
                if (isInitial) {
                    isInitial = false
                } else {
                    onAutosave(subject, body)
                }
            }
    }
    // Back saves the composition as a draft (handled by the caller); Discard drops it.
    BackHandler { onLeave(subject, body) }
    // No top app bar by design; one union keeps the form clear of the status
    // bar / camera cutout and above the keyboard. Stacking systemBarsPadding
    // and imePadding would add both bottoms (navigation bar + keyboard)
    // when the keyboard is open, lifting the form a navigation-bar height
    // too far — a visible keyboard already covers the navigation bar.
    DesktopMaxWidthContainer(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (identities.size > 1) {
                FromPicker(identities, draftFrom, onSelectFrom)
            }
            RecipientChipField(
                label = stringResource(R.string.to_label),
                recipients = draftTo,
                onAdd = { onAddRecipient(0, it) },
                onRemove = { onRemoveRecipient(0, it) },
                onPickContact = { pickTarget = 0; pickTick++ },
                onInvalid = { scope.launch { messenger.show(enterValidEmail) } },
            )
            RecipientChipField(
                label = stringResource(R.string.compose_cc),
                recipients = draftCc,
                onAdd = { onAddRecipient(1, it) },
                onRemove = { onRemoveRecipient(1, it) },
                onPickContact = { pickTarget = 1; pickTick++ },
                onInvalid = { scope.launch { messenger.show(enterValidEmail) } },
            )
            RecipientChipField(
                label = stringResource(R.string.compose_bcc),
                recipients = draftBcc,
                onAdd = { onAddRecipient(2, it) },
                onRemove = { onRemoveRecipient(2, it) },
                onPickContact = { pickTarget = 2; pickTick++ },
                onInvalid = { scope.launch { messenger.show(enterValidEmail) } },
            )
            OutlinedTextField(
                value = subject,
                onValueChange = { subject = it },
                label = { Text(stringResource(R.string.compose_subject)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                ),
            )
            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text(stringResource(R.string.message_label)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 8,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Default,
                ),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        scope.launch {
                            onSend(draftTo, draftCc, draftBcc, subject.trim(), body, null)
                        }
                    },
                    enabled = !state.busy && allRecipients.isNotEmpty() && body.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (state.busy) stringResource(R.string.compose_sending) else stringResource(R.string.compose_send),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(onClick = onDiscard, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.compose_discard), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Chooses which own address (primary or alias) the message is sent from. */
@Composable
private fun FromPicker(identities: List<MailIdentity>, selected: String?, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = identities.firstOrNull { it.address == selected } ?: identities.first()
    Box {
        TextButton(onClick = { open = true }) {
            Text(
                stringResource(R.string.compose_from_format, current.address),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            identities.forEach { identity ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(identity.address, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val label = if (identity.isPrimary) stringResource(R.string.identity_primary) else identity.label
                            if (label.isNotBlank()) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    onClick = {
                        onSelect(identity.address)
                        open = false
                    },
                )
            }
        }
    }
}

/** Reads the email address from a contact-picker result URI (per-item grant, no permission needed). */
internal fun contactEmail(context: android.content.Context, uri: android.net.Uri): String? =
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
            null,
            null,
            null,
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
