package com.vayunmathur.communicate.ui

import android.Manifest
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.CommunicateViewModel
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.loadSmsThreadsMerged
import com.vayunmathur.communicate.data.publishConversationShareTargets
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconSms
import com.vayunmathur.library.ui.AppScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MessagesScreen(
    onOpenThread: (SmsThread) -> Unit,
    onOpenAccounts: () -> Unit,
    onNewMessage: () -> Unit = {},
    onDeleteConversationRequest: (SmsThread) -> Unit = {},
    selectedThreadId: Long? = null,
    viewModel: CommunicateViewModel? = null,
) {
    val context = LocalContext.current
    val accountsLabel = stringResource(R.string.accounts_title)
    val newMessageLabel = stringResource(R.string.new_message)
    // #735: PermissionGate reads checkSelfPermission during composition with no
    // resume trigger, so granting SMS from Settings never recomposes the gate
    // (stuck on empty state until restart). resumeRevision forces the gate to
    // re-check + reloads threads. Scoped to this screen only.
    val resumeRevision = rememberResumeRevision()

    var isRefreshing by remember { mutableStateOf(false) }
    AppScaffold(
        title = stringResource(R.string.messages_title),
        isRefreshing = isRefreshing,
        actions = {
            IconButton(
                onClick = onOpenAccounts,
                modifier = Modifier.semantics { contentDescription = accountsLabel },
            ) { IconPerson() }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    // Open the contact picker dialog route to choose a recipient + line.
                    onNewMessage()
                },
                modifier = Modifier.semantics { contentDescription = newMessageLabel },
            ) {
                IconAdd()
            }
        },
    ) { padding ->
        DefaultSmsGate(modifier = Modifier.padding(padding)) { roleRevision ->
            PermissionGate(
                permission = Manifest.permission.READ_SMS,
                message = stringResource(R.string.permission_sms_message),
                modifier = Modifier.padding(padding),
            ) { permissionRevision ->
                // Foreground polling: Google Voice has no cheap realtime channel wired up yet,
                // so while this screen is shown we re-fetch the merged inbox on an interval.
                // (The Punctual/WebChannel realtime upgrade is noted as future work.)
                // resumeRevision (bumped on activity resume above) is also a reload key:
                // granting SMS from Settings returns via resume with no permission-callback
                // re-fire, so without this the gate keeps its stale denial until restart.
                var tick by remember { mutableIntStateOf(0) }
                // Deleting happens in the DeleteConversationDialog route; it
                // reports back here so the list reloads without polling lag.
                com.vayunmathur.library.util.ResultEffect<Long>(RESULT_CONVERSATION_DELETED) { tick++ }
                LaunchedEffect(roleRevision, permissionRevision, resumeRevision) {
                    while (true) {
                        kotlinx.coroutines.delay(15_000)
                        tick++
                    }
                }
                val threads = produceState<List<SmsThread>?>(
                    initialValue = viewModel?.threads?.value,
                    roleRevision,
                    permissionRevision,
                    resumeRevision,
                    tick,
                ) {
                    // Skip a redundant reload on first entry when Route.Loading
                    // already preloaded the ViewModel for this launch.
                    val preloadedAtStart =
                        viewModel != null &&
                            value != null &&
                            roleRevision == 0 &&
                            permissionRevision == 0 &&
                            resumeRevision == 0 &&
                            tick == 0
                    if (preloadedAtStart) return@produceState
                    // No value=null reset: keep the previous list visible while the
                    // resume-triggered reload runs in the background (avoids a
                    // loading flash on every return from a thread). The
                    // denied->granted transition still shows the scaffold indicator first
                    // because this content is newly composed (initialValue=null).
                    value = if (viewModel != null) {
                        viewModel.refreshThreads()
                    } else {
                        withContext(Dispatchers.IO) {
                            val rows = CommunicateRepository.loadSmsThreadsMerged(context)
                            // Direct Share targets follow the conversation list: the list
                            // reloads on resume / delete / the 15s poll above, so republishing
                            // here (newest-first, capped inside) keeps the share sheet's
                            // direct-share row on the current top conversations.
                            publishConversationShareTargets(context, rows)
                            rows
                        }
                    }
                }

                androidx.compose.runtime.SideEffect { isRefreshing = threads.value == null }
                when (val rows = threads.value) {
                    null -> androidx.compose.foundation.layout.Box(Modifier.padding(padding))
                    emptyList<SmsThread>() -> EmptyState(
                        title = stringResource(R.string.empty_messages),
                        message = stringResource(R.string.empty_messages_hint),
                        icon = { IconSms() },
                        modifier = Modifier.padding(padding),
                    )
                    else -> {
                        MessagesListContent(
                            threads = rows,
                            modifier = Modifier.padding(padding),
                            selectedThreadId = selectedThreadId,
                            onOpenThread = onOpenThread,
                            onDeleteThread = onDeleteConversationRequest,
                        )
                    }
                }
            }
        }
    }
}

