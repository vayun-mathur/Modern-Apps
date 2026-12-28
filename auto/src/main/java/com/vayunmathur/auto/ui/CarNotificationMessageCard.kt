package com.vayunmathur.auto.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.domain.CarUiFormatters
import com.vayunmathur.auto.domain.GroupedConversation
import com.vayunmathur.auto.domain.RelativeTimeBucket
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.IconMarkRead
import com.vayunmathur.library.ui.IconSend
import com.vayunmathur.library.ui.IconSpeak
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import java.text.DateFormat
import java.util.Date

/**
 * Glanceable Coolwalk conversation card inside [CarNotificationsScreen]:
 * deterministic colored monogram avatar + app source badge, relative timestamp,
 * unread count pill, up to 3 grouped message preview lines, driving-safe `52dp`
 * Read Aloud (with speaking state) / Mark Read / Reply / Dismiss bar, and 1-tap
 * Quick Reply chips wired to `MessageReplyRoute`.
 */
@Composable
fun CarNotificationMessageCard(
    conversation: GroupedConversation<CarMirroredMessage>,
    canReplyOrOpen: Boolean,
    isSpeaking: Boolean,
    nowMillis: Long,
    onReadAloud: () -> Unit,
    onMarkRead: () -> Unit,
    onReply: () -> Unit,
    onQuickReply: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    val latest = conversation.latest
    val dismissDescription = stringResource(R.string.car_notifications_dismiss)
    val senderName = latest.sender.ifBlank { latest.conversationTitle }
    val timeLabel = formatCarMessageRelativeTime(latest.timestampMs, nowMillis)
    val appBadgeColor =
        Color(CarUiFormatters.messagingAppBadgeArgb(latest.packageName, latest.appLabel))
    val quickReplies =
        listOf(
            stringResource(R.string.car_notifications_quick_reply_text),
            stringResource(R.string.car_notifications_quick_reply_cant_talk),
            stringResource(R.string.car_notifications_quick_reply_soon),
            stringResource(R.string.car_notifications_quick_reply_ok),
        )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = palette.cardSurface,
        border = BorderStroke(1.dp, palette.divider.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                CarContactAvatar(
                    displayName = senderName,
                    size = 54.dp,
                    badgeLabel = latest.appLabel,
                    badgePackageName = latest.packageName,
                    badgeBorderColor = palette.cardSurface,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = senderName,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (latest.appLabel.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(percent = 50),
                                color = appBadgeColor.copy(alpha = if (palette.dark) 0.24f else 0.14f),
                            ) {
                                Text(
                                    text = latest.appLabel,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (palette.dark) palette.primaryText else appBadgeColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                )
                            }
                        }
                        if (conversation.unreadCount > 1) {
                            Surface(shape = RoundedCornerShape(percent = 50), color = palette.badgeBackground) {
                                Text(
                                    text =
                                        stringResource(
                                            R.string.car_notifications_new_count,
                                            conversation.unreadCount,
                                        ),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.onBadge,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                )
                            }
                        }
                        if (timeLabel != null) {
                            Text(
                                text = timeLabel,
                                fontSize = 15.sp,
                                color = palette.secondaryText,
                                maxLines = 1,
                            )
                        }
                    }
                    conversation.recentMessages.forEachIndexed { idx, msg ->
                        val isNewest = idx == conversation.recentMessages.lastIndex
                        Text(
                            text = msg.body,
                            fontSize = if (isNewest) 19.sp else 16.sp,
                            fontWeight = if (isNewest) FontWeight.Normal else FontWeight.Normal,
                            color = if (isNewest) palette.primaryText.copy(alpha = 0.92f) else palette.secondaryText,
                            maxLines = if (conversation.recentMessages.size == 1) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = palette.cardSurfaceElevated,
                    modifier =
                        Modifier.size(52.dp).semantics {
                            contentDescription = dismissDescription
                            role = Role.Button
                        },
                ) {
                    Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                        IconClear(
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = palette.secondaryText,
                        )
                    }
                }
            }
            NotificationActionRow(
                isSpeaking = isSpeaking,
                canReplyOrOpen = canReplyOrOpen,
                onReadAloud = onReadAloud,
                onMarkRead = onMarkRead,
                onReply = onReply,
            )
            if (latest.canReply) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (chipText in quickReplies) {
                        Surface(
                            onClick = { onQuickReply(chipText) },
                            shape = RoundedCornerShape(percent = 50),
                            color = palette.cardSurfaceElevated,
                            border = BorderStroke(1.dp, palette.divider),
                            modifier = Modifier.heightIn(min = 50.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconSend(modifier = Modifier.size(16.dp), tint = palette.accent)
                                Text(
                                    text = chipText,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.primaryText,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationActionRow(
    isSpeaking: Boolean,
    canReplyOrOpen: Boolean,
    onReadAloud: () -> Unit,
    onMarkRead: () -> Unit,
    onReply: () -> Unit,
) {
    val palette = LocalCarPalette.current
    val readBg = if (isSpeaking) palette.accent else palette.accent.copy(alpha = if (palette.dark) 0.22f else 0.14f)
    val readFg = if (isSpeaking) palette.onAccent else palette.accent
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = onReadAloud,
            shape = RoundedCornerShape(percent = 50),
            color = readBg,
            modifier = Modifier.heightIn(min = 52.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconSpeak(modifier = Modifier.size(20.dp), tint = readFg)
                Text(
                    text =
                        stringResource(
                            if (isSpeaking) {
                                R.string.car_notifications_reading
                            } else {
                                R.string.car_notifications_read_aloud
                            },
                        ),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = readFg,
                    maxLines = 1,
                )
            }
        }
        Surface(
            onClick = onMarkRead,
            shape = RoundedCornerShape(percent = 50),
            color = palette.cardSurfaceElevated,
            modifier = Modifier.heightIn(min = 52.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconMarkRead(modifier = Modifier.size(20.dp), tint = palette.primaryText)
                Text(
                    text = stringResource(R.string.car_notifications_mark_read),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.primaryText,
                    maxLines = 1,
                )
            }
        }
        Surface(
            onClick = onReply,
            enabled = canReplyOrOpen,
            shape = RoundedCornerShape(percent = 50),
            color = palette.cardSurfaceElevated,
            modifier = Modifier.heightIn(min = 52.dp),
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.car_notifications_reply),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (canReplyOrOpen) palette.primaryText else palette.secondaryText.copy(alpha = 0.5f),
                    maxLines = 1,
                )
            }
        }
    }
}

/** Formats a car message timestamp as localized relative age (`Just now`, `3m ago`, `2h ago`) or short clock time. */
@Composable
internal fun formatCarMessageRelativeTime(
    timestampMs: Long,
    nowMillis: Long,
): String? {
    val parts = CarUiFormatters.relativeTimeParts(timestampMs, nowMillis) ?: return null
    return when (parts.bucket) {
        RelativeTimeBucket.JUST_NOW -> stringResource(R.string.car_notifications_time_just_now)
        RelativeTimeBucket.MINUTES -> stringResource(R.string.car_notifications_time_minutes, parts.amount)
        RelativeTimeBucket.HOURS -> stringResource(R.string.car_notifications_time_hours, parts.amount)
        RelativeTimeBucket.OLDER -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timestampMs))
    }
}
