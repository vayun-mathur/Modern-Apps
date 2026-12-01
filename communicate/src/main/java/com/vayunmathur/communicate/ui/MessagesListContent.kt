package com.vayunmathur.communicate.ui

import android.Manifest
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.deleteConversation
import com.vayunmathur.communicate.data.getOrCreateSmsGroupThreadId
import com.vayunmathur.communicate.data.getOrCreateSmsThreadId
import com.vayunmathur.communicate.data.loadSmsThreadsMerged
import com.vayunmathur.communicate.data.stableThreadId
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconSms
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    onOpenThread: (SmsThread) -> Unit,
    onDeleteThread: (SmsThread) -> Unit,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize(),
        contentPadding = PaddingValues(bottom = 88.dp),
    ) {
        items(threads, key = { it.threadId }) { thread ->
            MessageThreadRow(
                thread = thread,
                onClick = { onOpenThread(thread) },
                onDelete = { onDeleteThread(thread) },
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
    }
}
