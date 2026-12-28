package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.IconSpeak
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberClock
import kotlin.time.Duration.Companion.seconds

/**
 * Coolwalk dashboard secondary message card: deterministic monogram avatar with
 * overlapping app source badge, relative timestamp, unread badge pill, grouped
 * message preview, and driving-safe Read Aloud (with speaking state) + Dismiss controls.
 */
@Composable
fun CarMessageCard(
    message: CarMirroredMessage,
    unreadCount: Int,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onReadAloud: (() -> Unit)? = null,
    isSpeaking: Boolean = false,
    nowMillis: Long? = null,
) {
    val palette = LocalCarPalette.current
    val clockNow = rememberClock(30.seconds)
    val effectiveNow = nowMillis ?: clockNow()
    val dismissLabel = stringResource(R.string.car_notifications_dismiss)
    val readAloudLabel =
        stringResource(if (isSpeaking) R.string.car_notifications_reading else R.string.car_notifications_read_aloud)
    val senderName = message.sender.ifBlank { message.conversationTitle }
    val timeLabel = formatCarMessageRelativeTime(message.timestampMs, effectiveNow)
    val appBadgeColor =
        Color(CarUiFormatters.messagingAppBadgeArgb(message.packageName, message.appLabel))

    Surface(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth(),
        shape = CarCardShape,
        color = palette.cardSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CarContactAvatar(
                    displayName = senderName,
                    size = 44.dp,
                    badgeLabel = message.appLabel,
                    badgePackageName = message.packageName,
                    badgeBorderColor = palette.cardSurface,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = senderName,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (unreadCount > 1) {
                            Surface(shape = RoundedCornerShape(percent = 50), color = palette.badgeBackground) {
                                Text(
                                    text = unreadCount.coerceAtMost(99).toString(),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.onBadge,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (message.appLabel.isNotBlank()) {
                            Text(
                                text = message.appLabel,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (palette.dark) palette.accent else appBadgeColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (timeLabel != null) {
                            Text(
                                text = timeLabel,
                                fontSize = 13.sp,
                                color = palette.secondaryText,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (onReadAloud != null) {
                    val readBg = if (isSpeaking) palette.accent else palette.cardSurfaceElevated
                    val readFg = if (isSpeaking) palette.onAccent else palette.accent
                    Surface(
                        onClick = onReadAloud,
                        shape = CircleShape,
                        color = readBg,
                        modifier =
                            Modifier.size(44.dp).semantics {
                                contentDescription = readAloudLabel
                                role = Role.Button
                            },
                    ) {
                        Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                            IconSpeak(modifier = Modifier.size(20.dp), tint = readFg)
                        }
                    }
                }
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = palette.cardSurfaceElevated,
                    modifier =
                        Modifier.size(44.dp).semantics {
                            contentDescription = dismissLabel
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
            Text(
                text = message.body,
                fontSize = 16.sp,
                color = palette.secondaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
