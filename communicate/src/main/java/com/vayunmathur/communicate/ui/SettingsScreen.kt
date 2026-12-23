package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.domain.CallBlockingMode
import com.vayunmathur.library.ui.SettingsPage
import kotlinx.coroutines.launch

/**
 * The Communicate settings page: call blocking. Stateful shell over
 * [SettingsContent]: reads the [CommunicatePrefs] flows and performs the
 * writes, so the content renders identically from literal fixtures in
 * `src/screenshotTest`.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onAddBlockedNumber: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { CommunicatePrefs.get(context) }
    val scope = rememberCoroutineScope()
    val blockingMode by prefs.callBlockingModeFlow().collectAsState(initial = prefs.callBlockingMode())
    val blocked by prefs.blockedNumbersFlow().collectAsState(initial = prefs.blockedNumbers())

    SettingsContent(
        blockingMode = blockingMode,
        blockedNumbers = blocked.sorted(),
        onSelectBlockingMode = { scope.launch { prefs.setCallBlockingMode(it) } },
        onAddBlockedNumber = onAddBlockedNumber,
        onRemoveNumber = { scope.launch { prefs.removeBlockedNumber(it) } },
        onBack = onBack,
    )
}

/**
 * The settings form itself, stateless, built only from the shared settings
 * DSL (`SettingsPage` + its scope members), per the settings-page rules in
 * `library/ui/AGENTS.md`.
 */
@Composable
internal fun SettingsContent(
    blockingMode: CallBlockingMode,
    blockedNumbers: List<String>,
    onSelectBlockingMode: (CallBlockingMode) -> Unit,
    onAddBlockedNumber: () -> Unit,
    onRemoveNumber: (String) -> Unit,
    onBack: () -> Unit,
) {
    val offLabel = stringResource(R.string.call_blocking_off)
    val hiddenLabel = stringResource(R.string.block_hidden_numbers)
    val nonContactsLabel = stringResource(R.string.call_blocking_non_contacts)

    SettingsPage(
        title = stringResource(R.string.settings_title),
        onNavigateBack = onBack,
    ) {
        Section {
            Choice(
                title = stringResource(R.string.call_blocking_title),
                selected = blockingMode,
                options = CallBlockingMode.entries,
                label = { mode ->
                    when (mode) {
                        CallBlockingMode.OFF -> offLabel
                        CallBlockingMode.BLOCK_HIDDEN -> hiddenLabel
                        CallBlockingMode.BLOCK_NON_CONTACTS -> nonContactsLabel
                    }
                },
                onSelect = onSelectBlockingMode,
            )
        }
        Section(title = stringResource(R.string.blocked_numbers_title)) {
            if (blockedNumbers.isEmpty()) {
                Info(
                    title = stringResource(R.string.no_blocked_numbers),
                )
            } else {
                blockedNumbers.forEach { number ->
                    DestructiveAction(
                        title = number,
                        confirmMessage = stringResource(R.string.unblock_confirm),
                        confirmLabel = stringResource(R.string.unblock),
                        onConfirm = { onRemoveNumber(number) },
                    )
                }
            }
            Action(
                title = stringResource(R.string.add_blocked_number),
                onClick = onAddBlockedNumber,
            )
        }
    }
}
