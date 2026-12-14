package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.domain.CallBlockingSettings
import com.vayunmathur.library.ui.SettingsPage
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.launch

/**
 * The Communicate settings page: call blocking (issue #955). Stateful shell
 * over [SettingsContent]: reads the [CommunicatePrefs] flows and performs
 * the writes, so the content renders identically from literal fixtures in
 * `src/screenshotTest`.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { CommunicatePrefs.get(context) }
    val scope = rememberCoroutineScope()
    val blocking by prefs.callBlockingFlow().collectAsState(initial = CallBlockingSettings())
    val blocked by prefs.blockedNumbersFlow().collectAsState(initial = prefs.blockedNumbers())
    var newNumber by rememberSaveable { mutableStateOf("") }
    val invalidMessage = stringResource(R.string.invalid_phone_number)

    SettingsContent(
        blocking = blocking,
        blockedNumbers = blocked.sorted(),
        newNumber = newNumber,
        onNewNumberChange = { newNumber = it },
        onToggleHidden = { scope.launch { prefs.setBlockHiddenNumbers(it) } },
        onToggleUnsaved = { scope.launch { prefs.setBlockUnsavedNumbers(it) } },
        onAddNumber = {
            val input = newNumber
            scope.launch {
                val stored = prefs.addBlockedNumber(input)
                if (stored == null) {
                    AppMessages.show(invalidMessage)
                } else {
                    newNumber = ""
                    AppMessages.show(context.getString(R.string.block_number_added, stored))
                }
            }
        },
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
    blocking: CallBlockingSettings,
    blockedNumbers: List<String>,
    newNumber: String,
    onNewNumberChange: (String) -> Unit,
    onToggleHidden: (Boolean) -> Unit,
    onToggleUnsaved: (Boolean) -> Unit,
    onAddNumber: () -> Unit,
    onRemoveNumber: (String) -> Unit,
    onBack: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_title),
        onNavigateBack = onBack,
    ) {
        Section(title = stringResource(R.string.call_blocking_title)) {
            Toggle(
                title = stringResource(R.string.block_hidden_numbers),
                description = stringResource(R.string.block_hidden_numbers_hint),
                checked = blocking.blockHiddenNumbers,
                onCheckedChange = onToggleHidden,
            )
            Toggle(
                title = stringResource(R.string.block_unsaved_numbers),
                description = stringResource(R.string.block_unsaved_numbers_hint),
                checked = blocking.blockUnsavedNumbers,
                onCheckedChange = onToggleUnsaved,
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
            TextInput(
                title = stringResource(R.string.phone_number),
                value = newNumber,
                onValueChange = onNewNumberChange,
                keyboardType = KeyboardType.Phone,
            )
            Action(
                title = stringResource(R.string.block_number),
                onClick = onAddNumber,
            )
        }
    }
}
