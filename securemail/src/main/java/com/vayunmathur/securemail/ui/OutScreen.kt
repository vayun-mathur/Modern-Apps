package com.vayunmathur.securemail.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.SwipeActionSide
import com.vayunmathur.library.ui.SwipeActionsBox
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.securemail.R
import com.vayunmathur.securemail.data.OutboxMessage
import com.vayunmathur.securemail.data.StoredMessage
import com.vayunmathur.securemail.data.StoredMessagePreview
import com.vayunmathur.securemail.platform.Draft
import com.vayunmathur.securemail.platform.DraftsController

/** Callbacks for the Out page. */
class OutActions(
    val onCompose: () -> Unit,
    val onOpenDraft: (Draft) -> Unit,
    val onDeleteDraft: (String) -> Unit,
    val onRestoreDraft: (Draft) -> Unit,
    val onRetryOutbox: () -> Unit,
    val onOpenSent: (String) -> Unit,
    val onTrashSent: (List<String>) -> Unit,
    val onUntrashSent: (List<String>) -> Unit,
    val onSetRead: (List<String>, Boolean) -> Unit,
)

/**
 * Everything outgoing on one page, no app bar: Drafts, then the Outbox queue,
 * then Sent, each under a title and separated by dividers.
 */
@Composable
fun OutScreen(
    drafts: List<StoredMessage>,
    outbox: List<OutboxMessage>,
    sent: List<StoredMessagePreview>,
    actions: OutActions,
    message: String? = null,
    error: String? = null,
    onConsumeMessage: () -> Unit = {},
    activeMessageId: String? = null,
) {
    val messenger = rememberMessenger()
    ConsumeMessage(message, messenger, onConsumeMessage)
    val undoLabel = stringResource(UiR.string.undo)
    val composeLabel = stringResource(R.string.a11y_compose_message)
    val draftDeleted = stringResource(R.string.out_draft_deleted)
    val movedToTrash = pluralStringResource(R.plurals.moved_to_trash, 1, 1)
    val draftsTitle = stringResource(R.string.out_drafts)
    val noDrafts = stringResource(R.string.empty_no_drafts)
    val outboxTitle = stringResource(R.string.out_outbox)
    val nothingWaiting = stringResource(R.string.out_nothing_waiting)
    val sentTitle = stringResource(R.string.out_sent)
    val nothingSent = stringResource(R.string.empty_nothing_sent)
    AppScaffold(
        topBar = {},
        floatingActionButton = {
            FloatingActionButton(
                onClick = actions.onCompose,
                modifier = Modifier.semantics { contentDescription = composeLabel },
            ) {
                IconAdd(modifier = Modifier.clearAndSetSemantics {})
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(bottom = 88.dp),
        ) {
            error?.let { err ->
                item(key = "out-error") {
                    Text(
                        err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            section(draftsTitle, drafts.isEmpty(), noDrafts)
            itemsIndexed(drafts, key = { _, row -> "d-${row.id}" }) { i, row ->
                val draft = DraftsController.decode(row)
                DraftRow(
                    draft = draft,
                    onOpen = { actions.onOpenDraft(draft) },
                    onDelete = {
                        actions.onDeleteDraft(draft.id)
                        messenger.show(draftDeleted, actionLabel = undoLabel) { actions.onRestoreDraft(draft) }
                    },
                )
                if (i < drafts.lastIndex) HorizontalDivider()
            }
            item(key = "div-outbox") { SectionDivider() }
            section(outboxTitle, outbox.isEmpty(), nothingWaiting)
            if (outbox.isNotEmpty()) {
                item(key = "retry") {
                    TextButton(onClick = actions.onRetryOutbox, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(stringResource(R.string.out_retry_all))
                    }
                }
            }
            itemsIndexed(outbox, key = { _, entry -> "o-${entry.rowId}" }) { i, entry ->
                OutboxRow(entry)
                if (i < outbox.lastIndex) HorizontalDivider()
            }
            item(key = "div-sent") { SectionDivider() }
            section(sentTitle, sent.isEmpty(), nothingSent)
            items(sent, key = { "s-${it.id}" }) { msg ->
                MessageRow(
                    msg = msg,
                    showRecipient = true,
                    isSelected = false,
                    isActive = msg.id == activeMessageId,
                    onClick = { actions.onOpenSent(msg.id) },
                    onLongClick = {},
                    onToggleRead = { actions.onSetRead(listOf(msg.id), !msg.isRead) },
                    onSwipeDelete = {
                        actions.onTrashSent(listOf(msg.id))
                        messenger.show(movedToTrash, actionLabel = undoLabel) { actions.onUntrashSent(listOf(msg.id)) }
                    },
                    inTrash = false,
                )
                HorizontalDivider()
            }
        }
    }
}

private fun LazyListScope.section(title: String, empty: Boolean, emptyText: String) {
    item(key = "h-$title") {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
                .semantics { heading() },
        )
    }
    if (empty) {
        item(key = "e-$title") {
            Text(
                emptyText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(modifier = Modifier.padding(top = 8.dp), thickness = 4.dp)
}

@Composable
private fun DraftRow(draft: Draft, onOpen: () -> Unit, onDelete: () -> Unit) {
    val deleteLabel = stringResource(R.string.action_delete_draft)
    val openDraftLabel = stringResource(R.string.a11y_open_draft)
    SwipeActionsBox(
        enableStartToEnd = false,
        onEndToStart = onDelete,
        accessibilityActions = listOf(
            CustomAccessibilityAction(deleteLabel) {
                onDelete()
                true
            },
        ),
        background = { side ->
            if (side == SwipeActionSide.EndToStart) {
                Box(Modifier.fillMaxSize().padding(horizontal = 20.dp), contentAlignment = Alignment.CenterEnd) {
                    IconDelete(Modifier.size(24.dp))
                }
            }
        },
    ) {
        ListItem(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .clickable(onClickLabel = openDraftLabel, onClick = onOpen)
                .padding(start = 4.dp),
            supportingContent = {
                Column {
                    val recipients = (draft.to + draft.cc + draft.bcc).joinToString(", ")
                    Text(
                        if (recipients.isEmpty()) {
                            stringResource(R.string.out_no_recipients)
                        } else {
                            stringResource(R.string.message_to_format, recipients)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val preview = draft.body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
                    if (preview.isNotEmpty()) {
                        Text(
                            preview,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
        ) {
            Text(
                draft.subject.ifBlank { stringResource(R.string.no_subject) },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OutboxRow(entry: OutboxMessage) {
    ListItem(
        modifier = Modifier.padding(start = 4.dp),
        supportingContent = {
            Column {
                Text(
                    stringResource(
                        R.string.message_to_format,
                        entry.toJson.ifBlank { stringResource(R.string.unknown_parenthesized) },
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                entry.lastError?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        trailingContent = {
            Text(
                pluralStringResource(R.plurals.outbox_tries, entry.attemptCount, entry.attemptCount),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) {
        Text(
            entry.subject.ifBlank { stringResource(R.string.no_subject) },
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
