package com.vayunmathur.library.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.rageshake.RageShakeTrigger

/**
 * The one host every settings screen is built on, and the strict DSL its
 * body is written in.
 *
 * A settings page is:
 *
 * ```
 * SettingsPage(
 *     title = "Settings",
 *     onNavigateBack = { backStack.pop() },
 *     importExport = true,
 *     ds = settingsDataStore,
 * ) {
 *     Section("General") {
 *         Toggle("Title", "this is the description", binding)
 *     }
 * }
 * ```
 *
 * Inside the body only [SettingsScope] members may render UI: [Toggle],
 * [Slider], [Choice], [MultiChoice], [RadioChoice], [TextInput],
 * [Stepper], [ColorChoice], [Action], [DestructiveAction], [Info],
 * [Section] and [Footer]. Raw rows, fields, buttons, dividers and
 * spacers do not belong in a settings page (see `library/ui/AGENTS.md`);
 * every member formats its title, description, padding and trailing
 * control identically because each delegates to the one row family in
 * `SettingsComponents.kt` / `SettingsSliderRow.kt` / `FormComponents.kt`.
 *
 * Persistence is the caller's: each control takes either an explicit
 * value + change callback or a [SettingsBinding] built from the app's
 * `<App>Prefs` flows and setters. This file opens no DataStore.
 *
 * [importExport] with a [ds] whose [SettingsDataStore.backupFormat] is
 * non-null appends a backup section rendered by [BackupButtons], wired
 * to that format (export/import, password prompt and restart-on-import
 * included). With no format the section is absent, never a dead row.
 */
@Composable
fun SettingsPage(
    title: String,
    modifier: Modifier = Modifier,
    onNavigateBack: (() -> Unit)? = null,
    importExport: Boolean = false,
    ds: SettingsDataStore? = null,
    content: @Composable SettingsScope.() -> Unit,
) {
    AppScaffold(title = title, modifier = modifier, onNavigateBack = onNavigateBack) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                SettingsScope().content()
                if (importExport) {
                    val format = ds?.backupFormat
                    if (format != null) {
                        SettingsSection(title = stringResource(R.string.settings_backup)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.settings_backup_description),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                BackupButtons(format = format)
                            }
                        }
                    }
                }
                SettingsSection(title = stringResource(R.string.settings_support)) {
                    SettingsRow(
                        title = stringResource(R.string.settings_report_problem),
                        onClick = { RageShakeTrigger.request() },
                        trailingContent = { IconChevronRight() },
                    )
                }
            }
        }
    }
}

/**
 * Receiver scope of [SettingsPage]: the strict settings vocabulary.
 *
 * Every member takes `title` first and an optional `description` second,
 * matching the sketch (`Toggle("Title", "this is the description")`), so
 * a page reads as a list of labelled controls and nothing else. Members
 * are the only UI a settings page may compose.
 */
class SettingsScope {
    /** A titled group of controls; [description] renders as its footer line. */
    @Composable
    fun Section(
        title: String? = null,
        description: String? = null,
        content: @Composable SettingsScope.() -> Unit,
    ) {
        SettingsSection(title = title) {
            if (description != null) Footer(description)
            this@SettingsScope.content()
        }
    }

    /** Explanatory text under a section heading. */
    @Composable
    fun Footer(text: String) {
        SettingsFooter(
            text = text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }

    /** Inset divider between two controls in one section. */
    @Composable
    fun Divider() {
        SettingsDivider()
    }

    /** A switch control: the whole row toggles. */
    @Composable
    fun Toggle(
        title: String,
        description: String? = null,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
        enabled: Boolean = true,
    ) {
        SettingsSwitchRow(
            title = title,
            supportingText = description,
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }

    /** A switch control bound through [binding]. */
    @Composable
    fun Toggle(
        title: String,
        description: String? = null,
        binding: SettingsBinding<Boolean>,
        enabled: Boolean = true,
    ) {
        Toggle(title, description, binding.value, binding.onValueChange, enabled)
    }

    /** A continuous-value slider with its current value at the end of the title line. */
    @Composable
    fun Slider(
        title: String,
        description: String? = null,
        value: Float,
        onValueChange: (Float) -> Unit,
        valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
        steps: Int = 0,
        enabled: Boolean = true,
        valueLabel: String? = null,
        valueFormatter: ((Float) -> String)? = null,
        onValueChangeFinished: (() -> Unit)? = null,
    ) {
        SettingsSliderRow(
            title = title,
            supportingText = description,
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            valueLabel = valueLabel,
            valueFormatter = valueFormatter,
            onValueChangeFinished = onValueChangeFinished,
        )
    }

    /** A slider bound through [binding]. */
    @Composable
    fun Slider(
        title: String,
        description: String? = null,
        binding: SettingsBinding<Float>,
        valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
        steps: Int = 0,
        enabled: Boolean = true,
        valueLabel: String? = null,
        valueFormatter: ((Float) -> String)? = null,
    ) {
        Slider(
            title = title,
            description = description,
            value = binding.value,
            onValueChange = binding.onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            valueLabel = valueLabel,
            valueFormatter = valueFormatter,
        )
    }

    /** A single-choice picker: current value as the row's second line, menu on tap. */
    @Composable
    fun <T> Choice(
        title: String,
        description: String? = null,
        selected: T,
        options: List<T>,
        label: (T) -> String,
        onSelect: (T) -> Unit,
        enabled: Boolean = true,
    ) {
        SettingsSelectRow(
            title = title,
            supportingText = description,
            selected = selected,
            options = options,
            label = label,
            onSelect = onSelect,
            enabled = enabled,
        )
    }

    /** A single-choice picker bound through [binding]. */
    @Composable
    fun <T> Choice(
        title: String,
        description: String? = null,
        binding: SettingsBinding<T>,
        options: List<T>,
        label: (T) -> String,
        enabled: Boolean = true,
    ) {
        Choice(
            title = title,
            description = description,
            selected = binding.value,
            options = options,
            label = label,
            onSelect = binding.onValueChange,
            enabled = enabled,
        )
    }

    /** A single-choice list rendered inline, one radio row per option. */
    @Composable
    fun <T> RadioChoice(
        title: String,
        description: String? = null,
        selected: T,
        options: List<T>,
        label: (T) -> String,
        onSelect: (T) -> Unit,
        optionDescription: ((T) -> String?)? = null,
        enabled: Boolean = true,
    ) {
        Section(title = title, description = description) {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                options.forEach { option ->
                    SettingsRadioRow(
                        label = label(option),
                        supportingText = optionDescription?.invoke(option),
                        selected = option == selected,
                        onSelect = { onSelect(option) },
                        enabled = enabled,
                    )
                }
            }
        }
    }

    /**
     * A multi-choice picker: the menu toggles options in place and the
     * new selection is applied once, when the menu closes (one write,
     * not one per toggle). An emptied selection is discarded.
     */
    @Composable
    fun <T> MultiChoice(
        title: String,
        description: String? = null,
        selected: List<T>,
        options: List<T>,
        label: (T) -> String,
        onApply: (List<T>) -> Unit,
        enabled: Boolean = true,
    ) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        var stagedIndices by rememberSaveable { mutableStateOf(emptyList<Int>()) }
        val staged = stagedIndices.mapNotNull { options.getOrNull(it) }.toSet()
        Box {
            SettingsRow(
                title = title,
                supportingText = description
                    ?: selected.joinToString(", ") { label(it) }.ifEmpty { null },
                enabled = enabled,
                onClick = {
                    val selSet = selected.toSet()
                    stagedIndices = options.indices.filter { options[it] in selSet }
                    expanded = true
                },
                trailingContent = { IconArrowDropDown() },
            )
            DropdownMenu(expanded = expanded, onDismissRequest = {
                expanded = false
                if (staged.isNotEmpty() && staged != selected.toSet()) {
                    onApply(options.filter { it in staged })
                }
            }) {
                options.forEachIndexed { index, option ->
                    CheckableDropdownMenuItem(
                        checked = index in stagedIndices,
                        onCheckedChange = { checked ->
                            stagedIndices = if (checked) (stagedIndices + index).distinct() else stagedIndices - index
                        },
                        text = { Text(label(option)) },
                        checkedLeadingIcon = { IconCheck() },
                    )
                }
            }
        }
    }

    /** A free-text field: [title] is the field label, [description] its supporting line. */
    @Composable
    fun TextInput(
        title: String,
        description: String? = null,
        value: String,
        onValueChange: (String) -> Unit,
        enabled: Boolean = true,
        singleLine: Boolean = true,
        keyboardType: KeyboardType = KeyboardType.Text,
        placeholder: String? = null,
        isError: Boolean = false,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            LabeledTextField(
                value = value,
                onValueChange = onValueChange,
                label = title,
                enabled = enabled,
                singleLine = singleLine,
                keyboardType = keyboardType,
                placeholder = placeholder,
                isError = isError,
                supportingText = description,
            )
        }
    }

    /** A free-text field bound through [binding]. */
    @Composable
    fun TextInput(
        title: String,
        description: String? = null,
        binding: SettingsBinding<String>,
        enabled: Boolean = true,
        singleLine: Boolean = true,
        keyboardType: KeyboardType = KeyboardType.Text,
        placeholder: String? = null,
        isError: Boolean = false,
    ) {
        TextInput(
            title = title,
            description = description,
            value = binding.value,
            onValueChange = binding.onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            keyboardType = keyboardType,
            placeholder = placeholder,
            isError = isError,
        )
    }

    /** An integer stepper: minus/value/plus on the row's trailing side. */
    @Composable
    fun Stepper(
        title: String,
        description: String? = null,
        value: Int,
        onValueChange: (Int) -> Unit,
        range: IntRange = Int.MIN_VALUE..Int.MAX_VALUE,
        step: Int = 1,
        enabled: Boolean = true,
        format: (Int) -> String = { it.toString() },
    ) {
        SettingsRow(
            title = title,
            supportingText = description,
            enabled = enabled,
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onValueChange((value - step).coerceIn(range)) },
                        enabled = enabled && value > range.first,
                    ) { IconRemove() }
                    Text(format(value))
                    IconButton(
                        onClick = { onValueChange((value + step).coerceIn(range)) },
                        enabled = enabled && value < range.last,
                    ) { IconAdd() }
                }
            },
        )
    }

    /** A colour choice: one swatch per option, the selected one ringed. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun ColorChoice(
        title: String,
        description: String? = null,
        selected: Color,
        options: List<Color>,
        onSelect: (Color) -> Unit,
        enabled: Boolean = true,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                options.forEachIndexed { index, color ->
                    val optionDesc = stringResource(R.string.color_choice_option_description, title, index + 1)
                    val ring = if (color == selected) {
                        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    } else {
                        Modifier
                    }
                    Box(
                        modifier =
                            Modifier
                                .size(48.dp)
                                .selectable(
                                    selected = color == selected,
                                    enabled = enabled,
                                    role = Role.RadioButton,
                                    onClick = { onSelect(color) },
                                ).semantics { contentDescription = optionDesc },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .then(ring)
                                .clip(CircleShape)
                                .background(color),
                        )
                    }
                }
            }
        }
    }

    /** A navigation/action row: tap fires [onClick]; a chevron marks it as leading somewhere. */
    @Composable
    fun Action(
        title: String,
        description: String? = null,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ) {
        SettingsRow(
            title = title,
            supportingText = description,
            enabled = enabled,
            onClick = onClick,
            trailingContent = { IconChevronRight() },
        )
    }

    /** A destructive action row: tap asks for confirmation before [onConfirm]. */
    @Composable
    fun DestructiveAction(
        title: String,
        description: String? = null,
        confirmMessage: String? = null,
        confirmLabel: String = title,
        enabled: Boolean = true,
        onConfirm: () -> Unit,
    ) {
        var showConfirm by rememberSaveable { mutableStateOf(false) }
        SettingsRow(
            title = title,
            supportingText = description,
            enabled = enabled,
            onClick = { showConfirm = true },
        )
        if (showConfirm) {
            ConfirmDialog(
                title = title,
                message = confirmMessage,
                confirmLabel = confirmLabel,
                dismissLabel = stringResource(R.string.cancel),
                destructive = true,
                onConfirm = onConfirm,
                onDismiss = { showConfirm = false },
            )
        }
    }

    /** A display-only status/info row: a value, never a control. */
    @Composable
    fun Info(
        title: String,
        description: String? = null,
        value: String? = null,
    ) {
        SettingsRow(
            title = title,
            supportingText = value ?: description,
        )
    }
}
