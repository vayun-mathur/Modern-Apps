package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CarAppRoles
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconCallEnd
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconMicOff
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberClock
import kotlin.time.Duration.Companion.seconds

/** Actions emitted by the full-screen Coolwalk In-Call view (`Route.InCall`). */
@Immutable
data class CarInCallCallbacks(
    val onBack: () -> Unit,
    val onAnswer: () -> Unit,
    val onEnd: () -> Unit,
    val onMuteToggle: () -> Unit,
    val onHoldToggle: () -> Unit,
)

/**
 * Full-screen Coolwalk in-call card (`Route.InCall`, matching
 * `material_in_call_view_fragment.xml`): caller avatar/initials, name or number,
 * live status/timer, and large circular Mute / Hold / Answer / red End Call
 * buttons inside a `24dp` rounded surface.
 */
@Composable
fun CarInCallScreen(
    call: ActiveCallInfo?,
    callbacks: CarInCallCallbacks,
    modifier: Modifier = Modifier,
    nowMillis: Long? = null,
) {
    val palette = LocalCarPalette.current
    val caller = call?.number?.takeIf { it.isNotBlank() } ?: stringResource(R.string.car_call_unknown)
    val clockNow = rememberClock(1.seconds)
    val statusText =
        when {
            call == null -> stringResource(R.string.car_call_unknown)
            call.isIncoming -> stringResource(R.string.car_call_incoming)
            call.held -> stringResource(R.string.car_call_on_hold)
            else -> CarAppRoles.formatCallDuration(call.acceptedMs, nowMillis ?: clockNow())
        }
    val backDescription = stringResource(R.string.car_in_call_back)

    Surface(
        modifier = modifier.fillMaxSize(),
        shape = LocalCarCardShape.current,
        color = palette.cardSurface,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < COMPACT_IN_CALL_HEIGHT
            val avatarSize = if (compact) 84.dp else 108.dp
            val actionSize = if (compact) 64.dp else 74.dp

            Surface(
                onClick = callbacks.onBack,
                shape = CircleShape,
                color = palette.cardSurfaceElevated,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(16.dp)
                        .size(48.dp)
                        .semantics {
                            contentDescription = backDescription
                            role = Role.Button
                        },
            ) {
                Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    IconBack(modifier = Modifier.size(24.dp), tint = palette.primaryText)
                }
            }

            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 18.dp, Alignment.CenterVertically),
            ) {
                CallerAvatar(caller = caller, size = avatarSize)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = caller,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (call?.isIncoming == true) palette.callAnswer else palette.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (call != null) {
                    InCallActionRow(
                        call = call,
                        actionSize = actionSize,
                        callbacks = callbacks,
                    )
                }
            }
        }
    }
}

@Composable
private fun CallerAvatar(
    caller: String,
    size: Dp,
) {
    val palette = LocalCarPalette.current
    Surface(
        shape = CircleShape,
        color = palette.cardSurfaceElevated,
        modifier = Modifier.size(size),
    ) {
        Box(contentAlignment = Alignment.Center) {
            val initial = caller.firstOrNull { it.isLetter() }?.uppercaseChar()
            if (initial != null) {
                Text(
                    text = initial.toString(),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = palette.accent,
                )
            } else {
                IconPerson(modifier = Modifier.size(size * 0.48f), tint = palette.accent)
            }
        }
    }
}

@Composable
private fun InCallActionRow(
    call: ActiveCallInfo,
    actionSize: Dp,
    callbacks: CarInCallCallbacks,
) {
    val palette = LocalCarPalette.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (call.isIncoming) {
            InCallLabeledButton(
                label = stringResource(R.string.car_call_answer),
                containerColor = palette.callAnswer,
                size = actionSize,
                onClick = callbacks.onAnswer,
            ) {
                IconCall(modifier = Modifier.size(30.dp), tint = palette.onCallAction)
            }
            InCallLabeledButton(
                label = stringResource(R.string.car_call_decline),
                containerColor = palette.callEnd,
                size = actionSize,
                onClick = callbacks.onEnd,
            ) {
                IconCallEnd(modifier = Modifier.size(30.dp), tint = palette.onCallAction)
            }
        } else {
            val muteBg = if (call.muted) palette.accent else palette.cardSurfaceElevated
            val muteFg = if (call.muted) palette.onAccent else palette.primaryText
            InCallLabeledButton(
                label = stringResource(if (call.muted) R.string.car_call_unmute else R.string.car_call_mute),
                containerColor = muteBg,
                size = actionSize,
                onClick = callbacks.onMuteToggle,
            ) {
                if (call.muted) {
                    IconMicOff(modifier = Modifier.size(28.dp), tint = muteFg)
                } else {
                    IconMic(modifier = Modifier.size(28.dp), tint = muteFg)
                }
            }
            val holdBg = if (call.held) palette.accent else palette.cardSurfaceElevated
            val holdFg = if (call.held) palette.onAccent else palette.primaryText
            InCallLabeledButton(
                label = stringResource(if (call.held) R.string.car_call_resume else R.string.car_call_hold),
                containerColor = holdBg,
                size = actionSize,
                onClick = callbacks.onHoldToggle,
            ) {
                if (call.held) {
                    IconPlay(modifier = Modifier.size(28.dp), tint = holdFg)
                } else {
                    IconPause(modifier = Modifier.size(28.dp), tint = holdFg)
                }
            }
            InCallLabeledButton(
                label = stringResource(R.string.car_call_end),
                containerColor = palette.callEnd,
                size = actionSize,
                onClick = callbacks.onEnd,
            ) {
                IconCallEnd(modifier = Modifier.size(30.dp), tint = palette.onCallAction)
            }
        }
    }
}

@Composable
private fun InCallLabeledButton(
    label: String,
    containerColor: Color,
    size: Dp,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val palette = LocalCarPalette.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = containerColor,
            modifier =
                Modifier
                    .size(size)
                    .semantics {
                        contentDescription = label
                        role = Role.Button
                    },
        ) {
            Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                icon()
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = palette.secondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val COMPACT_IN_CALL_HEIGHT = 430.dp
