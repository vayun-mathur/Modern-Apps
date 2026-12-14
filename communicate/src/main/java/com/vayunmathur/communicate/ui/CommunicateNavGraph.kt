package com.vayunmathur.communicate.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.Route
import com.vayunmathur.communicate.data.CommunicateViewModel
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.rcs.RcsFeature
import com.vayunmathur.communicate.data.signal.SignalFeature
import com.vayunmathur.communicate.ui.call.InAppCallScreen
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconSms
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.SiblingPage

@Composable
fun CommunicateNavGraph(
    backStack: NavBackStack<Route>,
    viewModel: CommunicateViewModel? = null,
) {
    // Host-level scope so confirm-dialog async actions (delete thread/call log,
    // send poll) survive the dialog popping itself off the back stack.
    val actionScope = rememberCoroutineScope()
    // The manifest advertises APPLICATION_PREFERENCES, so App Info can ask
    // for the settings page directly (#955).
    backStack.OpenSettingsIfRequested(Route.Settings)
    MainNavigation(backStack) {
        // Opening a thread, shared by the Messages list and the NewMessage
        // dialog: a picker share (regular share target, no conversation
        // chosen) seeds the first thread opened after it; consume so later
        // opens are plain. Re-tapping another thread replaces the detail
        // instead of stacking Conversation on Conversation.
        val openThread: (com.vayunmathur.communicate.data.SmsThread) -> Unit = { thread ->
            val pendingShare = com.vayunmathur.communicate.intents.PendingShare.consume()
            val route = Route.Conversation(
                threadId = thread.threadId,
                address = thread.address,
                line = thread.line,
                remoteId = thread.remoteId,
                subscriptionId = thread.subscriptionId,
                isGroup = thread.isGroup,
                participants = thread.participants,
                groupTitle = thread.groupTitle,
                sharedText = pendingShare?.body,
                sharedAttachmentUris = pendingShare?.sharedAttachmentUris.orEmpty(),
            )
            if (backStack.backStack.lastOrNull() is Route.Conversation) backStack.setLast(route)
            else backStack.add(route)
        }
        coreEntries(backStack, openThread, viewModel)
        registrationEntries(backStack)
        conversationEntries(backStack)
        callEntries(backStack)
        dialogEntries(backStack, openThread, actionScope)
    }
}

fun EntryProviderScope<Route>.coreEntries(
    backStack: NavBackStack<Route>,
    onOpenThread: (com.vayunmathur.communicate.data.SmsThread) -> Unit,
    viewModel: CommunicateViewModel? = null,
) {
    entry<Route.Loading>(metadata = LoadingPage()) {
        CommunicateLoadingScreen(
            onOpenAccounts = { backStack.add(Route.Accounts) },
            onNewMessage = { backStack.add(Route.NewMessageDialog) },
        )
    }
    entry<Route.Messages>(
        metadata = ListPage(
            detailPlaceholder = {
                EmptyState(
                    title = stringResource(R.string.select_conversation_placeholder),
                    message = stringResource(R.string.select_conversation_placeholder_hint),
                    icon = { IconSms() },
                    modifier = Modifier.fillMaxSize(),
                )
            },
        ) + SiblingPage(),
    ) {
        val activeThreadId = (backStack.backStack.lastOrNull() as? Route.Conversation)?.threadId
        MessagesScreen(
            onOpenThread = onOpenThread,
            onOpenAccounts = { backStack.add(Route.Accounts) },
            onNewMessage = { backStack.add(Route.NewMessageDialog) },
            onDeleteConversationRequest = { thread ->
                backStack.add(
                    Route.DeleteConversationDialog(
                        threadId = thread.threadId,
                        address = thread.address,
                        line = thread.line,
                        remoteId = thread.remoteId,
                        subscriptionId = thread.subscriptionId,
                        isGroup = thread.isGroup,
                        participants = thread.participants,
                        groupTitle = thread.groupTitle,
                    ),
                )
            },
            selectedThreadId = activeThreadId,
            viewModel = viewModel,
        )
    }
    entry<Route.Dialer>(metadata = SiblingPage()) {
        DialerScreen()
    }
    entry<Route.CallLogs>(metadata = SiblingPage()) {
        CallLogsScreen(
            onDeleteCallLogRequest = { entry ->
                backStack.add(Route.DeleteCallLogDialog(entryId = entry.id, line = entry.line))
            },
        )
    }
    entry<Route.Accounts>(metadata = ListDetailPage()) {
        AccountsScreen(
            onBack = { backStack.pop() },
            onSignIn = { backStack.add(Route.GoogleVoiceSignIn) },
            onRegisterWhatsApp = {
                if (com.vayunmathur.communicate.data.whatsapp.WhatsAppFeature.enabled) {
                    backStack.add(Route.WhatsAppRegistration.Number)
                }
            },
            onImportBackup = {
                if (com.vayunmathur.communicate.data.whatsapp.WhatsAppFeature.enabled) {
                    backStack.add(Route.WhatsAppBackupImport)
                }
            },
            onRegisterSignal = {
                if (SignalFeature.enabled) {
                    backStack.add(Route.SignalRegistration.Number)
                }
            },
            onShowRcsStatus = {
                if (RcsFeature.enabled) {
                    backStack.add(Route.RcsStatus)
                }
            },
            onOpenSettings = { backStack.add(Route.Settings) },
        )
    }
    entry<Route.Settings>(metadata = DetailPage()) {
        SettingsScreen(
            onBack = { backStack.pop() },
            onAddBlockedNumber = { backStack.add(Route.AddBlockedNumberDialog) },
        )
    }
}

fun EntryProviderScope<Route>.conversationEntries(backStack: NavBackStack<Route>) {
    rcsConversationEntries(backStack)
    entry<Route.Conversation>(metadata = ListDetailPage() + MorphPage()) { route ->
        ConversationScreen(
            threadId = route.threadId,
            address = route.address,
            line = route.line,
            remoteId = route.remoteId,
            subscriptionId = route.subscriptionId,
            isGroup = route.isGroup,
            participants = route.participants,
            groupTitle = route.groupTitle,
            initialDraft = route.sharedText.orEmpty(),
            initialAttachmentUris = route.sharedAttachmentUris,
            onBack = { backStack.pop() },
            onOpenRcsVerify = { peer -> backStack.add(Route.RcsVerify(peer)) },
            onOpenRcsGroupMembers = { cid -> backStack.add(Route.RcsGroupMembers(cid)) },
            onOpenPollComposer = {
                backStack.add(
                    Route.PollComposerDialog(
                        threadId = route.threadId,
                        address = route.address,
                        line = route.line,
                        remoteId = route.remoteId,
                    ),
                )
            },
            onDeleteConversationRequest = {
                backStack.add(
                    Route.DeleteConversationDialog(
                        threadId = route.threadId,
                        address = route.address,
                        line = route.line,
                        remoteId = route.remoteId,
                        subscriptionId = route.subscriptionId,
                        isGroup = route.isGroup,
                        participants = route.participants,
                        groupTitle = route.groupTitle,
                    ),
                )
            },
        )
    }
}

/**
 * One call screen for every in-app line. Google Voice, WhatsApp and Signal all publish into
 * InAppCallRegistry, and the screen renders whatever the active line supports. The phase-to-controls
 * choice stays inside [InAppCallScreen]; only the screen's presence is navigation, synced by
 * [CallRouteEffect]. Closing is the stack pop back to Idle already performs, so the screen's
 * [InAppCallScreen.onClose] only clears the terminal registry state.
 */
fun EntryProviderScope<Route>.callEntries(backStack: NavBackStack<Route>) {
    entry<Route.Call>(metadata = FullscreenPage()) {
        InAppCallScreen(
            onClose = {
                InAppCallRegistry.clearEnded()
                // If the registry is already Idle the sync pop may have run;
                // only pop while the call destination is actually on top.
                if (backStack.backStack.lastOrNull() is Route.Call) backStack.pop()
            },
        )
    }
}
