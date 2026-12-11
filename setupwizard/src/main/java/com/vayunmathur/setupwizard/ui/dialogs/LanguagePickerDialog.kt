package com.vayunmathur.setupwizard.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.setupwizard.R
import java.util.Locale

private val DIALOG_LIST_MAX_HEIGHT = 400.dp
private val DIALOG_LIST_COMPACT_MAX_HEIGHT = 240.dp
private val MIN_TOUCH_TARGET = 48.dp

/**
 * The system language picker.
 *
 * Every entry is written in its own language, which is the only way the list is usable to
 * someone who cannot read the one the device is currently in.
 *
 * [languages] is a function rather than a list because enumerating the framework's asset
 * locales is not free and this dialog is opened rarely; it is called once when the dialog
 * appears.
 */
@Composable
fun LanguagePickerDialog(
    languages: () -> List<Locale>,
    onSelected: (Locale) -> Unit,
    onDismiss: () -> Unit,
    selectedLocale: Locale? = null,
) {
    val locales = remember { languages() }
    val selectedTag = selectedLocale?.toLanguageTag()
    val maxListHeight =
        if (isCompactHeight()) {
            DIALOG_LIST_COMPACT_MAX_HEIGHT
        } else {
            DIALOG_LIST_MAX_HEIGHT
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.choose_your_language),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxListHeight)
                        .selectableGroup(),
            ) {
                items(locales, key = { it.toLanguageTag() }) { locale ->
                    val isSelected = selectedTag != null && locale.toLanguageTag() == selectedTag
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = MIN_TOUCH_TARGET)
                                .selectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = { onSelected(locale) },
                                ).padding(vertical = Spacing.sm, horizontal = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Text(
                            text = locale.getDisplayName(locale),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        if (isSelected) {
                            IconCheck(
                                modifier = Modifier.clearAndSetSemantics {},
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
