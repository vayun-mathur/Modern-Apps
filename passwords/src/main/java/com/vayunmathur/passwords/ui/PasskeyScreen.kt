package com.vayunmathur.passwords.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconLink
import com.vayunmathur.library.ui.IconLinkOff
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.Route
import com.vayunmathur.passwords.data.Passkey

/**
 * Stateless passkey detail: every value and the formatted dates arrive as
 * parameters, so a `@Preview` can render it without the vault (see
 * `src/screenshotTest`). The link kind arrives as flags: [linkedName] non-null
 * means a vault entry is linked ([isManual] distinguishes a manual link from an
 * automatic one), [isDetached] means the user pinned it unlinked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasskeyScreen(
    backStack: NavBackStack<Route>,
    passkey: Passkey,
    linkedName: String?,
    isDetached: Boolean,
    isManual: Boolean,
    createdText: String,
    lastUsedText: String,
    onDelete: () -> Unit,
    onPickLink: () -> Unit,
    onUnlink: () -> Unit,
    onUseAuto: () -> Unit,
) {
    val expanded = isExpandedWidth()
    DetailScaffold(
        title = passkey.rpName.ifBlank { stringResource(R.string.passkey_detail_title) },
        backStack = backStack,
        actions = {
            IconButton(onClick = onDelete) {
                IconDelete()
            }
        },
    ) {
        Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    stringResource(R.string.passkey_link_section),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        linkedName != null -> linkedName.ifBlank { stringResource(R.string.no_name) }
                        isDetached -> stringResource(R.string.passkey_link_detached)
                        else -> stringResource(R.string.passkey_link_none)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (linkedName != null) {
                    Text(
                        stringResource(
                            if (isManual) R.string.passkey_link_manual else R.string.passkey_link_auto,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (linkedName != null) {
                        TextButton(onClick = onUnlink) {
                            IconLinkOff()
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.passkey_disconnect))
                        }
                    } else {
                        TextButton(onClick = onPickLink) {
                            IconLink()
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.passkey_link_dialog_title))
                        }
                    }
                    if (isDetached) {
                        TextButton(onClick = onUseAuto) {
                            Text(stringResource(R.string.passkey_link_use_auto))
                        }
                    }
                }
            }
        }
        PasskeyCardPair(
            expanded = expanded,
            first = {
                PasskeyDetailCard(
                    stringResource(R.string.passkey_rp_name),
                    passkey.rpName,
                    sharedKey = "passkey-name-${passkey.id}",
                )
            },
            second = {
                PasskeyDetailCard(stringResource(R.string.passkey_rp_id), passkey.rpId)
            },
        )
        PasskeyCardPair(
            expanded = expanded,
            first = {
                PasskeyDetailCard(
                    stringResource(R.string.passkey_user_name),
                    passkey.userName,
                    sharedKey = "passkey-user-${passkey.id}",
                )
            },
            second = {
                PasskeyDetailCard(stringResource(R.string.passkey_user_display_name), passkey.userDisplayName)
            },
        )
        PasskeyDetailCard(
            stringResource(R.string.passkey_credential_id),
            passkey.credentialId.let { if (it.length > 20) it.take(20) + "…" else it },
        )
        PasskeyCardPair(
            expanded = expanded,
            first = { PasskeyDetailCard(stringResource(R.string.passkey_created), createdText) },
            second = { PasskeyDetailCard(stringResource(R.string.passkey_last_used), lastUsedText) },
        )
    }
}

@Composable
private fun PasskeyCardPair(
    expanded: Boolean,
    first: @Composable () -> Unit,
    second: @Composable () -> Unit,
) {
    if (expanded) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.weight(1f)) { first() }
            Box(Modifier.weight(1f)) { second() }
        }
    } else {
        first()
        second()
    }
}

@Composable
private fun PasskeyDetailCard(label: String, value: String, sharedKey: Any? = null) {
    Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                value.ifBlank { "—" },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = if (sharedKey == null) Modifier else Modifier.sharedText(sharedKey),
            )
        }
    }
}
