package com.vayunmathur.games.hub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.domain.KnownGames
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.sdk.controller.ClientState
import com.vayunmathur.sdk.controller.ControllerClient
import com.vayunmathur.sdk.controller.ControllerContract
import com.vayunmathur.sdk.controller.ControllerDiscovery
import com.vayunmathur.sdk.controller.ControllerHostInfo
import com.vayunmathur.sdk.controller.ControllerPairCode
import com.vayunmathur.sdk.controller.LobbyState
import com.vayunmathur.sdk.controller.RumbleFeedback

/**
 * Everything the pad screen needs, owned by the hosting app.
 *
 * Lives here (not in `:sdk:controller`) so the SDK stays a headless
 * contract: SDK consumers gain no `:library:ui` dependency — and no
 * permissions — from it (#884).
 *
 * The hosting app constructs a [ControllerDiscovery] and a [ControllerClient],
 * collects their flows into this, and wires the callbacks back to them:
 * `onConnect` → `client.connect(host)`, `onProveCode` → `client.proveCode(code)`,
 * `onJoin` → `client.join(name)`, `onInput` → `client.sendInput(...)`, `onLeave` → `client.leave()`,
 * `onRescan` → re-collect `discovery.discover()`. Rumble arrives via `client.onRumble` and is
 * copied into [lastRumble] for display. Kart itself hosts no phone UI.
 */
data class ControllerPadState(
    val clientState: ClientState = ClientState.IDLE,
    val hosts: List<ControllerHostInfo> = emptyList(),
    val localNetworkBlocked: Boolean = false,
    val lobby: LobbyState = LobbyState(),
    val lastRumble: RumbleFeedback? = null,
    val localPlayerId: String = "",
    val defaultPlayerName: String? = null,
    val latencyMs: Int? = null,
) {
    /** 0-based player slot (`0..3`) in [lobby], or 0 when not yet listed. */
    val playerSlotIndex: Int
        get() = lobby.slots.indexOfFirst { it.playerId == localPlayerId }.takeIf { it >= 0 } ?: 0
}

/**
 * The reusable phone-as-controller screen: find a game, take a seat, drive.
 *
 * Open LAN games (Kart) pair on connect, so tapping one goes straight to
 * the name pane; hosts that still pair with a code show the PIN pane first.
 *
 * The left stick steers and throttles on the same axis slots the TV's `GameInputLoop` reads; the
 * curve matches the voxels `Joystick` feel (0.15 deadzone, then `0.2a + 0.8a³`), so a phone stick
 * and a TV gamepad with the same deflection drive the same line. Input emits at
 * [ControllerContract.INPUT_HZ] from a ticker coroutine — off-composition, so a 30 Hz sample rate
 * never recomposes — and each emit carries the client's next sequence number.
 */
@Composable
fun ControllerPad(
    state: ControllerPadState,
    onConnect: (ControllerHostInfo) -> Unit,
    onProveCode: (String) -> Unit,
    onJoin: (String) -> Unit,
    onInput: (buttons: Long, axes: List<Float>, hatX: Int, hatY: Int) -> Unit,
    onLeave: () -> Unit,
    onRescan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSeated = state.clientState == ClientState.JOINED
    if (isSeated) {
        Column(
            modifier = modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            if (state.lobby.gameId == "kart") {
                KartControllerDeck(state, onInput, onLeave)
            } else {
                PadPane(state, onInput, onLeave)
            }
        }
    } else {
        DesktopMaxWidthContainer(modifier = modifier) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                when (state.clientState) {
                    ClientState.IDLE, ClientState.CONNECTING, ClientState.FAILED ->
                        DiscoveryPane(state, onConnect, onRescan)
                    ClientState.AWAITING_CODE -> PinPane(onProveCode)
                    ClientState.PAIRED -> NamePane(state, onJoin)
                    ClientState.JOINED -> Unit
                }
            }
        }
    }
}

@Composable
private fun DiscoveryPane(
    state: ControllerPadState,
    onConnect: (ControllerHostInfo) -> Unit,
    onRescan: () -> Unit,
) {
    if (state.clientState == ClientState.FAILED) {
        Text(
            stringResource(R.string.pad_connect_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    if (state.localNetworkBlocked) {
        Text(
            stringResource(R.string.pad_local_network_blocked),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    if (state.hosts.isEmpty() && !state.localNetworkBlocked) {
        Text(
            stringResource(R.string.pad_looking),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    state.hosts.forEach { host ->
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    host.friendlyName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (host.gameId.isNotEmpty()) {
                    Text(
                        stringResource(R.string.pad_hosting, KnownGames.displayName(host.gameId)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (host.capacity > 0) {
                    Text(
                        stringResource(
                            R.string.pad_lobby_count,
                            host.playerCount,
                            host.capacity,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (host.track.isNotEmpty()) {
                    Text(
                        host.track,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // A full open game stays visible so the list explains itself, but
            // it cannot be tapped into a refusal.
            Button(
                onClick = { onConnect(host) },
                enabled = !host.isFull,
            ) {
                Text(
                    stringResource(
                        if (host.isFull) R.string.pad_full else R.string.pad_connect,
                    ),
                )
            }
        }
    }
    OutlinedButton(onClick = onRescan, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.pad_rescan))
    }
}

@Composable
private fun PinPane(onProveCode: (String) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    val submit = { if (ControllerPairCode.isWellFormed(code)) onProveCode(code) }
    Text(
        pluralStringResource(R.plurals.pad_pin_prompt, ControllerPairCode.DIGITS, ControllerPairCode.DIGITS),
        style = MaterialTheme.typography.bodyMedium,
    )
    OutlinedTextField(
        value = code,
        onValueChange = { next -> code = next.filter { it in '0'..'9' }.take(ControllerPairCode.DIGITS) },
        label = { Text(stringResource(R.string.pad_code_label)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Done,
            ),
        keyboardActions = KeyboardActions(onDone = { submit() }),
    )
    Button(
        onClick = submit,
        enabled = ControllerPairCode.isWellFormed(code),
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.pad_pair)) }
}

@Composable
private fun NamePane(
    state: ControllerPadState,
    onJoin: (String) -> Unit,
) {
    val defaultName = stringResource(R.string.player)
    val initialName = state.defaultPlayerName?.takeIf { it.isNotBlank() } ?: defaultName
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    val seats = state.lobby.slots.size
    val submit = { onJoin(name.trim().ifBlank { defaultName }) }
    Text(
        pluralStringResource(R.plurals.pad_paired_seats_taken, seats, seats),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(24) },
        label = { Text(stringResource(R.string.display_name)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.PersonName,
                imeAction = ImeAction.Done,
            ),
        keyboardActions = KeyboardActions(onDone = { submit() }),
    )
    Button(
        onClick = submit,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.pad_join)) }
}
