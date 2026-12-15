package com.vayunmathur.passwords.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconKey
import com.vayunmathur.library.ui.IconLink
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.platform.PasswordUiState
import com.vayunmathur.passwords.platform.PasswordsActions

@Composable
fun PasswordScreen(
    state: PasswordUiState,
    actions: PasswordsActions,
    onBack: () -> Unit = {},
    onEdit: () -> Unit = {},
    onOpenPasskey: (Long) -> Unit = {},
    /**
     * Seed for the screen's own UI-only state. The app always takes the default; a preview
     * can set it to capture the revealed form without driving the reveal button.
     */
    initialShowPassword: Boolean = false,
) {
    val password = state.password
    val context = LocalContext.current
    var showPassword by remember(password.id) { mutableStateOf(initialShowPassword) }
    val messenger = rememberMessenger()
    val expanded = isExpandedWidth()
    val totpCopied = stringResource(R.string.totp_copied)
    val copyPasswordLabel = stringResource(R.string.copy_field_action, stringResource(R.string.label_password))
    val copyNoteLabel = stringResource(R.string.copy_field_action, stringResource(R.string.note))
    val passwordVisibilityState = stringResource(
        if (showPassword) R.string.password_visible_state else R.string.password_hidden_state,
    )

    LaunchedEffect(actions) {
        actions.copyEvents.collect { msg -> messenger.show(msg) }
    }

    LazyListScaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        password.name.ifBlank { stringResource(R.string.label_password) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    IconButton(onClick = { actions.delete(password); onBack() }) { IconDelete() }
                },
                navigationIcon = { IconNavigation(onBack) },
            )
        },
        floatingActionButton = { FloatingActionButton(onEdit) { IconEdit() } },
        horizontalPadding = 16.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { CenteredDetailSlot { PasswordHeaderCard(password) } }

        if (password.username.isNotBlank() || password.email.isNotBlank()) {
            item {
                CenteredDetailSlot {
                    Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            if (password.username.isNotBlank()) {
                                PasswordScreenSection(
                                    label = stringResource(R.string.label_username),
                                    value = password.username,
                                    onCopy = { actions.copyToClipboard("username", password.username) },
                                )
                            }
                            if (password.username.isNotBlank() && password.email.isNotBlank()) {
                                Spacer(Modifier.height(8.dp))
                            }
                            if (password.email.isNotBlank()) {
                                PasswordScreenSection(
                                    label = stringResource(R.string.email),
                                    value = password.email,
                                    onCopy = { actions.copyToClipboard("email", password.email) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Password and TOTP cards: side by side on expanded windows, stacked on phones.
        if (expanded) {
            item {
                CenteredDetailSlot {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Box(Modifier.weight(1f)) {
                            PasswordSecretCard(
                                password = password.password,
                                showPassword = showPassword,
                                visibilityState = passwordVisibilityState,
                                copyLabel = copyPasswordLabel,
                                onToggleShow = { showPassword = !showPassword },
                                onCopy = { actions.copyToClipboard("password", password.password) },
                            )
                        }
                        Box(Modifier.weight(1f)) {
                            PasswordTotpCard(
                                password = password,
                                now = state.now,
                                onCopy = { code -> actions.copyToClipboard("totp", code, totpCopied) },
                            )
                        }
                    }
                }
            }
        } else {
            item {
                CenteredDetailSlot {
                    PasswordSecretCard(
                        password = password.password,
                        showPassword = showPassword,
                        visibilityState = passwordVisibilityState,
                        copyLabel = copyPasswordLabel,
                        onToggleShow = { showPassword = !showPassword },
                        onCopy = { actions.copyToClipboard("password", password.password) },
                    )
                }
            }
            item {
                CenteredDetailSlot {
                    PasswordTotpCard(
                        password = password,
                        now = state.now,
                        onCopy = { code -> actions.copyToClipboard("totp", code, totpCopied) },
                    )
                }
            }
        }

        if (state.passkeys.isNotEmpty()) {
            item {
                CenteredDetailSlot {
                    Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                stringResource(R.string.section_passkeys),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { heading() },
                            )
                            Spacer(Modifier.height(8.dp))
                            for (passkey in state.passkeys) {
                                PasskeyRow(passkey) { onOpenPasskey(passkey.id) }
                            }
                        }
                    }
                }
            }
        }

        if (password.note.isNotBlank()) {
            item {
                CenteredDetailSlot {
                    Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    stringResource(R.string.note),
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f).semantics { heading() },
                                )
                                IconButton(
                                    onClick = { actions.copyToClipboard("note", password.note) },
                                    modifier = Modifier.semantics {
                                        contentDescription = copyNoteLabel
                                        onClick(label = copyNoteLabel, action = null)
                                    },
                                ) {
                                    IconCopy()
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(password.note, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }

        item {
            CenteredDetailSlot {
                Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            stringResource(R.string.section_websites),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        Spacer(Modifier.height(8.dp))
                        if (password.websites.isEmpty()) {
                            Text(stringResource(R.string.websites_none))
                        } else {
                            for (w in password.websites) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clickable(role = Role.Button) {
                                            ExternalIntents.launch(
                                                context,
                                                Intent(Intent.ACTION_VIEW, sanitizeUrl(w).toUri()),
                                            )
                                        }
                                        .padding(vertical = 6.dp),
                                ) {
                                    Text(
                                        w,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    IconLink()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CenteredDetailSlot(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(modifier = Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) { content() }
    }
}

@Composable
private fun PasskeyRow(passkey: Passkey, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
    ) {
        IconKey(Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                passkey.rpName.ifBlank { passkey.rpId },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (passkey.userName.isNotBlank()) {
                Text(
                    passkey.userName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

fun sanitizeUrl(input: String): String {
    val trimmed = input.trim()
    return if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }
}
