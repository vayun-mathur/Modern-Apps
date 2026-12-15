package com.vayunmathur.code.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.code.R
import com.vayunmathur.code.data.EditorPrefs
import com.vayunmathur.code.domain.syntax.EditorThemes
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ResetDefaultsRow
import com.vayunmathur.library.ui.SettingsDivider
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import kotlin.math.roundToInt

/** Stateless settings body, rendered directly by screenshot previews. */
@Composable
fun SettingsContent(
    values: SettingsValues,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
) {
    Column(modifier.verticalScroll(scrollState)) {
        SettingsSection(title = stringResource(R.string.appearance)) {
            SettingsRow(
                title = stringResource(R.string.theme),
                supportingText = themeLabel(values.themeMode),
                onClick = actions.onOpenTheme,
            )
            SettingsDivider()
            SettingsRow(
                title = stringResource(R.string.editor_theme),
                supportingText = editorThemeLabel(values.editorTheme),
                onClick = actions.onOpenEditorTheme,
            )
        }

        SettingsSection(title = stringResource(R.string.editor)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.font_size),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        "${values.fontSize}sp",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Slider(
                    value = values.fontSize.toFloat(),
                    onValueChange = { actions.onFontSize(it.roundToInt()) },
                    valueRange = MIN_FONT_SIZE.toFloat()..MAX_FONT_SIZE.toFloat(),
                    steps = MAX_FONT_SIZE - MIN_FONT_SIZE - 1,
                )
            }
            SettingsDivider()
            SettingsRow(
                title = stringResource(R.string.tab_width),
                supportingText = values.tabWidth.toString(),
                onClick = actions.onOpenTabWidth,
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.auto_indent),
                supportingText = stringResource(R.string.auto_indent_desc),
                checked = values.autoIndent,
                onCheckedChange = actions.onAutoIndent,
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.auto_close_brackets),
                supportingText = stringResource(R.string.auto_close_brackets_desc),
                checked = values.autoCloseBrackets,
                onCheckedChange = actions.onAutoCloseBrackets,
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.soft_wrap),
                supportingText = stringResource(R.string.soft_wrap_desc),
                checked = values.softWrap,
                onCheckedChange = { actions.onSoftWrap() },
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.auto_save),
                supportingText = stringResource(R.string.auto_save_desc),
                checked = values.autoSave,
                onCheckedChange = actions.onAutoSave,
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.trim_trailing_whitespace),
                supportingText = stringResource(R.string.trim_trailing_whitespace_desc),
                checked = values.trimTrailingOnSave,
                onCheckedChange = actions.onTrimTrailing,
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.final_newline),
                supportingText = stringResource(R.string.final_newline_desc),
                checked = values.finalNewlineOnSave,
                onCheckedChange = actions.onFinalNewline,
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.experimental_editor),
                supportingText = stringResource(R.string.experimental_editor_desc),
                checked = values.experimentalEditor,
                onCheckedChange = actions.onExperimental,
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.show_whitespace),
                supportingText = stringResource(R.string.show_whitespace_desc),
                checked = values.showWhitespace,
                onCheckedChange = actions.onShowWhitespace,
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.show_indent_guides),
                supportingText = stringResource(R.string.show_indent_guides_desc),
                checked = values.showIndentGuides,
                onCheckedChange = actions.onShowIndentGuides,
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.show_minimap),
                supportingText = stringResource(R.string.show_minimap_desc),
                checked = values.showMinimap,
                onCheckedChange = actions.onShowMinimap,
            )
        }

        SettingsSection(title = stringResource(R.string.user_snippets)) {
            SettingsRow(
                title = stringResource(R.string.manage_snippets),
                supportingText = values.snippetsCount.toString(),
                onClick = actions.onOpenSnippets,
            )
        }

        SettingsSection {
            ResetDefaultsRow(onReset = actions.onReset)
        }
    }
}

@Composable
private fun themeLabel(mode: String): String = when (mode) {
    EditorPrefs.THEME_LIGHT -> stringResource(R.string.theme_light)
    EditorPrefs.THEME_DARK -> stringResource(R.string.theme_dark)
    else -> stringResource(R.string.theme_system)
}

private fun editorThemeLabel(theme: String): String =
    EditorThemes.ALL.firstOrNull { it.first == theme }?.second ?: theme

private const val MIN_FONT_SIZE = 10
private const val MAX_FONT_SIZE = 24
