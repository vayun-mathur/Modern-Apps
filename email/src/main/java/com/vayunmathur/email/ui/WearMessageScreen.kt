package com.vayunmathur.email.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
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

/** One message: readable body, mark read/unread, then Open on phone last. */
@Composable
fun WearMessageScreen(
    store: WearEmailStore,
    messageId: String,
) {
    val messages by store.messages.collectAsState()
    val message = messages.firstOrNull { it.id == messageId }
    WearMessageContent(
        message = message,
        onToggleRead = { msg, read -> store.markRead(msg, read) },
    )
}

/** Stateless message body for previews. */
@Composable
internal fun WearMessageContent(
    message: WearEmailMessage?,
    onToggleRead: (WearEmailMessage, Boolean) -> Unit,
) {
    val listState = rememberScalingLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    ScalingLazyColumn(state = listState) {
        if (message == null) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            item {
                Text(
                    message.subject.ifBlank { message.sender },
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
            item {
                Text(
                    message.sender,
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            if (message.body.isNotBlank()) {
                item {
                    Text(
                        message.body,
                        style = MaterialTheme.typography.body2,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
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
                    icon = { if (message.isRead) IconMail(tint = Color.White) else IconCheck(tint = Color.White) },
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
            icon = { IconMobileArrowRight(tint = Color.White) },
        )
    }
}
