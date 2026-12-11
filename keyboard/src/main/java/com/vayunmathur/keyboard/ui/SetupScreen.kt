package com.vayunmathur.keyboard.ui

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.keyboard.R
import com.vayunmathur.keyboard.data.KeyboardPrefs
import com.vayunmathur.keyboard.data.KeyboardSettings
import com.vayunmathur.keyboard.domain.KeyboardLayouts
import com.vayunmathur.keyboard.platform.ime.KeyboardService
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSliderRow
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.vayunmathur.library.ui.R as UiR

/**
 * Setup flow + live settings. Shows whether the IME is enabled/selected, offers the two
 * system shortcuts to do so, exposes every preference (persisted via [KeyboardPrefs], read
 * live by the service), and provides a field to try the keyboard immediately.
 */
@Composable
fun SetupScreen() {
    val context = LocalContext.current
    val ds = remember { KeyboardPrefs.openDataStore(context) }
    val scope = rememberCoroutineScope()
    val imm = remember { context.getSystemService(InputMethodManager::class.java) }

    fun isEnabled(): Boolean = imm?.enabledInputMethodList?.any { it.packageName == context.packageName } == true

    fun isSelected(): Boolean {
        val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        return id != null && id.contains(context.packageName)
    }

    val keys = KeyboardSettings.Keys
    val initialSettings = remember(ds) { KeyboardSettings.load(ds) }
    val settingsFlow = remember(ds) { KeyboardPrefs.settingsFlow(ds) }
    val settings by settingsFlow.collectAsState(initial = initialSettings)

    var enabled by remember { mutableStateOf(isEnabled()) }
    var selected by remember { mutableStateOf(isSelected()) }
    var clipboardCleared by rememberSaveable { mutableStateOf(false) }
    var draggingKeyHeight by remember { mutableStateOf<Float?>(null) }

    // Re-check status whenever we return from the system IME settings / picker.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    enabled = isEnabled()
                    selected = isSelected()
                    clipboardCleared = false
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // This IME's framework id, for deep-linking to its own language/subtype settings.
    val imeId =
        remember {
            imm?.enabledInputMethodList?.firstOrNull { it.packageName == context.packageName }?.id
                ?: ComponentName(context, KeyboardService::class.java).flattenToString()
        }

    var testText by rememberSaveable { mutableStateOf("") }

    DetailScaffold(
        title = stringResource(R.string.app_name),
        alignment = AppBarAlignment.Center,
    ) {
        StatusCard(enabled = enabled, selected = selected)

        Button(
            onClick = { ExternalIntents.launch(context, Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.enable_keyboard)) }

        OutlinedButton(
            onClick = { imm?.showInputMethodPicker() },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.choose_keyboard)) }

        OutlinedButton(
            onClick = {
                val intent =
                    Intent(Settings.ACTION_INPUT_METHOD_SUBTYPE_SETTINGS)
                        .putExtra(Settings.EXTRA_INPUT_METHOD_ID, imeId)
                if (!ExternalIntents.launch(context, intent)) {
                    ExternalIntents.launch(context, Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.keyboard_languages)) }

        HorizontalDivider()

        Text(
            text = stringResource(UiR.string.settings),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )

        SettingSwitch(stringResource(R.string.setting_haptic_feedback), settings.haptic) {
            scope.launch { ds.setBoolean(keys.HAPTIC, it) }
        }
        SettingSwitch(stringResource(R.string.setting_key_sound), settings.sound) {
            scope.launch { ds.setBoolean(keys.SOUND, it) }
        }
        SettingSwitch(stringResource(R.string.setting_auto_capitalize), settings.autoCapitalize) {
            scope.launch { ds.setBoolean(keys.AUTO_CAP, it) }
        }
        SettingSwitch(stringResource(R.string.setting_double_space_period), settings.doubleSpacePeriod) {
            scope.launch { ds.setBoolean(keys.DOUBLE_SPACE_PERIOD, it) }
        }
        // The word list we ship is English, so say so rather than let these two look
        // broken while a Greek or Thai layout is active.
        val englishOnly = KeyboardLayouts.byId(settings.activeLayoutId)?.englishDictionary == false
        val englishNote =
            if (englishOnly) stringResource(R.string.available_for_english_layouts_only) else null
        SettingSwitch(stringResource(R.string.setting_show_suggestions), settings.showSuggestions, englishNote) {
            scope.launch { ds.setBoolean(keys.SHOW_SUGGESTIONS, it) }
        }
        SettingSwitch(stringResource(R.string.setting_auto_correct), settings.autoCorrect, englishNote) {
            scope.launch { ds.setBoolean(keys.AUTO_CORRECT, it) }
        }
        SettingSwitch(stringResource(R.string.setting_number_row), settings.numberRow) {
            scope.launch { ds.setBoolean(keys.NUMBER_ROW, it) }
        }
        SettingSwitch(
            stringResource(R.string.setting_clipboard_history),
            settings.clipboardEnabled,
        ) {
            clipboardCleared = false
            scope.launch { ds.setBoolean(keys.CLIPBOARD, it) }
        }
        if (settings.clipboardEnabled) {
            // Bumping the wipe counter is the signal the running IME watches for; it
            // wipes its in-memory history (including the sensitive clips that never
            // reached disk) rather than letting this write be overwritten. A counter
            // rather than a blanked clips string, so the startup migration clearing
            // the legacy key cannot be mistaken for a wipe request.
            SettingsRow(
                title = stringResource(R.string.clear_clipboard_history),
                onClick = {
                    clipboardCleared = true
                    scope.launch {
                        val currentWipe = ds.getLongAwait(keys.CLIPS_WIPE) ?: 0L
                        ds.setLong(keys.CLIPS_WIPE, currentWipe + 1)
                    }
                },
                leadingContent = { IconDelete() },
                trailingContent =
                    if (clipboardCleared) {
                        {
                            Text(
                                text = stringResource(R.string.clipboard_history_cleared),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    } else {
                        null
                    },
            )
        }

        val displayedKeyHeight = draggingKeyHeight ?: settings.keyHeightScale
        val keyHeightPercent = "${(displayedKeyHeight * 100).roundToInt()}%"
        SettingsSliderRow(
            title = stringResource(R.string.key_height),
            value = displayedKeyHeight,
            onValueChange = { draggingKeyHeight = it },
            valueRange = KeyboardSettings.MIN_KEY_HEIGHT_SCALE..KeyboardSettings.MAX_KEY_HEIGHT_SCALE,
            valueLabel = keyHeightPercent,
            valueFormatter = { "${(it * 100).roundToInt()}%" },
            onValueChangeFinished = {
                val chosen = draggingKeyHeight ?: return@SettingsSliderRow
                draggingKeyHeight = null
                scope.launch { ds.setDouble(keys.KEY_HEIGHT, chosen.toDouble()) }
            },
        )

        HorizontalDivider()

        OutlinedTextField(
            value = testText,
            onValueChange = { testText = it },
            label = { Text(stringResource(R.string.try_the_keyboard_here)) },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
        )
    }
}

@Composable
private fun StatusCard(
    enabled: Boolean,
    selected: Boolean,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusRow(stringResource(R.string.status_enabled), enabled)
            StatusRow(stringResource(R.string.status_selected), selected)
        }
    }
}

@Composable
private fun StatusRow(
    label: String,
    ok: Boolean,
) {
    val statusText = stringResource(if (ok) R.string.status_active else R.string.status_inactive)
    Row(
        modifier =
            Modifier.semantics(mergeDescendants = true) {
                stateDescription = statusText
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.clearAndSetSemantics {}) {
            if (ok) {
                IconCheck(tint = MaterialTheme.colorScheme.primary)
            } else {
                IconClose(tint = MaterialTheme.colorScheme.error)
            }
        }
        Text(
            label,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    checked: Boolean,
    supportingText: String? = null,
    onChange: (Boolean) -> Unit,
) {
    SettingsSwitchRow(
        title = title,
        checked = checked,
        onCheckedChange = onChange,
        supportingText = supportingText,
    )
}
