package com.vayunmathur.securemail.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.securemail.WearSecureMessage
import com.vayunmathur.securemail.R
import com.vayunmathur.securemail.data.WearSecureMailStore
import java.text.DateFormat
import java.util.Date

/** Watch inbox (metadata only): sender/time, unread emphasised. No subject — it is decrypted content. */
@Composable
fun WearInboxListScreen(
    store: WearSecureMailStore,
    onOpenMessage: (String) -> Unit,
) {
    val messages by store.messages.collectAsState()
    val pending by store.pendingOps.collectAsState()
    WearInboxListContent(messages = messages, pendingCount = pending.size, onOpenMessage = onOpenMessage)
}

/** Stateless inbox body for previews. */
@Composable
internal fun WearInboxListContent(
    messages: List<WearSecureMessage>,
    pendingCount: Int,
    onOpenMessage: (String) -> Unit,
) {
    val listState = rememberScalingLazyListState()
    val unreadLabel = stringResource(R.string.wear_unread)
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
    ) {
        item {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .semantics { heading() },
            )
        }
        if (pendingCount > 0) {
            item {
                Text(
                    pluralStringResource(R.plurals.wear_pending, pendingCount, pendingCount),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        if (messages.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            items(messages, key = { it.id }) { message ->
                val senderLabel =
                    message.sender.ifBlank { stringResource(R.string.encrypted_sender_parenthesized) }
                Chip(
                    onClick = { onOpenMessage(message.id) },
                    label = {
                        Text(
                            senderLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.Bold,
                        )
                    },
                    secondaryLabel = {
                        Text(
                            wearTime(message.dateMillis),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.Bold,
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .semantics {
                            if (!message.isRead) stateDescription = unreadLabel
                        },
                )
            }
        }
    }
}

private fun wearTime(millis: Long): String =
    if (millis <= 0L) "" else DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))
