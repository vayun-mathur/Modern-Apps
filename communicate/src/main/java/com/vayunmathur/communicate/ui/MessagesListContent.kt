package com.vayunmathur.communicate.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.isMediumWidth

/**
 * The thread list, stateless: rows only. Split out so screenshot previews
 * can render threads without the SMS provider, the polling loop, or the
 * permission gates above. Deleting is navigation: [onDeleteThread] asks the
 * host to push the `DeleteConversationDialog` route for the thread — the
 * confirmation (and the delete itself) lives in that dialog destination,
 * never in `pendingDelete` state here.
 */
@Composable
fun MessagesListContent(
    threads: List<SmsThread>,
    modifier: Modifier = Modifier,
    selectedThreadId: Long? = null,
    onOpenThread: (SmsThread) -> Unit,
    onDeleteThread: (SmsThread) -> Unit,
) {
    val multiPane = isMediumWidth()
    val listContent: @Composable (Modifier) -> Unit = { listModifier ->
        LazyColumn(
            modifier = listModifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 88.dp),
        ) {
            items(threads, key = { it.threadId }) { thread ->
                MessageThreadRow(
                    thread = thread,
                    selected = multiPane && selectedThreadId == thread.threadId,
                    onClick = { onOpenThread(thread) },
                    onDelete = { onDeleteThread(thread) },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            }
        }
    }
    if (multiPane) {
        listContent(modifier)
    } else {
        DesktopMaxWidthContainer(modifier = modifier) {
            listContent(Modifier)
        }
    }
}
