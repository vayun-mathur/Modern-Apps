package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconNotifications
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import java.text.DateFormat
import java.util.Date

/** Actions emitted by the car Notification Center (`Route.Notifications`). */
@Immutable
data class CarNotificationsCallbacks(
    val onClearAll: () -> Unit,
    val onClose: () -> Unit,
    val onReply: (CarMirroredMessage) -> Unit,
    val onDismiss: (String) -> Unit,
)

/**
 * Coolwalk Notification Center (`Route.Notifications`, matching
 * `notification_center_fragment.xml`): rounded `24dp` card with header,
 * "Clear all" button, scrollable list of mirrored messages (sender, body,
 * timestamp, reply/dismiss), and clean empty state ("No new messages").
 */
@Composable
fun CarNotificationsScreen(
    messages: List<CarMirroredMessage>,
    canOpenMessaging: Boolean,
    callbacks: CarNotificationsCallbacks,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    Surface(
        modifier = modifier.fillMaxSize(),
        shape = CarCardShape,
        color = palette.cardSurface,
    ) {
        Column(Modifier.fillMaxSize()) {
            NotificationsHeader(
                hasMessages = messages.isNotEmpty(),
                onClearAll = callbacks.onClearAll,
                onClose = callbacks.onClose,
            )
            if (messages.isEmpty()) {
                NotificationsEmptyBody(modifier = Modifier.weight(1f).fillMaxWidth())
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(messages, key = { it.id }) { message ->
                        NotificationMessageItem(
                            message = message,
                            canReplyOrOpen = message.canReply || canOpenMessaging,
                            onReply = { callbacks.onReply(message) },
                            onDismiss = { callbacks.onDismiss(message.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationsHeader(
    hasMessages: Boolean,
    onClearAll: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalCarPalette.current
    val closeDescription = stringResource(R.string.car_notifications_close)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.car_notifications_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = palette.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (hasMessages) {
            FilledTonalButton(onClick = onClearAll) {
                Text(
                    text = stringResource(R.string.car_notifications_clear_all),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Surface(
            onClick = onClose,
            shape = CircleShape,
            color = palette.cardSurfaceElevated,
            modifier =
                Modifier
                    .size(48.dp)
                    .semantics {
                        contentDescription = closeDescription
                        role = Role.Button
                    },
        ) {
            Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                IconClose(modifier = Modifier.size(22.dp), tint = palette.primaryText)
            }
        }
    }
}

@Composable
private fun NotificationsEmptyBody(modifier: Modifier = Modifier) {
    val palette = LocalCarPalette.current
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        IconNotifications(
            modifier = Modifier.size(48.dp),
            tint = palette.secondaryText,
            contentDescription = null,
        )
        Text(
            text = stringResource(R.string.car_notifications_empty),
            style = MaterialTheme.typography.titleMedium,
            color = palette.secondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NotificationMessageItem(
    message: CarMirroredMessage,
    canReplyOrOpen: Boolean,
    onReply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalCarPalette.current
    val dismissDescription = stringResource(R.string.car_notifications_dismiss)
    val senderName = message.sender.ifBlank { message.conversationTitle }
    val timeLabel = formatMessageTime(message.timestampMs)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = palette.cardSurfaceElevated,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = palette.accent,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    val initial = senderName.firstOrNull()?.uppercaseChar()
                    if (initial != null && initial.isLetterOrDigit()) {
                        Text(
                            text = initial.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.onAccent,
                        )
                    } else {
                        IconPerson(modifier = Modifier.size(22.dp), tint = palette.onAccent)
                    }
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = senderName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (timeLabel != null) {
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.secondaryText,
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    text = message.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onReply,
                enabled = canReplyOrOpen,
            ) {
                Text(
                    text = stringResource(R.string.car_notifications_reply),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                onClick = onDismiss,
                shape = CircleShape,
                color = palette.cardSurface,
                modifier =
                    Modifier
                        .size(44.dp)
                        .semantics {
                            contentDescription = dismissDescription
                            role = Role.Button
                        },
            ) {
                Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    IconClear(
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = palette.secondaryText,
                    )
                }
            }
        }
    }
}

private fun formatMessageTime(timestampMs: Long): String? {
    if (timestampMs <= 0L) return null
    return DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timestampMs))
}
