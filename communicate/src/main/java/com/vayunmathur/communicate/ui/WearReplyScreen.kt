package com.vayunmathur.communicate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.WearCommunicateStore
import com.vayunmathur.library.ui.IconSend
import com.vayunmathur.library.wearlink.communicate.WearCommunicateProtocol

/**
 * Quick reply: canned replies plus a free-text field (the watch IME's
 * microphone is the dictation path). Sending queues a QuickReply op; the
 * phone executes it and its verdict clears the pending state.
 */
@Composable
fun WearReplyScreen(
    store: WearCommunicateStore,
    threadKey: String,
    onDone: () -> Unit,
) {
    val snapshot by store.snapshot.collectAsState()
    val thread = snapshot.threads.firstOrNull { it.key == threadKey }
    WearReplyContent(
        initialDraft = "",
        canSend = thread != null,
        onSend = { text -> if (thread != null && store.queueReply(thread, text) != null) onDone() },
        onDone = onDone,
    )
}

/** Stateless reply behind [WearReplyScreen]: the send sink is a parameter for previews. */
@Composable
internal fun WearReplyContent(
    initialDraft: String,
    onSend: (String) -> Unit,
    onDone: () -> Unit,
    canSend: Boolean = true,
) {
    var draft by rememberSaveable(initialDraft) { mutableStateOf(initialDraft) }
    val textStyle = TextStyle(color = MaterialTheme.colors.onSurface)
    val fieldShape = RoundedCornerShape(12.dp)

    ScalingLazyColumn(state = rememberScalingLazyListState()) {
        item {
            Text(
                stringResource(R.string.wear_reply_hint),
                style = MaterialTheme.typography.caption1,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .semantics { heading() },
            )
        }
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .heightIn(min = 48.dp)
                    .background(MaterialTheme.colors.surface, fieldShape)
                    .border(1.dp, MaterialTheme.colors.onSurfaceVariant.copy(alpha = 0.5f), fieldShape)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = stringResource(R.string.message_hint),
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = textStyle,
                    cursorBrush = SolidColor(MaterialTheme.colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            val trimmed = draft.trim()
                            if (canSend && trimmed.isNotEmpty()) onSend(trimmed)
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item {
            Chip(
                onClick = { onSend(draft.trim()) },
                enabled = canSend && draft.isNotBlank(),
                label = { Text(stringResource(R.string.wear_send), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                icon = { IconSend(tint = LocalContentColor.current) },
                colors = ChipDefaults.primaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
        items(WearCommunicateProtocol.CANNED_REPLIES) { canned ->
            Chip(
                onClick = { onSend(canned) },
                enabled = canSend,
                label = { Text(canned, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
    }
}
