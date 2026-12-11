package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.MessageStatus
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Renders WhatsApp-style delivery ticks for an outgoing message:
 * grey ✓ (Sent), grey ✓✓ (Delivered), blue ✓✓ (Read). [MessageStatus.Failed] shows a red "!".
 * [MessageStatus.None] renders nothing (lines without receipts).
 */
@Composable
internal fun MessageStatusTicks(status: MessageStatus) {
    when (status) {
        MessageStatus.None -> Unit
        MessageStatus.Failed -> {
            val failedLabel = stringResource(R.string.message_status_failed)
            Text(
                "!",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { contentDescription = failedLabel },
            )
        }
        MessageStatus.Sent, MessageStatus.Delivered, MessageStatus.Read -> {
            val glyph = if (status == MessageStatus.Sent) "✓" else "✓✓"
            val label = when (status) {
                MessageStatus.Sent -> stringResource(R.string.message_status_sent)
                MessageStatus.Delivered -> stringResource(R.string.message_status_delivered)
                MessageStatus.Read -> stringResource(R.string.message_status_read)
            }
            val color = if (status == MessageStatus.Read) {
                // WhatsApp's read-receipt blue (not theme-tinted).
                Color(0xFF34B7F1)
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(
                glyph,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                modifier = Modifier.semantics { contentDescription = label },
            )
        }
    }
}
