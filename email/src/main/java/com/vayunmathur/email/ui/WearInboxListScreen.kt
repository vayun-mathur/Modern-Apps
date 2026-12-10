package com.vayunmathur.email.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
import com.vayunmathur.email.R
import com.vayunmathur.email.data.WearEmailStore
import com.vayunmathur.library.wearlink.email.WearEmailMessage
import java.text.DateFormat
import java.util.Date

/** Watch inbox: sender/subject/time from the synced snapshot, unread emphasised. */
@Composable
fun WearInboxListScreen(
    store: WearEmailStore,
    onOpenMessage: (String) -> Unit,
) {
    val messages by store.messages.collectAsState()
    val pending by store.pendingOps.collectAsState()
    WearInboxListContent(messages = messages, pendingCount = pending.size, onOpenMessage = onOpenMessage)
}

/** Stateless inbox body for previews. */
@Composable
internal fun WearInboxListContent(
    messages: List<WearEmailMessage>,
    pendingCount: Int,
    onOpenMessage: (String) -> Unit,
) {
    val listState = rememberScalingLazyListState()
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
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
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
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
        if (messages.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            items(messages, key = { it.id }) { message ->
                Chip(
                    onClick = { onOpenMessage(message.id) },
                    label = {
                        Text(
                            message.sender.ifBlank { message.subject }.ifBlank { stringResource(R.string.no_subject) },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.Bold,
                        )
                    },
                    secondaryLabel = {
                        Text(
                            listOf(
                                message.subject,
                                wearTime(message.dateMillis),
                            ).filter { it.isNotBlank() }.joinToString(" · "),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.Bold,
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
    }
}

private fun wearTime(millis: Long): String =
    if (millis <= 0L) "" else DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))
