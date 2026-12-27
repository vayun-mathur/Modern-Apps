package com.vayunmathur.books.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.ComicReadingMode
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Dialog for choosing the CBZ comic reading mode (LTR pages, RTL manga, or vertical webtoon). */
@Composable
fun CbzSettingsDialog(
    selectedMode: ComicReadingMode,
    onSelectMode: (ComicReadingMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cbz_settings_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ComicReadingMode.entries.forEach { mode ->
                    ModeOptionRow(
                        title = modeTitle(mode),
                        description = modeDescription(mode),
                        selected = mode == selectedMode,
                        onClick = { onSelectMode(mode) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.done))
            }
        },
    )
}

@Composable
private fun ModeOptionRow(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun modeTitle(mode: ComicReadingMode): String =
    stringResource(
        when (mode) {
            ComicReadingMode.LTR_PAGE -> R.string.comic_mode_ltr
            ComicReadingMode.RTL_MANGA -> R.string.comic_mode_rtl
            ComicReadingMode.VERTICAL_WEBTOON -> R.string.comic_mode_webtoon
        },
    )

@Composable
private fun modeDescription(mode: ComicReadingMode): String =
    stringResource(
        when (mode) {
            ComicReadingMode.LTR_PAGE -> R.string.comic_mode_ltr_desc
            ComicReadingMode.RTL_MANGA -> R.string.comic_mode_rtl_desc
            ComicReadingMode.VERTICAL_WEBTOON -> R.string.comic_mode_webtoon_desc
        },
    )
