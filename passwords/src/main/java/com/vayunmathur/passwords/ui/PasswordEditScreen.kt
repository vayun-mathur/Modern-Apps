package com.vayunmathur.passwords.ui
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.InputChip
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.domain.PendingWebsite
import com.vayunmathur.passwords.domain.withPendingWebsite
import com.vayunmathur.passwords.platform.PasswordEditUiState
import com.vayunmathur.passwords.platform.PasswordsActions

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun PasswordEditScreen(
    state: PasswordEditUiState,
    actions: PasswordsActions,
    onBack: () -> Unit = {},
    /** Called with the assigned id after a brand-new entry is saved. */
    onCreated: (Long) -> Unit = {},
) {
    val draft = state.draft
    val current = draft ?: state.saved
    val expanded = isExpandedWidth()

    // Non-secret form chrome survives configuration/process recreation; showPassword
    // deliberately resets to masked.
    var websiteInput by rememberSaveable(current.id) { mutableStateOf("") }
    var showPassword by remember(current.id) { mutableStateOf(false) }

    var saveError by rememberSaveable(current.id) { mutableStateOf<String?>(null) }
    val nameRequired = stringResource(R.string.name_required)
    val websiteInvalid = stringResource(R.string.website_invalid)
    val focusManager = LocalFocusManager.current

    /**
     * Commits the website field's pending text into the draft. Returns false when
     * the text cannot be a website: the error is shown and the text is kept, so it
     * is never silently dropped. Blank text is not an error (no website pending).
     */
    fun addWebsiteFromInput(): Boolean {
        if (websiteInput.isBlank()) {
            websiteInput = ""
            return true
        }
        var rejected = false
        actions.updateDraft { d ->
            when (val result = d.withPendingWebsite(websiteInput)) {
                is PendingWebsite.Accepted -> result.password
                is PendingWebsite.Rejected -> {
                    rejected = true
                    d
                }
            }
        }
        if (rejected) {
            saveError = websiteInvalid
            return false
        }
        saveError = null
        websiteInput = ""
        return true
    }

    DetailScaffold(
        title = if (current.id == 0L) stringResource(R.string.add_password) else stringResource(R.string.edit_password),
        onNavigateBack = onBack,
        actions = {
            Button(onClick = {
                val d = draft ?: return@Button
                if (d.name.isBlank()) {
                    saveError = nameRequired
                    return@Button
                }
                // Normalize empty TOTP to null and trim non-secret fields before saving.
                // The website field's pending text is deliberately not committed here:
                // it is added only via the field's IME action or its trailing + icon.
                actions.updateDraft {
                    it.copy(
                        name = it.name.trim(),
                        username = it.username.trim(),
                        email = it.email.trim(),
                        totpSecret = it.totpSecret?.trim()?.ifBlank { null },
                    )
                }
                if (d.id == 0L) {
                    actions.saveDraft { newId -> onCreated(newId) }
                } else {
                    actions.saveDraft()
                    onBack()
                }
            }) {
                Text(stringResource(UiR.string.save))
            }
        },
    ) {
        saveError?.let { errorText ->
            Text(
                errorText,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Card(shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // The name is the one field with an unambiguous counterpart on the detail page.
                // Null on a brand-new entry, whose id is 0 until it is first saved.
                LabeledTextField(
                    value = current.name,
                    onValueChange = { v ->
                        if (saveError == nameRequired) saveError = null
                        actions.updateDraft { it.copy(name = v) }
                    },
                    label = stringResource(UiR.string.name),
                    imeAction = ImeAction.Next,
                    isError = saveError == nameRequired,
                    sharedTextKey = "password-name-${current.id}".takeIf { current.id != 0L },
                )
                AdaptiveFieldPair(
                    expanded = expanded,
                    first = { fieldModifier ->
                        OutlinedTextField(
                            value = current.username,
                            onValueChange = { v -> actions.updateDraft { it.copy(username = v) } },
                            label = { Text(stringResource(R.string.label_username)) },
                            singleLine = true,
                            modifier = fieldModifier,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        )
                    },
                    second = { fieldModifier ->
                        OutlinedTextField(
                            value = current.email,
                            onValueChange = { v -> actions.updateDraft { it.copy(email = v) } },
                            label = { Text(stringResource(UiR.string.email)) },
                            singleLine = true,
                            modifier = fieldModifier,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next,
                            ),
                        )
                    },
                )
            }
        }

        Card(shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AdaptiveFieldPair(
                    expanded = expanded,
                    first = { fieldModifier ->
                        OutlinedTextField(
                            value = current.password,
                            onValueChange = { v -> actions.updateDraft { it.copy(password = v) } },
                            label = { Text(stringResource(R.string.label_password)) },
                            singleLine = true,
                            modifier = fieldModifier,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Next,
                            ),
                            visualTransformation =
                                if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { showPassword = !showPassword }) {
                                    Text(
                                        if (showPassword) stringResource(R.string.hide)
                                        else stringResource(R.string.show),
                                    )
                                }
                            },
                        )
                    },
                    second = { fieldModifier ->
                        OutlinedTextField(
                            value = current.totpSecret ?: "",
                            onValueChange = { v -> actions.updateDraft { it.copy(totpSecret = v) } },
                            label = { Text(stringResource(R.string.label_totp_secret)) },
                            singleLine = true,
                            modifier = fieldModifier,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Next,
                            ),
                        )
                    },
                )
            }
        }

            Card(shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = current.note,
                        onValueChange = { v -> actions.updateDraft { it.copy(note = v) } },
                        label = { Text(stringResource(UiR.string.note)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = false,
                        minLines = 3,
                    )
                }
            }

            Card(shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Input for websites: the custom IME Add action (plus icon on
                    // MA Keyboard, "Add" label elsewhere) or the trailing + icon
                    // adds the typed text to the list below.
                    val addActionLabel = stringResource(UiR.string.add)
                    InterceptPlatformTextInput(
                        interceptor = { request, nextHandler ->
                            nextHandler.startInputMethod(
                                PlatformTextInputMethodRequest { outAttributes ->
                                    request.createInputConnection(outAttributes).also {
                                        outAttributes.actionLabel = addActionLabel
                                        outAttributes.actionId = EditorInfo.IME_ACTION_DONE
                                        outAttributes.extras = (outAttributes.extras ?: Bundle()).apply {
                                            putString(IME_EXTRA_CUSTOM_ACTION, IME_CUSTOM_ACTION_ADD)
                                        }
                                    }
                                },
                            )
                        },
                    ) {
                        OutlinedTextField(
                            value = websiteInput,
                            onValueChange = {
                                websiteInput = it
                                if (saveError == websiteInvalid) saveError = null
                            },
                            label = { Text(stringResource(R.string.label_add_website)) },
                            singleLine = true,
                            isError = saveError == websiteInvalid,
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = {
                                addWebsiteFromInput()
                                focusManager.clearFocus()
                            }),
                            trailingIcon = {
                                IconButton(
                                    onClick = { addWebsiteFromInput() },
                                    enabled = websiteInput.isNotBlank(),
                                ) {
                                    IconAdd()
                                }
                            },
                        )
                    }

                    // websites preview as chips with remove X
                    if (current.websites.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for ((index, w) in current.websites.withIndex()) {
                                val removeLabel = stringResource(R.string.remove_website_action, w)
                                InputChip(
                                    selected = true,
                                    onClick = {
                                        actions.updateDraft { d ->
                                            d.copy(websites = d.websites.filterIndexed { i, _ -> i != index })
                                        }
                                    },
                                    label = { Text(w, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier
                                        .padding(vertical = 4.dp)
                                        .semantics { onClick(label = removeLabel, action = null) },
                                    trailingIcon = { IconClose() },
                                )
                            }
                        }
                    }
                }
            }
    }
}

private const val IME_EXTRA_CUSTOM_ACTION = "com.vayunmathur.ime.action"
private const val IME_CUSTOM_ACTION_ADD = "add"

@Composable
private fun AdaptiveFieldPair(
    expanded: Boolean,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    if (expanded) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            first(Modifier.weight(1f))
            second(Modifier.weight(1f))
        }
    } else {
        first(Modifier.fillMaxWidth())
        second(Modifier.fillMaxWidth())
    }
}
