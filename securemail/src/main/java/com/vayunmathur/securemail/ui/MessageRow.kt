package com.vayunmathur.securemail.ui

import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDeleteForever
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconMarkRead
import com.vayunmathur.library.ui.IconMarkUnread
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.SwipeActionSide
import com.vayunmathur.library.ui.SwipeActionsBox
import com.vayunmathur.library.ui.Text
import com.vayunmathur.securemail.R
import com.vayunmathur.securemail.data.StoredMessagePreview
import java.text.DateFormat
import java.util.Date

/**
 * One folder-list row, email-app style: unread stripe, bold subject when
 * unread, sender + one-line preview, date pinned top-right and a fixed trust
 * icon slot bottom-right. Swipe right toggles read, swipe left trashes.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageRow(
    msg: StoredMessagePreview,
    showRecipient: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleRead: () -> Unit,
    onSwipeDelete: () -> Unit,
    inTrash: Boolean,
    isActive: Boolean = false,
) {
    val markLabel = stringResource(if (msg.isRead) R.string.action_mark_as_unread else R.string.action_mark_as_read)
    val deleteLabel = stringResource(if (inTrash) R.string.action_delete_forever else R.string.action_move_to_trash)
    val openLabel = stringResource(R.string.a11y_open_message)
    val selectLabel = stringResource(R.string.a11y_select_message)
    val unreadText = stringResource(R.string.a11y_unread)
    val selectedText = stringResource(R.string.a11y_selected)
    val rowStateDesc = buildList {
        if (isSelected) add(selectedText)
        if (!msg.isRead) add(unreadText)
    }.joinToString(", ")
    val bgColor = when {
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
        isActive -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.surface
    }
    SwipeActionsBox(
        onStartToEnd = onToggleRead,
        onEndToStart = onSwipeDelete,
        accessibilityActions = listOf(
            CustomAccessibilityAction(markLabel) {
                onToggleRead()
                true
            },
            CustomAccessibilityAction(deleteLabel) {
                onSwipeDelete()
                true
            },
        ),
        background = { side ->
            when (side) {
                SwipeActionSide.StartToEnd -> Box(
                    Modifier.fillMaxSize().padding(horizontal = 20.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { if (msg.isRead) IconMarkUnread() else IconMarkRead() }
                SwipeActionSide.EndToStart -> Box(
                    Modifier.fillMaxSize().padding(horizontal = 20.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) { if (inTrash) IconDeleteForever() else IconDelete() }
                SwipeActionSide.None -> Unit
            }
        },
    ) {
        Row(
            Modifier
                .semantics(mergeDescendants = true) {
                    if (rowStateDesc.isNotEmpty()) stateDescription = rowStateDesc
                    if (isSelected) selected = true
                }
                .combinedClickable(
                    onClick = onClick,
                    onClickLabel = openLabel,
                    onLongClick = onLongClick,
                    onLongClickLabel = selectLabel,
                )
                .background(bgColor)
                .height(IntrinsicSize.Min),
        ) {
            Surface(
                modifier = Modifier.width(4.dp).fillMaxHeight(),
                color = if (msg.isRead) Color.Transparent else MaterialTheme.colorScheme.primary,
            ) {}
            ListItem(
                supportingContent = { RowSupport(msg, showRecipient) },
                modifier = Modifier.weight(1f),
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            ) {
                Text(
                    msg.decryptedSubject?.ifBlank { stringResource(R.string.no_subject) }
                        ?: stringResource(R.string.message_encrypted),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (msg.isRead) FontWeight.Normal else FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            RowTrailing(msg)
        }
    }
}

@Composable
private fun RowSupport(msg: StoredMessagePreview, showRecipient: Boolean) {
    Column {
        Text(
            if (showRecipient) {
                stringResource(R.string.message_to_format, msg.toJson.ifBlank { stringResource(R.string.unknown_parenthesized) })
            } else {
                msg.from.ifBlank { stringResource(R.string.encrypted_sender_parenthesized) }
            },
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val preview = remember(msg.preview) {
            msg.preview?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
        }
        Text(
            preview ?: if (msg.unencrypted) "" else stringResource(R.string.message_open_to_decrypt),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RowTrailing(msg: StoredMessagePreview) {
    val context = LocalContext.current
    val notEncryptedDesc = stringResource(R.string.reader_not_encrypted)
    val encryptedDesc = stringResource(R.string.message_encrypted)
    val date = remember(msg.dateMillis) {
        if (DateUtils.isToday(msg.dateMillis)) {
            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(msg.dateMillis))
        } else {
            val thisYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            val msgYear = java.util.Calendar.getInstance().apply { timeInMillis = msg.dateMillis }
                .get(java.util.Calendar.YEAR)
            val yearFlag = if (msgYear == thisYear) DateUtils.FORMAT_NO_YEAR else 0
            DateUtils.formatDateTime(
                context,
                msg.dateMillis,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or yearFlag,
            )
        }
    }
    // Fills the row height: date pinned to the top, a fixed 16dp icon slot
    // pinned to the bottom (empty when there's nothing to flag) so every row
    // lines up the same way.
    Column(
        modifier = Modifier.fillMaxHeight().padding(top = 14.dp, bottom = 12.dp, end = 16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.End,
    ) {
        Text(date, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.size(16.dp)) {
            when {
                msg.unencrypted -> IconWarning(
                    Modifier.size(16.dp).semantics { contentDescription = notEncryptedDesc },
                    tint = MaterialTheme.colorScheme.error,
                )
                !msg.hasDecryptedBody -> IconLock(
                    Modifier.size(16.dp).semantics { contentDescription = encryptedDesc },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
