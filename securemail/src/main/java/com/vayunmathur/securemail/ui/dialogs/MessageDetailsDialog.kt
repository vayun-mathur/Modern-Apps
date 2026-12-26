package com.vayunmathur.securemail.ui.dialogs

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalBottomSheet
import com.vayunmathur.library.ui.SheetValue
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberBottomSheetState
import com.vayunmathur.securemail.R
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.StoredMessage
import java.text.DateFormat
import java.util.Date

/**
 * The message-details sheet for `Route.MessageDetailsDialog`, stateless: the
 * message and the own address are passed in and the route entry owns popping
 * the sheet. The sheet body is the reader's From/To/date/fingerprint detail.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageDetailsDialog(
    message: StoredMessage,
    ownAddress: String,
    onDismiss: () -> Unit,
) {
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        BackHandler(onBack = onDismiss)
        MessageDetailsSheetContent(message = message, ownAddress = ownAddress)
    }
}

@Composable
internal fun MessageDetailsSheetContent(
    message: StoredMessage,
    ownAddress: String,
) {
    val sent = message.folder == MailFolder.SENT
    val date = remember(message.dateMillis) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(message.dateMillis))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text(
            date,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.End),
        )
        MessageDetailRow(
            stringResource(R.string.from_label),
            if (sent) {
                message.from.ifBlank { ownAddress }
            } else {
                message.from.ifBlank { stringResource(R.string.encrypted_sender_parenthesized) }
            },
            MaterialTheme.colorScheme.primaryContainer,
        )
        MessageDetailRow(
            stringResource(R.string.to_label),
            if (sent) {
                message.toJson.ifBlank { stringResource(R.string.unknown_parenthesized) }
            } else {
                message.deliveredTo?.takeIf { it.isNotBlank() } ?: ownAddress
            },
            MaterialTheme.colorScheme.surfaceVariant,
        )
        if (message.verifiedSigner != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.reader_signer_fingerprint),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                message.verifiedSigner.chunked(4).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun MessageDetailRow(label: String, address: String, avatarColor: Color) {
    val initial = address.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = avatarColor,
                modifier = Modifier.size(32.dp).clearAndSetSemantics {},
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        initial,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
            Text(
                address,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f).padding(start = 12.dp),
            )
        }
    }
}
