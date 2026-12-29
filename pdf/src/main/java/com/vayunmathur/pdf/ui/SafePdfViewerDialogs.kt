package com.vayunmathur.pdf.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.pdf.R

/** Password gate for encrypted PDFs. */
@Composable
internal fun SafePdfPasswordPrompt(
    pwInput: String,
    onPwInput: (String) -> Unit,
    pwError: Boolean,
    onOpen: () -> Unit,
    onBack: () -> Unit,
) {
    val canOpen = pwInput.isNotEmpty()
    com.vayunmathur.library.ui.AlertDialog(
        onDismissRequest = { onBack() },
        title = { Text(stringResource(R.string.password_required)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (pwError) {
                    Text(
                        text = stringResource(R.string.incorrect_password),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
                TextField(
                    value = pwInput,
                    onValueChange = onPwInput,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { if (canOpen) onOpen() }),
                    placeholder = { Text(stringResource(R.string.password)) },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onOpen, enabled = canOpen) {
                Text(stringResource(R.string.open))
            }
        },
        dismissButton = { TextButton({ onBack() }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Note / callout / style / encrypt dialogs driven by [SafePdfViewerState]. */
@Composable
internal fun SafePdfPendingDialogs(
    state: SafePdfViewerState,
    document: com.vayunmathur.pdf.platform.SafePdfDocument?,
    launchers: SafePdfLauncherSet,
) {
    state.pendingNote?.let { (page, pt) ->
        var noteText by rememberSaveable(page, pt.x, pt.y) { mutableStateOf("") }
        val trimmed = noteText.trim()
        com.vayunmathur.library.ui.AlertDialog(
            onDismissRequest = { state.pendingNote = null },
            title = { Text(stringResource(R.string.sticky_note)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 5,
                        placeholder = { Text(stringResource(R.string.note_text)) },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { state.createNote(document, page, pt, trimmed) },
                    enabled = trimmed.isNotEmpty(),
                ) { Text(stringResource(R.string.add)) }
            },
            dismissButton = { TextButton({ state.pendingNote = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    state.pendingCallout?.let { (page, a, b) ->
        var calloutText by rememberSaveable(page, a.x, a.y, b.x, b.y) { mutableStateOf("") }
        val trimmed = calloutText.trim()
        val submitCallout = {
            if (trimmed.isNotEmpty()) state.createCallout(document, page, a, b, trimmed)
        }
        com.vayunmathur.library.ui.AlertDialog(
            onDismissRequest = { state.pendingCallout = null },
            title = { Text(stringResource(R.string.callout)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextField(
                        value = calloutText,
                        onValueChange = { calloutText = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitCallout() }),
                        placeholder = { Text(stringResource(R.string.callout_text)) },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = submitCallout,
                    enabled = trimmed.isNotEmpty(),
                ) { Text(stringResource(R.string.add)) }
            },
            dismissButton = { TextButton({ state.pendingCallout = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (state.showStyle) {
        StyleDialog(
            color = state.color,
            onColor = { state.color = it },
            opacity = state.opacity,
            onOpacity = { state.opacity = it },
            strokeWidth = state.strokeWidth,
            onWidth = { state.strokeWidth = it },
            onDismiss = { state.showStyle = false },
        )
    }

    if (state.showEncrypt) {
        // Deliberately remember (never rememberSaveable): never persist PDF passwords.
        var pw by remember { mutableStateOf("") }
        val canSave = pw.isNotEmpty()
        val submitEncrypt = {
            if (canSave) {
                state.showEncrypt = false
                state.pendingEncryptPw = pw
                launchers.saveEncrypted()
            }
        }
        com.vayunmathur.library.ui.AlertDialog(
            onDismissRequest = { state.showEncrypt = false },
            title = { Text(stringResource(R.string.encrypt_with_password)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextField(
                        value = pw,
                        onValueChange = { pw = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                        keyboardActions = KeyboardActions(onDone = { submitEncrypt() }),
                        placeholder = { Text(stringResource(R.string.password)) },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = submitEncrypt,
                    enabled = canSave,
                ) { Text(stringResource(R.string.save_encrypted)) }
            },
            dismissButton = { TextButton({ state.showEncrypt = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    SafePdfContentEditDialogs(
        state = state,
        document = document,
    )
}
