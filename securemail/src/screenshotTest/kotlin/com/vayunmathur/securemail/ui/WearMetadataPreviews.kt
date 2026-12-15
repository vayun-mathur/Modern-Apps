package com.vayunmathur.securemail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.wear.compose.material.MaterialTheme
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.wearlink.securemail.WearSecureMessage

private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

private val fixtureMessages =
    listOf(
        WearSecureMessage("m1", "ada@example.com", 1_700_000_000_000, false, "INBOX", true, false),
        WearSecureMessage("m2", "grace@example.com", 1_699_999_000_000, true, "INBOX", false, false),
    )

/** Watch listing screenshots for `:securemail`, collected by `:securemail:metadata`. */
class WearMetadataPreviews {
    @PreviewTest
    @Preview(name = "1-inbox-round", device = ROUND, group = "wear")
    @Composable
    fun Preview1InboxRound() {
        RoundPreview { WearInboxListContent(messages = fixtureMessages, pendingCount = 0, onOpenMessage = {}) }
    }

    @PreviewTest
    @Preview(name = "2-message-round", device = ROUND, group = "wear")
    @Composable
    fun Preview2MessageRound() {
        RoundPreview { WearMessageContent(message = fixtureMessages[0], onToggleRead = { _, _ -> }) }
    }
}

@Composable
private fun RoundPreview(content: @Composable () -> Unit) {
    PreviewStringCapture {
        MaterialTheme {
            Box(Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colors.background)) { content() }
        }
    }
}
