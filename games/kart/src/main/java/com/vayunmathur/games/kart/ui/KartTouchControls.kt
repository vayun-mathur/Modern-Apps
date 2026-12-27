package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.domain.TouchDriveState
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private val COMPACT_CONTROLS_BREAKPOINT = 560.dp
private val CONTROLS_MAX_WIDTH = 960.dp
private val TOUCH_TARGET_MIN = 48.dp

/**
 * On-screen driving controls: steering thumbs + Rear-View on the left; pedals, Drift/Trick,
 * Item, and Back-Throw on the right. Every target is >= 48dp with TalkBack state.
 */
@Composable
fun KartTouchControls(
    actions: KartGameActions,
    modifier: Modifier = Modifier,
) {
    var held by remember { mutableStateOf(TouchDriveState.RELEASED) }
    val currentActions by rememberUpdatedState(actions)

    fun update(transform: (TouchDriveState) -> TouchDriveState) {
        val next = transform(held)
        held = next
        currentActions.onTouchDrive(next)
    }
    DisposableEffect(Unit) {
        onDispose {
            if (held != TouchDriveState.RELEASED) {
                held = TouchDriveState.RELEASED
                currentActions.onTouchDrive(TouchDriveState.RELEASED)
            }
        }
    }
    BoxWithConstraints(modifier.widthIn(max = CONTROLS_MAX_WIDTH).fillMaxWidth()) {
        val compact = maxWidth < COMPACT_CONTROLS_BREAKPOINT
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            LeftControlCluster(held = held, compact = compact, onUpdate = ::update)
            RightControlCluster(held = held, compact = compact, onUpdate = ::update)
        }
    }
}

@Composable
private fun LeftControlCluster(
    held: TouchDriveState,
    compact: Boolean,
    onUpdate: ((TouchDriveState) -> TouchDriveState) -> Unit,
) {
    if (compact) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs), horizontalAlignment = Alignment.Start) {
            TouchButton(
                label = stringResource(R.string.touch_rear_view),
                accessibilityLabel = stringResource(R.string.touch_rear_view_desc),
                held = held.lookBack,
                compact = true,
            ) {
                onUpdate { state -> state.copy(lookBack = it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                TouchButton(
                    label = stringResource(R.string.touch_left),
                    accessibilityLabel = stringResource(R.string.touch_left_desc),
                    held = held.steerLeft,
                    compact = true,
                ) {
                    onUpdate { state -> state.copy(steerLeft = it) }
                }
                TouchButton(
                    label = stringResource(R.string.touch_right),
                    accessibilityLabel = stringResource(R.string.touch_right_desc),
                    held = held.steerRight,
                    compact = true,
                ) {
                    onUpdate { state -> state.copy(steerRight = it) }
                }
            }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            TouchButton(
                label = stringResource(R.string.touch_left),
                accessibilityLabel = stringResource(R.string.touch_left_desc),
                held = held.steerLeft,
                compact = false,
            ) {
                onUpdate { state -> state.copy(steerLeft = it) }
            }
            TouchButton(
                label = stringResource(R.string.touch_right),
                accessibilityLabel = stringResource(R.string.touch_right_desc),
                held = held.steerRight,
                compact = false,
            ) {
                onUpdate { state -> state.copy(steerRight = it) }
            }
            TouchButton(
                label = stringResource(R.string.touch_rear_view),
                accessibilityLabel = stringResource(R.string.touch_rear_view_desc),
                held = held.lookBack,
                compact = false,
            ) {
                onUpdate { state -> state.copy(lookBack = it) }
            }
        }
    }
}

@Composable
private fun RightControlCluster(
    held: TouchDriveState,
    compact: Boolean,
    onUpdate: ((TouchDriveState) -> TouchDriveState) -> Unit,
) {
    if (compact) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            horizontalAlignment = Alignment.End,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                TouchButton(
                    label = stringResource(R.string.touch_item_back),
                    accessibilityLabel = stringResource(R.string.touch_item_back_desc),
                    held = held.itemBack,
                    compact = true,
                ) {
                    onUpdate { state -> state.copy(itemBack = it) }
                }
                TouchButton(
                    label = stringResource(R.string.touch_drift),
                    accessibilityLabel = stringResource(R.string.touch_drift_desc),
                    held = held.drift,
                    compact = true,
                ) {
                    onUpdate { state -> state.copy(drift = it) }
                }
                TouchButton(
                    label = stringResource(R.string.touch_item),
                    accessibilityLabel = stringResource(R.string.touch_item_desc),
                    held = held.item,
                    compact = true,
                ) {
                    onUpdate { state -> state.copy(item = it) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                TouchButton(
                    label = stringResource(R.string.touch_brake),
                    accessibilityLabel = stringResource(R.string.touch_brake_desc),
                    held = held.brake,
                    compact = true,
                ) {
                    onUpdate { state -> state.copy(brake = it) }
                }
                TouchButton(
                    label = stringResource(R.string.touch_gas),
                    accessibilityLabel = stringResource(R.string.touch_gas_desc),
                    held = held.gas,
                    compact = true,
                ) {
                    onUpdate { state -> state.copy(gas = it) }
                }
            }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            TouchButton(
                label = stringResource(R.string.touch_brake),
                accessibilityLabel = stringResource(R.string.touch_brake_desc),
                held = held.brake,
                compact = false,
            ) {
                onUpdate { state -> state.copy(brake = it) }
            }
            TouchButton(
                label = stringResource(R.string.touch_drift),
                accessibilityLabel = stringResource(R.string.touch_drift_desc),
                held = held.drift,
                compact = false,
            ) {
                onUpdate { state -> state.copy(drift = it) }
            }
            TouchButton(
                label = stringResource(R.string.touch_item_back),
                accessibilityLabel = stringResource(R.string.touch_item_back_desc),
                held = held.itemBack,
                compact = false,
            ) {
                onUpdate { state -> state.copy(itemBack = it) }
            }
            TouchButton(
                label = stringResource(R.string.touch_item),
                accessibilityLabel = stringResource(R.string.touch_item_desc),
                held = held.item,
                compact = false,
            ) {
                onUpdate { state -> state.copy(item = it) }
            }
            TouchButton(
                label = stringResource(R.string.touch_gas),
                accessibilityLabel = stringResource(R.string.touch_gas_desc),
                held = held.gas,
                compact = false,
            ) {
                onUpdate { state -> state.copy(gas = it) }
            }
        }
    }
}

@Composable
private fun TouchButton(
    label: String,
    accessibilityLabel: String,
    held: Boolean,
    compact: Boolean,
    onHold: (Boolean) -> Unit,
) {
    val currentOnHold by rememberUpdatedState(onHold)
    val stateText =
        if (held) {
            stringResource(R.string.touch_state_held)
        } else {
            stringResource(R.string.touch_state_released)
        }
    val containerColor =
        if (held) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
    val contentColor =
        if (held) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    Box(
        Modifier
            .widthIn(min = TOUCH_TARGET_MIN)
            .heightIn(min = TOUCH_TARGET_MIN)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = accessibilityLabel
                stateDescription = stateText
            }.background(containerColor, RoundedCornerShape(Spacing.sm))
            .pointerInput(label) {
                detectTapGestures(
                    onPress = {
                        currentOnHold(true)
                        try {
                            tryAwaitRelease()
                        } finally {
                            currentOnHold(false)
                        }
                    },
                )
            }.padding(
                horizontal = if (compact) Spacing.sm else Spacing.md,
                vertical = Spacing.sm,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
