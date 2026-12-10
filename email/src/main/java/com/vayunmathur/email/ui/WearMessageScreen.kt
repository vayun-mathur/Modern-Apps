package com.vayunmathur.email.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.email.R
import com.vayunmathur.email.data.WearEmailStore
import com.vayunmathur.email.sync.WearLinkBridge
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconMail
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.email.WearEmailMessage
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import kotlinx.coroutines.launch

/** One message: readable per-paragraph body, mark read/unread, then Open on phone last. */
@Composable
fun WearMessageScreen(
    store: WearEmailStore,
    messageId: String,
) {
    val messages by store.messages.collectAsState()
    val message = messages.firstOrNull { it.id == messageId }
    WearMessageContent(
        message = message,
        hasSyncedMessages = messages.isNotEmpty(),
        onToggleRead = { msg, read -> store.markRead(msg, read) },
    )
}

/** Stateless message body for previews. */
@Composable
internal fun WearMessageContent(
    message: WearEmailMessage?,
    onToggleRead: (WearEmailMessage, Boolean) -> Unit,
    hasSyncedMessages: Boolean = false,
) {
    val listState = rememberScalingLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
    ) {
        if (message == null) {
            item {
                Text(
                    stringResource(
                        if (hasSyncedMessages) R.string.wear_message_unavailable else R.string.wear_empty,
                    ),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            item {
                Text(
                    message.subject.ifBlank { message.sender }.ifBlank { stringResource(R.string.no_subject) },
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
            if (message.sender.isNotBlank() && message.subject.isNotBlank()) {
                item {
                    Text(
                        message.sender,
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
            val paragraphs = splitWearBodyParagraphs(message.body)
            items(paragraphs) { paragraph ->
                Text(
                    paragraph,
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            if (message.bodyTruncated) {
                item {
                    Text(
                        stringResource(R.string.wear_body_truncated),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
            item {
                WearFilledButton(
                    label = stringResource(if (message.isRead) R.string.wear_mark_unread else R.string.wear_mark_read),
                    onClick = { onToggleRead(message, !message.isRead) },
                    icon = {
                        val tint = LocalContentColor.current
                        if (message.isRead) IconMail(tint = tint) else IconCheck(tint = tint)
                    },
                )
            }
        }
        wearOpenOnPhoneItem(
            onClick = {
                scope.launch {
                    WearLinkBridge.get(context).sendMessage(
                        "/email/open-on-phone",
                        (
                            message?.id
                                ?: ""
                        ).encodeToByteArray(),
                    )
                }
            },
            icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
        )
    }
}

private const val MAX_WEAR_PARAGRAPH_CHARS = 280

/**
 * Split a plain-text body into short per-paragraph items so [ScalingLazyColumn]
 * scales each paragraph cleanly on round watch displays without clipping long
 * messages at the top/bottom circular arcs.
 */
internal fun splitWearBodyParagraphs(body: String): List<String> {
    if (body.isBlank()) return emptyList()
    val rawLines =
        body
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    val result = mutableListOf<String>()
    for (line in rawLines) {
        if (line.length <= MAX_WEAR_PARAGRAPH_CHARS) {
            result.add(line)
        } else {
            var remaining = line
            while (remaining.length > MAX_WEAR_PARAGRAPH_CHARS) {
                val breakAt = remaining.lastIndexOf(' ', MAX_WEAR_PARAGRAPH_CHARS)
                val splitIdx = if (breakAt > MAX_WEAR_PARAGRAPH_CHARS / 2) breakAt else MAX_WEAR_PARAGRAPH_CHARS
                result.add(remaining.substring(0, splitIdx).trim())
                remaining = remaining.substring(splitIdx).trim()
            }
            if (remaining.isNotEmpty()) result.add(remaining)
        }
    }
    return result
}
