package com.vayunmathur.keyboard.ui

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopContentMaxWidth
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
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.paneContentMargin
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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

    SetupScreenContent(
        enabled = enabled,
        selected = selected,
        settings = settings,
        clipboardCleared = clipboardCleared,
        displayedKeyHeight = draggingKeyHeight ?: settings.keyHeightScale,
        testText = testText,
        onTestTextChange = { testText = it },
        onEnableKeyboard = { ExternalIntents.launch(context, Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
        onChooseKeyboard = { imm?.showInputMethodPicker() },
        onKeyboardLanguages = {
            val intent =
                Intent(Settings.ACTION_INPUT_METHOD_SUBTYPE_SETTINGS)
                    .putExtra(Settings.EXTRA_INPUT_METHOD_ID, imeId)
            if (!ExternalIntents.launch(context, intent)) {
                ExternalIntents.launch(context, Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        },
        onToggle = { key, value ->
            if (key == keys.CLIPBOARD) clipboardCleared = false
            scope.launch { ds.setBoolean(key, value) }
        },
        onClearClipboard = {
            clipboardCleared = true
            scope.launch {
                val currentWipe = ds.getLongAwait(keys.CLIPS_WIPE) ?: 0L
                ds.setLong(keys.CLIPS_WIPE, currentWipe + 1)
            }
        },
        onKeyHeightChange = { draggingKeyHeight = it },
        onKeyHeightFinished = {
            val chosen = draggingKeyHeight ?: return@SetupScreenContent
            draggingKeyHeight = null
            scope.launch { ds.setDouble(keys.KEY_HEIGHT, chosen.toDouble()) }
        },
    )
}

@Composable
internal fun SetupScreenContent(
    enabled: Boolean,
    selected: Boolean,
    settings: KeyboardSettings,
    clipboardCleared: Boolean,
    displayedKeyHeight: Float,
    testText: String,
    onTestTextChange: (String) -> Unit,
    onEnableKeyboard: () -> Unit,
    onChooseKeyboard: () -> Unit,
    onKeyboardLanguages: () -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onClearClipboard: () -> Unit,
    onKeyHeightChange: (Float) -> Unit,
    onKeyHeightFinished: () -> Unit,
    initialScrollPx: Int = 0,
) {
    val keys = KeyboardSettings.Keys
    AppScaffold(
        title = stringResource(R.string.app_name),
        alignment = AppBarAlignment.Center,
    ) { pad ->
        Box(
            modifier = Modifier.fillMaxSize().padding(pad),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier =
                    Modifier
                        .widthIn(max = DesktopContentMaxWidth)
                        .fillMaxWidth()
                        .padding(horizontal = paneContentMargin())
                        .verticalScroll(rememberScrollState(initial = initialScrollPx)),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                SetupStatusCard(enabled = enabled, selected = selected)

                Button(
                    onClick = onEnableKeyboard,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.enable_keyboard)) }

                OutlinedButton(
                    onClick = onChooseKeyboard,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.choose_keyboard)) }

                OutlinedButton(
                    onClick = onKeyboardLanguages,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.keyboard_languages)) }

                HorizontalDivider()

                Text(
                    text = stringResource(R.string.settings),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() },
                )

                SettingSwitch(stringResource(R.string.setting_haptic_feedback), settings.haptic) {
                    onToggle(keys.HAPTIC, it)
                }
                SettingSwitch(stringResource(R.string.setting_key_sound), settings.sound) {
                    onToggle(keys.SOUND, it)
                }
                SettingSwitch(stringResource(R.string.setting_auto_capitalize), settings.autoCapitalize) {
                    onToggle(keys.AUTO_CAP, it)
                }
                SettingSwitch(stringResource(R.string.setting_double_space_period), settings.doubleSpacePeriod) {
                    onToggle(keys.DOUBLE_SPACE_PERIOD, it)
                }
                // The word list we ship is English, so say so rather than let these two look
                // broken while a Greek or Thai layout is active.
                val englishOnly = KeyboardLayouts.byId(settings.activeLayoutId)?.englishDictionary == false
                val englishNote =
                    if (englishOnly) stringResource(R.string.available_for_english_layouts_only) else null
                SettingSwitch(
                    stringResource(R.string.setting_show_suggestions),
                    settings.showSuggestions,
                    englishNote,
                ) { onToggle(keys.SHOW_SUGGESTIONS, it) }
                SettingSwitch(
                    stringResource(R.string.setting_auto_correct),
                    settings.autoCorrect,
                    englishNote,
                ) { onToggle(keys.AUTO_CORRECT, it) }
                SettingSwitch(stringResource(R.string.setting_number_row), settings.numberRow) {
                    onToggle(keys.NUMBER_ROW, it)
                }
                SettingSwitch(stringResource(R.string.setting_clipboard_history), settings.clipboardEnabled) {
                    onToggle(keys.CLIPBOARD, it)
                }
                if (settings.clipboardEnabled) {
                    SettingsRow(
                        title = stringResource(R.string.clear_clipboard_history),
                        onClick = onClearClipboard,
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

                val keyHeightPercent = "${(displayedKeyHeight * 100).roundToInt()}%"
                SettingsSliderRow(
                    title = stringResource(R.string.key_height),
                    value = displayedKeyHeight,
                    onValueChange = onKeyHeightChange,
                    valueRange = KeyboardSettings.MIN_KEY_HEIGHT_SCALE..KeyboardSettings.MAX_KEY_HEIGHT_SCALE,
                    valueLabel = keyHeightPercent,
                    valueFormatter = { "${(it * 100).roundToInt()}%" },
                    onValueChangeFinished = onKeyHeightFinished,
                )

                HorizontalDivider()

                OutlinedTextField(
                    value = testText,
                    onValueChange = onTestTextChange,
                    label = { Text(stringResource(R.string.try_the_keyboard_here)) },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 24.dp),
                )
            }
        }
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
