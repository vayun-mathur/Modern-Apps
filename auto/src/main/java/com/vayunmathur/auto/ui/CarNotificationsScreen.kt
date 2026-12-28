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
import androidx.compose.runtime.remember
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
import com.vayunmathur.auto.domain.CarUiFormatters
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberClock
import kotlin.time.Duration.Companion.seconds

/** Actions emitted by the car Notification Center (`Route.Notifications`). */
@Immutable
data class CarNotificationsCallbacks(
    val onClearAll: () -> Unit,
    val onClose: () -> Unit,
    val onReply: (CarMirroredMessage) -> Unit,
    val onDismiss: (String) -> Unit,
    val onReadAloud: (CarMirroredMessage) -> Unit = {},
    val onMarkRead: (CarMirroredMessage) -> Unit = {},
    val onQuickReply: (CarMirroredMessage, String) -> Unit = { msg, _ -> onReply(msg) },
)

/**
 * Coolwalk Notification Center (`Route.Notifications`):
 * centered `"No notifications"` + `"Close"` pill when empty, and grouped Coolwalk
 * conversation cards with monogram avatars, app badges, relative timestamps,
 * Read Aloud speaking state, Mark Read, 1-tap Quick Reply chips, and Dismiss.
 */
@Composable
fun CarNotificationsScreen(
    messages: List<CarMirroredMessage>,
    canOpenMessaging: Boolean,
    callbacks: CarNotificationsCallbacks,
    modifier: Modifier = Modifier,
    speakingMessageId: String? = null,
    nowMillis: Long? = null,
) {
    val palette = LocalCarPalette.current
    val surfaceBg = if (palette.dark) Color(0xFF1A1B1C) else palette.cardSurface
    val clockNow = rememberClock(30.seconds)
    val effectiveNow = nowMillis ?: clockNow()
    val conversations =
        remember(messages) {
            CarUiFormatters.groupConversations(
                messages = messages,
                threadIdOf = { it.threadId.ifBlank { it.id } },
                maxLinesPerThread = 3,
            )
        }

    Surface(
        modifier = modifier.fillMaxSize(),
        shape = LocalCarCardShape.current,
        color = surfaceBg,
    ) {
        if (conversations.isEmpty()) {
            NotificationsEmptyBody(
                onClose = callbacks.onClose,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(Modifier.fillMaxSize()) {
                NotificationsHeader(
                    unreadTotal = messages.size,
                    onClearAll = callbacks.onClearAll,
                    onClose = callbacks.onClose,
                )
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(conversations, key = { it.threadId }) { conv ->
                        val latest = conv.latest
                        CarNotificationMessageCard(
                            conversation = conv,
                            canReplyOrOpen = latest.canReply || canOpenMessaging,
                            isSpeaking =
                                speakingMessageId != null &&
                                    conv.recentMessages.any { it.id == speakingMessageId },
                            nowMillis = effectiveNow,
                            onReadAloud = { callbacks.onReadAloud(latest) },
                            onMarkRead = { callbacks.onMarkRead(latest) },
                            onReply = { callbacks.onReply(latest) },
                            onQuickReply = { text -> callbacks.onQuickReply(latest, text) },
                            onDismiss = { callbacks.onDismiss(latest.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationsHeader(
    unreadTotal: Int,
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
            fontWeight = FontWeight.SemiBold,
            color = palette.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        Surface(shape = RoundedCornerShape(percent = 50), color = palette.badgeBackground) {
            Text(
                text = unreadTotal.coerceAtMost(99).toString(),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = palette.onBadge,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
        Box(Modifier.weight(1f))
        FilledTonalButton(onClick = onClearAll, modifier = Modifier.heightIn(min = 52.dp)) {
            Text(
                text = stringResource(R.string.car_notifications_clear_all),
                fontSize = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Surface(
            onClick = onClose,
            shape = CircleShape,
            color = palette.cardSurfaceElevated,
            modifier =
                Modifier.size(52.dp).semantics {
                    contentDescription = closeDescription
                    role = Role.Button
                },
        ) {
            Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                IconClose(modifier = Modifier.size(24.dp), tint = palette.primaryText)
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
            modifier = Modifier.widthIn(min = 136.dp).heightIn(min = 56.dp),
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
