package com.vayunmathur.games.hub.ui.screens

import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.R
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.sdk.controller.ControllerButton
import com.vayunmathur.sdk.controller.ControllerContract
import kotlinx.coroutines.delay
import kotlin.math.abs

private val SLOT_BADGE_COLORS = listOf(Color(0xFFE53935), Color(0xFF1E88E5), Color(0xFF43A047), Color(0xFFFB8C00))

private class KartDeckSnapshot {
    @Volatile var touchSteer = 0f

    @Volatile var tiltSteer = 0f

    @Volatile var tiltEnabled = false

    @Volatile var autoGas = false

    @Volatile var gasHeld = false

    @Volatile var brakeHeld = false

    @Volatile var buttons = 0L
}

/**
 * Inputs-only ergonomic Play-on-TV racing controller deck for Kart TV (zero 3D rendering).
 *
 * Exposes [KartSteeringSlider] + optional accelerometer tilt-steering, Gas (plus Auto-Gas),
 * Drift, Brake, Item, Back-Throw, Rear-View, Pause, P1–P4 slot badge, latency, and rumble.
 */
@Composable
internal fun KartControllerDeck(
    state: ControllerPadState,
    onInput: (buttons: Long, axes: List<Float>, hatX: Int, hatY: Int) -> Unit,
    onLeave: () -> Unit,
) {
    val snapshot = remember { KartDeckSnapshot() }
    val latestInput by rememberUpdatedState(onInput)
    var tiltEnabled by remember { mutableStateOf(false) }
    var autoGas by remember { mutableStateOf(false) }
    var tiltVisual by remember { mutableFloatStateOf(0f) }

    val view = LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    val context = LocalContext.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val wideDeck = isExpandedWidth() || (isMediumWidth() && isCompactHeight()) || isLandscape
    DisposableEffect(tiltEnabled, isLandscape, context) {
        snapshot.tiltEnabled = tiltEnabled
        if (!tiltEnabled) {
            snapshot.tiltSteer = 0f
            tiltVisual = 0f
            return@DisposableEffect onDispose { }
        }
        val manager = context.getSystemService(SensorManager::class.java)
        val accel = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener =
            object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val s = tiltToSteer(event.values[0], event.values[1], isLandscape)
                    snapshot.tiltSteer = s
                    tiltVisual = s
                }

                override fun onAccuracyChanged(
                    sensor: Sensor?,
                    accuracy: Int,
                ) = Unit
            }
        if (accel != null) manager.registerListener(listener, accel, SensorManager.SENSOR_DELAY_GAME)
        onDispose {
            manager?.unregisterListener(listener)
            snapshot.tiltSteer = 0f
            tiltVisual = 0f
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L / ControllerContract.INPUT_HZ)
            val steer =
                if (snapshot.tiltEnabled &&
                    abs(snapshot.touchSteer) < 0.05f
                ) {
                    snapshot.tiltSteer
                } else {
                    snapshot.touchSteer
                }
            val gas = if (snapshot.gasHeld || (snapshot.autoGas && !snapshot.brakeHeld)) 1f else 0f
            val brake = if (snapshot.brakeHeld) 1f else 0f
            var bits = snapshot.buttons
            if (gas > 0.5f) bits = bits or ControllerButton.RIGHT_TRIGGER.bit
            if (brake > 0.5f) bits = bits or ControllerButton.B.bit
            latestInput(bits, listOf(steer, 0f, 0f, 0f, gas, brake), 0, 0)
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        KartDeckHeader(state = state, onLeave = onLeave)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = tiltEnabled,
                onClick = { tiltEnabled = !tiltEnabled },
                label = { Text(stringResource(R.string.pad_tilt_steer), maxLines = 1) },
            )
            FilterChip(
                selected = autoGas,
                onClick = {
                    autoGas = !autoGas
                    snapshot.autoGas = autoGas
                },
                label = { Text(stringResource(R.string.pad_auto_gas), maxLines = 1) },
            )
            Box(Modifier.weight(1f))
            DeckHoldButton(
                label = stringResource(R.string.pad_pause),
                minHeight = 40.dp,
                accent = MaterialTheme.colorScheme.secondaryContainer,
                accentContent = MaterialTheme.colorScheme.onSecondaryContainer,
                onHeld = { snapshot.buttons = toggleBit(snapshot.buttons, ControllerButton.START.bit, it) },
            )
        }
        if (wideDeck) {
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SteeringCluster(snapshot, tiltEnabled, tiltVisual, Modifier.weight(1f))
                ActionPedalCluster(snapshot, Modifier.weight(1f))
            }
        } else {
            SteeringCluster(snapshot, tiltEnabled, tiltVisual, Modifier.fillMaxWidth())
            ActionPedalCluster(snapshot, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun KartDeckHeader(
    state: ControllerPadState,
    onLeave: () -> Unit,
) {
    val slotColor = SLOT_BADGE_COLORS[state.playerSlotIndex % SLOT_BADGE_COLORS.size]
    val statusText =
        state.latencyMs?.let { stringResource(R.string.pad_latency_ms, it) }
            ?: stringResource(R.string.pad_connected)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .background(
                        slotColor,
                        RoundedCornerShape(Spacing.xs),
                    ).padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.pad_slot_badge, state.playerSlotIndex + 1),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
                if (state.lobby.racing) {
                    Text(
                        stringResource(R.string.pad_race_live),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            state.lastRumble?.let { rumble ->
                Text(
                    stringResource(R.string.pad_rumble, rumble.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        OutlinedButton(onClick = onLeave) { Text(stringResource(R.string.pad_leave)) }
    }
}

@Composable
private fun SteeringCluster(
    snapshot: KartDeckSnapshot,
    tiltEnabled: Boolean,
    tiltVisual: Float,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        KartSteeringSlider(
            externalValue = if (tiltEnabled) tiltVisual else null,
            onSteer = { snapshot.touchSteer = it },
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            DeckHoldButton(stringResource(R.string.pad_rear_view), 52.dp, {
                snapshot.buttons =
                    toggleBit(snapshot.buttons, ControllerButton.X.bit, it)
            }, Modifier.weight(1f))
            DeckHoldButton(stringResource(R.string.pad_back_throw), 52.dp, {
                snapshot.buttons =
                    toggleBit(snapshot.buttons, ControllerButton.Y.bit, it)
            }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ActionPedalCluster(
    snapshot: KartDeckSnapshot,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            DeckHoldButton(
                stringResource(R.string.pad_item),
                60.dp,
                {
                    snapshot.buttons =
                        toggleBit(snapshot.buttons, ControllerButton.A.bit, it)
                },
                Modifier.weight(
                    1f,
                ),
                MaterialTheme.colorScheme.tertiaryContainer,
                MaterialTheme.colorScheme.onTertiaryContainer,
            )
            DeckHoldButton(
                stringResource(R.string.pad_drift),
                60.dp,
                {
                    snapshot.buttons =
                        toggleBit(snapshot.buttons, ControllerButton.RIGHT_SHOULDER.bit, it)
                },
                Modifier.weight(
                    1f,
                ),
                MaterialTheme.colorScheme.secondaryContainer,
                MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            DeckHoldButton(
                stringResource(R.string.pad_brake),
                72.dp,
                { snapshot.brakeHeld = it },
                Modifier.weight(0.8f),
            )
            DeckHoldButton(
                stringResource(R.string.pad_gas),
                72.dp,
                {
                    snapshot.gasHeld = it
                },
                Modifier.weight(
                    1.2f,
                ),
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}
