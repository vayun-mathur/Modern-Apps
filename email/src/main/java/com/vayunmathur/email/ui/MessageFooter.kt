package com.vayunmathur.email.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.email.R
import com.vayunmathur.email.data.Attachment
import com.vayunmathur.email.data.EmailMessage
import com.vayunmathur.email.data.UnsubscribeMethod
import com.vayunmathur.email.data.detectUnsubscribe
import com.vayunmathur.email.platform.MessageThreadActions
import com.vayunmathur.library.ui.IconForward
import com.vayunmathur.library.ui.IconUndo
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.AppMessages

/**
 * Everything under a message body: its attachments, the Reply/Forward row,
 * and Unsubscribe (when the message offers one) and Block sender.
 */
@Composable
fun MessageFooter(
    msg: EmailMessage,
    attachments: List<Attachment>,
    actions: MessageThreadActions,
    onBack: () -> Unit,
    onReply: (String, String, String?) -> Unit,
    onForward: (String, String?) -> Unit,
    onShowUnsubscribe: (UnsubscribeMethod) -> Unit = {},
) {
    val resources = LocalResources.current
    if (attachments.isNotEmpty()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.attachments_2), style = MaterialTheme.typography.labelLarge)
            attachments.forEach { att -> AttachmentItem(att, actions) }
        }
    }
    Row(modifier = Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onReply(msg.from, msg.subject, msg.serverId) }, modifier = Modifier.weight(1f)) {
            IconUndo(modifier = Modifier.size(18.dp).clearAndSetSemantics {})
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.reply))
        }
        OutlinedButton(onClick = { onForward(msg.subject, msg.body) }, modifier = Modifier.weight(1f)) {
            IconForward(modifier = Modifier.size(18.dp).clearAndSetSemantics {})
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.forward))
        }
    }
    Row(modifier = Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val unsubscribe = remember(msg.listUnsubscribe, msg.listUnsubscribePost, msg.body, msg.isHtml) { msg.detectUnsubscribe() }
        if (unsubscribe != null) {
            TextButton(onClick = { onShowUnsubscribe(unsubscribe) }) { Text(stringResource(R.string.unsubscribe)) }
        }
        TextButton(onClick = { actions.blockSender(msg.from); AppMessages.show(resources.getString(R.string.sender_blocked)); onBack() }) { Text(stringResource(R.string.block_sender)) }
    }
}
