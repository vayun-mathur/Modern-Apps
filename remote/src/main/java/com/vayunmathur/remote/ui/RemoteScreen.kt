package com.vayunmathur.remote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FilledTonalIconButton
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconPower
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberHaptics
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.ConnectionStatus
import com.vayunmathur.remote.domain.InputMode
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.TvKeyCode
import com.vayunmathur.remote.platform.RemoteScreenUiState

/** Minimalist phone Google TV remote screen with all controls one tap away. */
@Composable
fun RemoteScreen(
    state: RemoteScreenUiState,
    onNavigateBack: () -> Unit,
    onReconnect: () -> Unit,
    onRepair: () -> Unit,
    onSendKey: (Int, RemoteProtocol.KeyDirection) -> Unit,
    onSelectInputMode: (InputMode) -> Unit,
    onToggleHardwareVolume: () -> Unit,
    onOpenKeyboard: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenForget: () -> Unit,
) {
    val tv = state.tv
    val haptics = rememberHaptics()
    val powerA11y = stringResource(R.string.control_power)
    val forgetA11y = stringResource(R.string.a11y_forget_tv)
    val connected = state.session.status == ConnectionStatus.CONNECTED
    val connecting =
        state.session.status == ConnectionStatus.CONNECTING ||
            state.session.status == ConnectionStatus.RECONNECTING

    AppScaffold(
        title = tv?.name ?: stringResource(R.string.remote_tv_not_found),
        onNavigateBack = onNavigateBack,
        actions = {
            if (tv != null) {
                IconButton(
                    onClick = {
                        haptics.keyPress()
                        onSendKey(TvKeyCode.POWER, RemoteProtocol.KeyDirection.SHORT)
                    },
                    enabled = connected,
                    modifier = Modifier.semantics { contentDescription = powerA11y },
                ) {
                    IconPower()
                }
                IconButton(
                    onClick = onOpenForget,
                    modifier = Modifier.semantics { contentDescription = forgetA11y },
                ) {
                    IconDelete()
                }
            }
        },
        isRefreshing = connecting,
        refreshEnabled = false,
    ) { padding ->
        if (tv == null) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(Spacing.xl),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.remote_tv_not_found),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            return@AppScaffold
        }

        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.xl, vertical = Spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            RemoteStatusCard(
                state = state,
                onReconnect = onReconnect,
                onRepair = onRepair,
            )
            NavigationPadSection(
                enabled = connected,
                inputMode = state.inputMode,
                onSelectInputMode = onSelectInputMode,
                onSendKey = onSendKey,
            )
            MediaControlsSection(
                enabled = connected,
                keyboardHighlighted = state.session.ime.keyboardRequested,
                onKey = onSendKey,
                onOpenKeyboard = onOpenKeyboard,
                onOpenApps = onOpenApps,
            )
            RemoteActionBar(
                enabled = connected,
                hardwareVolumeKeys = state.hardwareVolumeKeys,
                onSendKey = onSendKey,
                onToggleHardwareVolume = onToggleHardwareVolume,
            )
        }
    }
}

@Composable
private fun NavigationPadSection(
    enabled: Boolean,
    inputMode: InputMode,
    onSelectInputMode: (InputMode) -> Unit,
    onSendKey: (Int, RemoteProtocol.KeyDirection) -> Unit,
) {
    val haptics = rememberHaptics()
    val backA11y = stringResource(R.string.control_back)
    val homeA11y = stringResource(R.string.control_home)
    val searchA11y = stringResource(R.string.control_search)

    fun fire(code: Int) {
        haptics.keyPress()
        onSendKey(code, RemoteProtocol.KeyDirection.SHORT)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = inputMode == InputMode.DPAD,
                onClick = { onSelectInputMode(InputMode.DPAD) },
                label = { Text(stringResource(R.string.mode_dpad)) },
            )
            FilterChip(
                selected = inputMode == InputMode.TOUCHPAD,
                onClick = { onSelectInputMode(InputMode.TOUCHPAD) },
                label = { Text(stringResource(R.string.mode_touchpad)) },
            )
        }

        if (inputMode == InputMode.DPAD) {
            DpadControl(enabled = enabled, onKey = onSendKey)
        } else {
            TouchpadControl(enabled = enabled, onKey = onSendKey)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalIconButton(
                onClick = { fire(TvKeyCode.BACK) },
                enabled = enabled,
                modifier = Modifier.size(56.dp).semantics { contentDescription = backA11y },
            ) {
                IconBack()
            }
            FilledTonalIconButton(
                onClick = { fire(TvKeyCode.HOME) },
                enabled = enabled,
                modifier = Modifier.size(56.dp).semantics { contentDescription = homeA11y },
            ) {
                IconHome()
            }
            FilledTonalIconButton(
                onClick = { fire(TvKeyCode.SEARCH) },
                enabled = enabled,
                modifier = Modifier.size(56.dp).semantics { contentDescription = searchA11y },
            ) {
                IconSearch()
            }
        }
    }
}
