package com.vayunmathur.securemail.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDeleteForever
import com.vayunmathur.library.ui.IconMarkRead
import com.vayunmathur.library.ui.IconMarkUnread
import com.vayunmathur.library.ui.IconRestore
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.securemail.R
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.StoredMessagePreview
import com.vayunmathur.securemail.platform.MailUiState

/** Row actions for a folder list; ids are always the affected messages. */
class FolderActions(
    val onOpen: (String) -> Unit,
    val onCompose: () -> Unit,
    val onSetRead: (List<String>, Boolean) -> Unit,
    val onTrash: (List<String>) -> Unit,
    val onMoveTo: (List<String>, MailFolder) -> Unit,
    val onRestore: (List<String>) -> Unit,
    val onDeleteForever: (List<String>) -> Unit,
    val onEmptyTrash: () -> Unit,
    val onConsumeMessage: () -> Unit,
    val onRetry: () -> Unit = {},
    /**
     * Pushes the permanent-delete confirmation route for [ids];
     * [emptyTrash] is true when the request came from Empty trash (the whole
     * folder) rather than a swipe or selection. Defaults to no-op so previews
     * and tests that never leave the folder keep working.
     */
    val onRequestDeleteForever: (ids: List<String>, emptyTrash: Boolean) -> Unit = { _, _ -> },
)

private val stringSetSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)

/**
 * A vault folder (Inbox/Sent/Spam/Trash), laid out like the email app's list:
 * no app bar, unread stripe + bold subject, swipe right to toggle read, swipe
 * left to trash (undoable) or, in Trash, delete forever (confirmed). Long
 * press starts multi-select with a contextual action bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    state: MailUiState,
    folder: MailFolder,
    actions: FolderActions,
    messages: List<StoredMessagePreview> = emptyList(),
    activeMessageId: String? = null,
    initialSelected: Set<String> = emptySet(),
) {
    val messenger = rememberMessenger()
    val context = LocalContext.current
    val undoLabel = stringResource(R.string.undo)
    val composeLabel = stringResource(R.string.a11y_compose_message)
    ConsumeMessage(state.message, messenger, actions.onConsumeMessage)
    var selected by rememberSaveable(folder, stateSaver = stringSetSaver) { mutableStateOf(initialSelected) }
    // Bumped when a delete is cancelled so the swiped-away row snaps back.
    // Cancelling now happens in the DeleteForeverDialog route, so the reset
    // runs when this destination resumes (the dialog pops back to it); a
    // resume with no swipe in flight just recreates the rows in place.
    var swipeGeneration by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) swipeGeneration++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val inTrash = folder == MailFolder.TRASH

    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    fun trashOrDelete(ids: List<String>) {
        if (inTrash) {
            actions.onRequestDeleteForever(ids, false)
        } else {
            actions.onTrash(ids)
            messenger.show(
                context.resources.getQuantityString(R.plurals.moved_to_trash, ids.size, ids.size),
                actionLabel = undoLabel,
            ) { actions.onMoveTo(ids, folder) }
        }
        selected = emptySet()
    }

    AppScaffold(
        topBar = {
            if (selected.isNotEmpty()) {
                SelectionBar(
                    count = selected.size,
                    inTrash = inTrash,
                    onClose = { selected = emptySet() },
                    onSetRead = { read ->
                        actions.onSetRead(selected.toList(), read)
                        selected = emptySet()
                    },
                    onRestore = {
                        actions.onRestore(selected.toList())
                        selected = emptySet()
                    },
                    onDelete = { trashOrDelete(selected.toList()) },
                )
            }
        },
        floatingActionButton = {
            if (selected.isEmpty()) {
                FloatingActionButton(
                    onClick = actions.onCompose,
                    modifier = Modifier.semantics { contentDescription = composeLabel },
                ) {
                    IconAdd(modifier = Modifier.clearAndSetSemantics {})
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (messages.isEmpty()) {
                val err = state.error
                if (err != null) {
                    // state.error is already user-facing: MailViewModel stores
                    // authored domain messages verbatim and maps genuine
                    // exceptions through friendlyError before storing.
                    ErrorState(
                        title = stringResource(R.string.inbox_something_went_wrong),
                        message = err,
                        retryLabel = stringResource(R.string.retry),
                        onRetry = actions.onRetry,
                    )
                } else {
                    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(
                            emptyText(folder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                state.error?.let { err ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = actions.onRetry) { Text(stringResource(R.string.retry)) }
                    }
                    HorizontalDivider()
                }
                if (inTrash && selected.isEmpty()) {
                    TextButton(
                        onClick = { actions.onRequestDeleteForever(messages.map { it.id }, true) },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    ) { Text(stringResource(R.string.inbox_empty_trash)) }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 88.dp),
                ) {
                    items(messages, key = { it.id }) { msg ->
                        key(swipeGeneration) {
                            MessageRow(
                                msg = msg,
                                showRecipient = folder == MailFolder.SENT,
                                isSelected = msg.id in selected,
                                isActive = msg.id == activeMessageId,
                                onClick = {
                                    if (selected.isNotEmpty()) {
                                        selected = selected.toggle(msg.id)
                                    } else {
                                        actions.onOpen(msg.id)
                                    }
                                },
                                onLongClick = { selected = selected.toggle(msg.id) },
                                onToggleRead = { actions.onSetRead(listOf(msg.id), !msg.isRead) },
                                onSwipeDelete = { trashOrDelete(listOf(msg.id)) },
                                inTrash = inTrash,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(
    count: Int,
    inTrash: Boolean,
    onClose: () -> Unit,
    onSetRead: (Boolean) -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
) {
    val clearLabel = stringResource(R.string.a11y_clear_selection)
    val markReadLabel = stringResource(R.string.a11y_mark_selected_read)
    val markUnreadLabel = stringResource(R.string.a11y_mark_selected_unread)
    val restoreLabel = stringResource(R.string.a11y_restore_selected)
    val deleteLabel = stringResource(
        if (inTrash) R.string.a11y_delete_selected_forever else R.string.a11y_trash_selected,
    )
    TopAppBar(
        title = {
            Text(
                stringResource(R.string.inbox_selected_format, count),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            IconButton(
                onClick = onClose,
                modifier = Modifier.semantics { contentDescription = clearLabel },
            ) { IconClose(modifier = Modifier.clearAndSetSemantics {}) }
        },
        actions = {
            IconButton(
                onClick = { onSetRead(true) },
                modifier = Modifier.semantics { contentDescription = markReadLabel },
            ) { IconMarkRead(modifier = Modifier.clearAndSetSemantics {}) }
            IconButton(
                onClick = { onSetRead(false) },
                modifier = Modifier.semantics { contentDescription = markUnreadLabel },
            ) { IconMarkUnread(modifier = Modifier.clearAndSetSemantics {}) }
            if (inTrash) {
                IconButton(
                    onClick = onRestore,
                    modifier = Modifier.semantics { contentDescription = restoreLabel },
                ) { IconRestore(modifier = Modifier.clearAndSetSemantics {}) }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.semantics { contentDescription = deleteLabel },
                ) { IconDeleteForever(modifier = Modifier.clearAndSetSemantics {}) }
            } else {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.semantics { contentDescription = deleteLabel },
                ) { IconDelete(modifier = Modifier.clearAndSetSemantics {}) }
            }
        },
    )
}

@Composable
private fun emptyText(folder: MailFolder): String = when (folder) {
    MailFolder.INBOX -> stringResource(R.string.inbox_empty_inbox)
    MailFolder.SENT -> stringResource(R.string.empty_nothing_sent)
    MailFolder.DRAFTS -> stringResource(R.string.empty_no_drafts)
    MailFolder.SPAM -> stringResource(R.string.inbox_empty_spam)
    MailFolder.TRASH -> stringResource(R.string.inbox_empty_trash_state)
}

private fun Set<String>.toggle(id: String): Set<String> = if (id in this) this - id else this + id
