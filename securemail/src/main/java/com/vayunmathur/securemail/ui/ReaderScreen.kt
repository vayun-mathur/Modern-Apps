package com.vayunmathur.securemail.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconShield
import com.vayunmathur.library.ui.IconUndo
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.securemail.R
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.StoredMessage
import com.vayunmathur.securemail.platform.MailUiState
import java.text.DateFormat
import java.util.Date

/**
 * Reader, laid out like the email app's thread view: subject in the app bar,
 * one compact sender row (details in a bottom sheet), trust as a single line,
 * and the body unboxed with quoted history collapsed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    state: MailUiState,
    onReply: (StoredMessage) -> Unit,
    onBack: () -> Unit,
    message: StoredMessage? = null,
    onShowDetails: (StoredMessage) -> Unit = {},
    onConsumeMessage: () -> Unit = {},
    initialShowQuotes: Boolean = false,
) {
    val msg = message
    val messenger = rememberMessenger()
    ConsumeMessage(state.message, messenger, onConsumeMessage)
    val replyLabel = stringResource(R.string.reader_reply)
    AppScaffold(
        title = msg?.decryptedSubject?.ifBlank { stringResource(R.string.no_subject) }
            ?: stringResource(R.string.message_label),
        onNavigateBack = onBack,
        actions = {
            if (msg != null) {
                IconButton(
                    onClick = { onReply(msg) },
                    modifier = Modifier.semantics { contentDescription = replyLabel },
                ) {
                    IconUndo(modifier = Modifier.clearAndSetSemantics {})
                }
            }
        },
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                state.error?.let { err ->
                    Text(
                        err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    HorizontalDivider()
                }
                if (msg == null) {
                    Text(
                        stringResource(R.string.reader_not_found),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    MessageBody(
                        msg = msg,
                        onReply = { onReply(msg) },
                        onShowDetails = { onShowDetails(msg) },
                        initialShowQuotes = initialShowQuotes,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageBody(
    msg: StoredMessage,
    onReply: () -> Unit,
    onShowDetails: () -> Unit = {},
    initialShowQuotes: Boolean = false,
) {
    val sent = msg.folder == MailFolder.SENT
    val counterpart = if (sent) {
        msg.toJson.ifBlank { stringResource(R.string.unknown_parenthesized) }
    } else {
        msg.from.ifBlank { stringResource(R.string.encrypted_sender_parenthesized) }
    }
    val date = remember(msg.dateMillis) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(msg.dateMillis))
    }
    val avatarColor = MaterialTheme.colorScheme.primaryContainer
    val showDetailsLabel = stringResource(R.string.a11y_show_message_details)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .clickable(onClickLabel = showDetailsLabel) { onShowDetails() }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(counterpart, avatarColor, MaterialTheme.colorScheme.onPrimaryContainer, 40)
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    counterpart,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    stringResource(R.string.reader_date_separator_format, date),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                if (sent) stringResource(R.string.reader_from_me) else stringResource(R.string.reader_to_me),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TrustLine(msg)
        }
    }

    MessageBodyView(msg, initialShowQuotes = initialShowQuotes)

    Row(modifier = Modifier.padding(16.dp)) {
        OutlinedButton(onClick = onReply, modifier = Modifier.weight(1f)) {
            IconUndo(modifier = Modifier.size(18.dp).clearAndSetSemantics {})
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.reader_reply), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    HorizontalDivider()
}

@Composable
private fun TrustLine(msg: StoredMessage) {
    val colors = MaterialTheme.colorScheme
    val sent = msg.folder == MailFolder.SENT
    val (label, color) = when {
        sent && msg.unencrypted -> stringResource(R.string.reader_sent_unencrypted) to colors.error
        sent -> stringResource(R.string.reader_sent_encrypted) to colors.primary
        msg.unencrypted -> stringResource(R.string.reader_not_encrypted) to colors.error
        msg.verifiedSigner != null -> stringResource(R.string.reader_encrypted_verified) to colors.primary
        msg.decryptedBody != null -> stringResource(R.string.reader_encrypted_not_verified) to colors.onSurfaceVariant
        else -> stringResource(R.string.reader_locked_decrypting) to colors.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        val iconModifier = Modifier.size(14.dp).clearAndSetSemantics {}
        when {
            msg.unencrypted -> IconWarning(modifier = iconModifier, tint = color)
            msg.verifiedSigner != null -> IconShield(modifier = iconModifier, tint = color)
            else -> IconLock(modifier = iconModifier, tint = color)
        }
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Avatar(address: String, color: Color, contentColor: Color, sizeDp: Int) {
    val initial = address.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
    Surface(
        shape = CircleShape,
        color = color,
        modifier = Modifier.size(sizeDp.dp).clearAndSetSemantics {},
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(initial, color = contentColor, style = MaterialTheme.typography.titleMedium)
        }
    }
}
