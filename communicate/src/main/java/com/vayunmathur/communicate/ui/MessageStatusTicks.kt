package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
        MessageStatus.Failed -> Text(
            "!",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.Bold,
        )
        else -> {
            val glyph = if (status == MessageStatus.Sent) "✓" else "✓✓"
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
            )
        }
    }
}
