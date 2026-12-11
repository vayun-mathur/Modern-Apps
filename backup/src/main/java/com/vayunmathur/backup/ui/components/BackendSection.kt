package com.vayunmathur.backup.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vayunmathur.backup.R
import com.vayunmathur.backup.data.BackendType
import com.vayunmathur.backup.data.BackupSettings
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text

private val WIDE_CREDENTIALS_THRESHOLD = 520.dp

/** Human-readable summary of the currently selected destination. */
fun BackupSettings.destinationLabel(context: Context): String = when (backendType) {
    BackendType.NONE -> context.getString(R.string.destination_none)
    BackendType.SAF -> context.getString(
        R.string.destination_folder,
        safTreeUri?.toUri()?.lastPathSegment
            ?.substringAfterLast(':')
            ?.substringAfterLast('/')
            ?.ifBlank { null }
            ?: context.getString(R.string.destination_selected),
    )
    BackendType.WEBDAV -> context.getString(R.string.destination_webdav, webdavUrl)
}

/** Lets the user pick a SAF folder or configure a WebDAV/Nextcloud remote. */
@Composable
fun BackendSection(
    settings: BackupSettings,
    onPickFolder: () -> Unit,
    onSetWebDav: (url: String, user: String, password: String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var url by rememberSaveable(settings.webdavUrl) { mutableStateOf(settings.webdavUrl) }
    var user by rememberSaveable(settings.webdavUser) { mutableStateOf(settings.webdavUser) }
    var password by rememberSaveable(settings.webdavUrl, settings.webdavUser) { mutableStateOf("") }

    fun submitWebDav() {
        val trimmedUrl = url.trim()
        if (enabled && trimmedUrl.isNotEmpty()) {
            onSetWebDav(trimmedUrl, user.trim(), password)
        }
    }

    Card(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(modifier = Modifier.padding(16.dp).fillMaxWidth()) {
            val sideBySideCredentials = maxWidth >= WIDE_CREDENTIALS_THRESHOLD
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.backend_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    settings.destinationLabel(LocalContext.current),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Button(
                    onClick = onPickFolder,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.backend_choose_folder))
                }

                HorizontalDivider()
                Text(stringResource(R.string.backend_or_webdav), style = MaterialTheme.typography.labelLarge)

                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    enabled = enabled,
                    label = { Text(stringResource(R.string.backend_webdav_url)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (sideBySideCredentials) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        UsernameField(
                            value = user,
                            onValueChange = { user = it },
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                        )
                        PasswordField(
                            value = password,
                            onValueChange = { password = it },
                            enabled = enabled,
                            onDone = ::submitWebDav,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    UsernameField(
                        value = user,
                        onValueChange = { user = it },
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PasswordField(
                        value = password,
                        onValueChange = { password = it },
                        enabled = enabled,
                        onDone = ::submitWebDav,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Button(
                    onClick = ::submitWebDav,
                    enabled = enabled && url.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.backend_save_webdav)) }
            }
        }
    }
}

@Composable
private fun UsernameField(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        label = { Text(stringResource(R.string.backend_username)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            imeAction = ImeAction.Next,
        ),
        modifier = modifier,
    )
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        label = { Text(stringResource(R.string.backend_password)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier,
    )
}
