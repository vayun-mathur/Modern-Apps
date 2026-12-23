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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.library.ui.IconChat
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.IconSpeak
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Coolwalk dashboard secondary message card: surfaces the newest mirrored phone
 * message when no call is active, with quick Read Aloud (TTS), dismiss, and
 * tap-to-open Notification Center.
 */
@Composable
fun CarMessageCard(
    message: CarMirroredMessage,
    unreadCount: Int,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onReadAloud: (() -> Unit)? = null,
) {
    val palette = LocalCarPalette.current
    val dismissLabel = stringResource(R.string.car_notifications_dismiss)
    val readAloudLabel = stringResource(R.string.car_notifications_read_aloud)
    Surface(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth(),
        shape = CarCardShape,
        color = palette.cardSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = palette.accent,
                    modifier = Modifier.size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        IconChat(
                            modifier = Modifier.size(18.dp),
                            tint = palette.onAccent,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = message.sender.ifBlank { message.conversationTitle },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (message.appLabel.isNotBlank()) {
                        Text(
                            text = message.appLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (unreadCount > 1) {
                    Surface(
                        shape = CircleShape,
                        color = palette.badgeBackground,
                    ) {
                        Text(
                            text = unreadCount.coerceAtMost(99).toString(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.onBadge,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                if (onReadAloud != null) {
                    Surface(
                        onClick = onReadAloud,
                        shape = CircleShape,
                        color = palette.cardSurfaceElevated,
                        modifier =
                            Modifier
                                .size(34.dp)
                                .semantics {
                                    contentDescription = readAloudLabel
                                    role = Role.Button
                                },
                    ) {
                        Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                            IconSpeak(
                                modifier = Modifier.size(18.dp),
                                tint = palette.accent,
                            )
                        }
                    }
                }
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = palette.cardSurfaceElevated,
                    modifier =
                        Modifier
                            .size(34.dp)
                            .semantics {
                                contentDescription = dismissLabel
                                role = Role.Button
                            },
                ) {
                    Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                        IconClear(
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = palette.secondaryText,
                        )
                    }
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
    }
}
