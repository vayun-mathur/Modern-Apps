package com.vayunmathur.email.ui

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
import com.vayunmathur.library.wearlink.email.WearEmailMessage

private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

private val fixtureMessages =
    listOf(
        WearEmailMessage(
            "a|INBOX|1",
            "a@example.com",
            "INBOX",
            1,
            "Ada Lovelace",
            "Quarterly report",
            1_700_000_000_000,
            false,
            "The report is attached for review.",
        ),
        WearEmailMessage(
            "a|INBOX|2",
            "a@example.com",
            "INBOX",
            2,
            "Grace Hopper",
            "Compiler notes",
            1_699_999_000_000,
            true,
            "Notes from today's session.",
        ),
        WearEmailMessage(
            "a|INBOX|3",
            "a@example.com",
            "INBOX",
            3,
            "Alan Turing",
            "Meeting tomorrow",
            1_699_998_000_000,
            false,
            "See you at ten.",
        ),
    )

/** Watch listing screenshots for `:email`, collected by `:email:metadata`. */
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
