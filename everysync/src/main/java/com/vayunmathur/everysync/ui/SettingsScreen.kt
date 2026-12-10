package com.vayunmathur.everysync.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.everysync.R
import com.vayunmathur.everysync.Route
import com.vayunmathur.everysync.data.Settings
import com.vayunmathur.everysync.platform.EverySyncViewModel
import com.vayunmathur.everysync.platform.SettingsActions
import com.vayunmathur.everysync.platform.SettingsUiState
import com.vayunmathur.library.ui.SettingsPage
import com.vayunmathur.library.util.NavBackStack

/** Binds [EverySyncViewModel] and the back stack to the stateless [SettingsScreen]. */
@Composable
fun SettingsScreen(backStack: NavBackStack<Route>, viewModel: EverySyncViewModel) {
    val context = LocalContext.current
    val interval by viewModel.interval.collectAsStateWithLifecycle()
    val wifiOnly by viewModel.wifiOnly.collectAsStateWithLifecycle()
    // The conflict policy is a plain stored value rather than a flow, so the current
    // choice is held here and echoed back into the state on every change.
    var conflict by remember { mutableStateOf(Settings.conflictPolicy(context)) }
    val actions = remember(viewModel, backStack) {
        object : SettingsActions {
            override fun setInterval(minutes: Long) = viewModel.setInterval(minutes)

            override fun setWifiOnly(value: Boolean) = viewModel.setWifiOnly(value)

            override fun setConflictPolicy(policy: String) {
                conflict = policy
                viewModel.setConflictPolicy(policy)
            }

            override fun back() = backStack.pop()
        }
    }

    SettingsScreen(
        state = SettingsUiState(intervalMinutes = interval, wifiOnly = wifiOnly, conflictPolicy = conflict),
        actions = actions,
    )
}

/**
 * The settings screen, with no dependency on the ViewModel or the back stack so it can be
 * rendered from a `@Preview` — see `src/screenshotTest`, which is where the store listing
 * images come from.
 */
@Composable
fun SettingsScreen(state: SettingsUiState, actions: SettingsActions) {
    var intervalText by remember { mutableStateOf(state.intervalMinutes.toString()) }
    LaunchedEffect(state.intervalMinutes) {
        if (intervalText.toLongOrNull() != state.intervalMinutes) {
            intervalText = state.intervalMinutes.toString()
        }
    }
    val parsedInterval = intervalText.toLongOrNull()
    val intervalInvalid = parsedInterval == null || parsedInterval < Settings.MIN_INTERVAL_MINUTES
    val conflictLww = stringResource(R.string.conflict_lww)
    val conflictRemote = stringResource(R.string.conflict_remote)
    val conflictLocal = stringResource(R.string.conflict_local)

    SettingsPage(
        title = stringResource(R.string.settings_title),
        onNavigateBack = { actions.back() },
    ) {
        TextInput(
            title = stringResource(R.string.global_interval),
            description = if (intervalInvalid) stringResource(R.string.interval_min_hint) else null,
            value = intervalText,
            onValueChange = { raw ->
                val digits = raw.filter { c -> c.isDigit() }
                intervalText = digits
                val parsed = digits.toLongOrNull()
                if (parsed != null && parsed >= Settings.MIN_INTERVAL_MINUTES) {
                    actions.setInterval(parsed)
                }
            },
            keyboardType = KeyboardType.Number,
            isError = intervalInvalid,
        )
        Toggle(
            title = stringResource(R.string.wifi_only),
            checked = state.wifiOnly,
            onCheckedChange = { actions.setWifiOnly(it) },
        )
        Divider()
        RadioChoice(
            title = stringResource(R.string.conflict_policy),
            selected = state.conflictPolicy,
            options = listOf(Settings.CONFLICT_LWW, Settings.CONFLICT_REMOTE, Settings.CONFLICT_LOCAL),
            label = { policy ->
                when (policy) {
                    Settings.CONFLICT_REMOTE -> conflictRemote
                    Settings.CONFLICT_LOCAL -> conflictLocal
                    else -> conflictLww
                }
            },
            onSelect = { actions.setConflictPolicy(it) },
        )
    }
}
