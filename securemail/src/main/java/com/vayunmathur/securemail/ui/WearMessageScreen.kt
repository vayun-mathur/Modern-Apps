package com.vayunmathur.securemail.ui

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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconMail
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.securemail.WearSecureMessage
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.securemail.R
import com.vayunmathur.securemail.data.WearSecureMailStore
import com.vayunmathur.securemail.sync.WearLinkBridge
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Metadata-only detail: decrypted content stays on the phone; Open on phone is the read path. */
@Composable
fun WearMessageScreen(
    store: WearSecureMailStore,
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
    message: WearSecureMessage?,
    onToggleRead: (WearSecureMessage, Boolean) -> Unit,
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
                val senderLabel =
                    message.sender.ifBlank { stringResource(R.string.encrypted_sender_parenthesized) }
                Text(
                    senderLabel,
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .semantics { heading() },
                )
            }
            item {
                val folderLabel = wearFolderLabel(message.folder)
                Text(
                    listOf(wearTime(message.dateMillis), folderLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            item {
                Text(
                    stringResource(
                        if (message.hasDecryptedBody) R.string.wear_decrypted_on_phone else R.string.wear_encrypted_on_phone,
                    ),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            item {
                WearFilledButton(
                    label = stringResource(if (message.isRead) R.string.wear_mark_unread else R.string.wear_mark_read),
                    onClick = { onToggleRead(message, !message.isRead) },
                    icon = {
                        val tint = LocalContentColor.current
                        val decorative = Modifier.clearAndSetSemantics {}
                        if (message.isRead) {
                            IconMail(modifier = decorative, tint = tint)
                        } else {
                            IconCheck(modifier = decorative, tint = tint)
                        }
                    },
                )
            }
        }
        wearOpenOnPhoneItem(
            onClick = {
                scope.launch {
                    WearLinkBridge.get(context).sendMessage(
                        "/securemail/open-on-phone",
                        (message?.id ?: "").encodeToByteArray(),
                    )
                }
            },
            icon = { IconMobileArrowRight(modifier = Modifier.clearAndSetSemantics {}, tint = LocalContentColor.current) },
        )
    }
}

@Composable
private fun wearFolderLabel(folder: String): String = when (folder.uppercase()) {
    "INBOX" -> stringResource(R.string.tab_inbox)
    "SPAM" -> stringResource(R.string.tab_spam)
    "TRASH" -> stringResource(R.string.tab_trash)
    "SENT" -> stringResource(R.string.out_sent)
    "DRAFTS" -> stringResource(R.string.out_drafts)
    else -> folder
}

private fun wearTime(millis: Long): String =
    if (millis <= 0L) "" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))
