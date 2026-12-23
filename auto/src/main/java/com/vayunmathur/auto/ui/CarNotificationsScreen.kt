package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconMarkRead
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconSpeak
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
    val onReadAloud: (CarMirroredMessage) -> Unit = {},
    val onMarkRead: (CarMirroredMessage) -> Unit = {},
)

/**
 * Coolwalk Notification Center (`Route.Notifications`, matching `10_notifications.png`):
 * centered `"No notifications"` + `"Close"` pill when empty, and Coolwalk message cards
 * with Read Aloud, Mark Read, Reply, Clear all, and Close controls when populated.
 */
@Composable
fun CarNotificationsScreen(
    messages: List<CarMirroredMessage>,
    canOpenMessaging: Boolean,
    callbacks: CarNotificationsCallbacks,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    val surfaceBg = if (palette.dark) Color(0xFF1C1C1C) else palette.cardSurface
    Surface(
        modifier = modifier.fillMaxSize(),
        shape = LocalCarCardShape.current,
        color = surfaceBg,
    ) {
        if (messages.isEmpty()) {
            NotificationsEmptyBody(
                onClose = callbacks.onClose,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(Modifier.fillMaxSize()) {
                NotificationsHeader(
                    onClearAll = callbacks.onClearAll,
                    onClose = callbacks.onClose,
                )
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(messages, key = { it.id }) { message ->
                        NotificationMessageItem(
                            message = message,
                            canReplyOrOpen = message.canReply || canOpenMessaging,
                            onReadAloud = { callbacks.onReadAloud(message) },
                            onMarkRead = { callbacks.onMarkRead(message) },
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
    onClearAll: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalCarPalette.current
    val closeDescription = stringResource(R.string.car_notifications_close)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.car_notifications_title),
            fontSize = 26.sp,
            fontWeight = FontWeight.Normal,
            color = palette.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        FilledTonalButton(onClick = onClearAll) {
            Text(
                text = stringResource(R.string.car_notifications_clear_all),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
private fun NotificationsEmptyBody(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    val closeBg = if (palette.dark) Color(0xFF3D403F) else palette.cardSurfaceElevated
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = stringResource(R.string.car_notifications_empty),
            fontSize = 25.sp,
            fontWeight = FontWeight.Normal,
            color = palette.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Surface(
            onClick = onClose,
            shape = RoundedCornerShape(percent = 50),
            color = closeBg,
            modifier = Modifier.widthIn(min = 128.dp).heightIn(min = 56.dp),
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 30.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.car_notifications_close_button),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.primaryText,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun NotificationMessageItem(
    message: CarMirroredMessage,
    canReplyOrOpen: Boolean,
    onReadAloud: () -> Unit,
    onMarkRead: () -> Unit,
    onReply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalCarPalette.current
    val dismissDescription = stringResource(R.string.car_notifications_dismiss)
    val senderName = message.sender.ifBlank { message.conversationTitle }
    val timeLabel = formatMessageTime(message.timestampMs)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = palette.cardSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = palette.accent,
                    modifier = Modifier.size(48.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val initial = senderName.firstOrNull()?.uppercaseChar()
                        if (initial != null && initial.isLetterOrDigit()) {
                            Text(
                                text = initial.toString(),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.onAccent,
                            )
                        } else {
                            IconPerson(modifier = Modifier.size(22.dp), tint = palette.onAccent)
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = senderName,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (message.appLabel.isNotBlank()) {
                            Text(
                                text = message.appLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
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
                        fontSize = 18.sp,
                        color = palette.secondaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = palette.cardSurfaceElevated,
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onReadAloud) {
                    IconSpeak(modifier = Modifier.size(18.dp), tint = palette.accent)
                    Text(
                        text = stringResource(R.string.car_notifications_read_aloud),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                TextButton(onClick = onMarkRead) {
                    IconMarkRead(modifier = Modifier.size(18.dp), tint = palette.accent)
                    Text(
                        text = stringResource(R.string.car_notifications_mark_read),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                TextButton(onClick = onReply, enabled = canReplyOrOpen) {
                    Text(
                        text = stringResource(R.string.car_notifications_reply),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
