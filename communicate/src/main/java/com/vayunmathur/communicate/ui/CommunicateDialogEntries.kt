package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CoroutineScope
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.Route
import com.vayunmathur.communicate.data.CommunicateCallLogEntry
import com.vayunmathur.communicate.data.CommunicateCallType
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.deleteCallLog
import com.vayunmathur.communicate.data.deleteConversation
import com.vayunmathur.communicate.data.sendPoll
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Result key: a conversation was deleted; the threadId (Long) is the result. */
const val RESULT_CONVERSATION_DELETED = "communicate.conversation-deleted"

/** Result key: a call-log entry was deleted; the entryId (Long) is the result. */
const val RESULT_CALL_LOG_DELETED = "communicate.call-log-deleted"

/**
 * Dialog destinations for communicate (see `docs/screenshot-coverage.md`):
 * every dialog is a [Route] with `DialogPage()` metadata, its selection in
 * the route arguments, never `pendingDelete`/`show…` state in the screen
 * that asked. Confirm dialogs delete here and report through the result
 * registry so the list underneath reloads.
 */
fun EntryProviderScope<Route>.dialogEntries(
    backStack: NavBackStack<Route>,
    onOpenThread: (SmsThread) -> Unit,
    actionScope: CoroutineScope? = null,
) {
    entry<Route.NewMessageDialog>(metadata = DialogPage()) {
        NewMessageDialogHost(
            onDismiss = { backStack.pop() },
            onOpenThread = onOpenThread,
        )
    }
    entry<Route.DeleteConversationDialog>(metadata = DialogPage()) { route ->
        DeleteConversationDialogHost(backStack, route, actionScope)
    }
    entry<Route.DeleteCallLogDialog>(metadata = DialogPage()) { route ->
        DeleteCallLogDialogHost(backStack, route, actionScope)
    }
    entry<Route.PollComposerDialog>(metadata = DialogPage()) { route ->
        PollDialogHost(backStack, route, actionScope)
    }
    entry<Route.AddBlockedNumberDialog>(metadata = DialogPage()) {
        AddBlockedNumberDialogHost(backStack, actionScope)
    }
}

@Composable
private fun AddBlockedNumberDialogHost(
    backStack: NavBackStack<Route>,
    actionScope: CoroutineScope?,
) {
    val context = LocalContext.current
    val invalidMessage = stringResource(R.string.invalid_phone_number)
    val fallbackScope = rememberCoroutineScope()
    val scope = actionScope ?: fallbackScope
    // AddBlockedNumberDialog dismisses itself after onAdd, so adding is
    // fire-and-forget here; the settings list underneath reloads from prefs.
    AddBlockedNumberDialog(
        onDismiss = { backStack.pop() },
        onAdd = { number ->
            scope.launch {
                val stored = CommunicatePrefs.get(context).addBlockedNumber(number)
                if (stored == null) {
                    AppMessages.show(invalidMessage)
                } else {
                    AppMessages.show(context.getString(R.string.block_number_added, stored))
                }
            }
        },
    )
}

@Composable
private fun DeleteConversationDialogHost(
    backStack: NavBackStack<Route>,
    route: Route.DeleteConversationDialog,
    actionScope: CoroutineScope?,
) {
    val context = LocalContext.current
    val deleteFailedMessage = stringResource(R.string.delete_failed)
    val fallbackScope = rememberCoroutineScope()
    val scope = actionScope ?: fallbackScope
    val registry = LocalNavResultRegistry.current
    // ConfirmDialog dismisses itself (its confirm runs onDismiss first), so
    // onConfirm only starts the delete; the stack work happens after it lands.
    DeleteConversationDialogContent(
        onDismiss = { backStack.pop() },
        onConfirm = {
            scope.launch {
                val thread = SmsThread(
                    threadId = route.threadId,
                    address = route.address,
                    displayName = null,
                    snippet = "",
                    timestampMillis = 0L,
                    unreadCount = 0,
                    line = route.line,
                    remoteId = route.remoteId,
                    subscriptionId = route.subscriptionId,
                    isGroup = route.isGroup,
                    participants = route.participants,
                    groupTitle = route.groupTitle,
                )
                val ok = withContext(Dispatchers.IO) {
                    CommunicateRepository.deleteConversation(context, thread)
                }
                if (ok) {
                    registry.dispatchResult(RESULT_CONVERSATION_DELETED, route.threadId)
                    // Asked from the conversation itself: leave it too.
                    val top = backStack.backStack.lastOrNull()
                    if (top is Route.Conversation && top.threadId == route.threadId) backStack.pop()
                } else {
                    AppMessages.show(deleteFailedMessage)
                }
            }
        },
    )
}

/** The delete-conversation confirmation, stateless for previews/tests. */

@Composable
private fun DeleteCallLogDialogHost(
    backStack: NavBackStack<Route>,
    route: Route.DeleteCallLogDialog,
    actionScope: CoroutineScope?,
) {
    val context = LocalContext.current
    val deleteFailedMessage = stringResource(R.string.delete_failed)
    val fallbackScope = rememberCoroutineScope()
    val scope = actionScope ?: fallbackScope
    val registry = LocalNavResultRegistry.current
    DeleteCallLogDialogContent(
        onDismiss = { backStack.pop() },
        onConfirm = {
            scope.launch {
                val entry = CommunicateCallLogEntry(
                    id = route.entryId,
                    displayName = null,
                    phoneNumber = "",
                    type = CommunicateCallType.Unknown,
                    timestampMillis = 0L,
                    durationSeconds = 0L,
                    line = route.line,
                )
                val ok = withContext(Dispatchers.IO) {
                    CommunicateRepository.deleteCallLog(context, entry)
                }
                if (ok) {
                    registry.dispatchResult(RESULT_CALL_LOG_DELETED, route.entryId)
                } else {
                    AppMessages.show(deleteFailedMessage)
                }
            }
        },
    )
}

/** The delete-call-log confirmation, stateless for previews/tests. */

@Composable
private fun PollDialogHost(
    backStack: NavBackStack<Route>,
    route: Route.PollComposerDialog,
    actionScope: CoroutineScope?,
) {
    val context = LocalContext.current
    val pollSendFailedMessage = stringResource(R.string.poll_send_failed)
    val fallbackScope = rememberCoroutineScope()
    val scope = actionScope ?: fallbackScope
    // PollComposerDialog dismisses itself after onCreate, so sending is
    // fire-and-forget here; failure surfaces as a message over the thread.
    PollComposerDialog(
        onDismiss = { backStack.pop() },
        onCreate = { question, options ->
            scope.launch {
                val ok = CommunicateRepository.sendPoll(
                    context = context,
                    line = route.line,
                    conversationId = route.remoteId ?: route.address,
                    question = question,
                    options = options,
                )
                if (!ok) AppMessages.show(pollSendFailedMessage)
            }
        },
    )
}
