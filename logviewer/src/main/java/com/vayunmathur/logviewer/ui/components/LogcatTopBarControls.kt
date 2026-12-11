package com.vayunmathur.logviewer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.LocalContentColor
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.MultiSelectDropdown
import com.vayunmathur.library.ui.SelectDropdown
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogLevel
import com.vayunmathur.logviewer.platform.LogViewerActions
import com.vayunmathur.logviewer.platform.LogcatFilters
import com.vayunmathur.logviewer.platform.LogcatReader

/** Compact top-bar logcat filter actions: regex search trigger, severity picker, and buffer picker. */
@Composable
internal fun LogcatTopBarControls(
    logcat: LogcatFilters,
    actions: LogViewerActions,
    onShowFilter: () -> Unit,
) {
    val filterState =
        stringResource(
            if (logcat.filterRegex.isNotEmpty()) {
                R.string.filter_active_state
            } else {
                R.string.filter_inactive_state
            },
        )
    IconButton(
        onClick = onShowFilter,
        modifier = Modifier.semantics { stateDescription = filterState },
    ) {
        IconSearch(
            tint =
                if (logcat.filterRegex.isNotEmpty()) {
                    MaterialTheme.colorScheme.primary
                } else {
                    LocalContentColor.current
                },
        )
    }
    SelectDropdown(
        label = logcat.level.letter.toString(),
        options = LogLevel.entries,
        selected = logcat.level,
        itemLabel = { stringResource(it.labelRes) },
        onSelect = actions::setLevel,
    )
    MultiSelectDropdown(
        label = logcat.buffers.joinToString("") { it.take(1).uppercase() },
        options = LogcatReader.ALL_BUFFERS,
        selected = logcat.buffers,
        itemLabel = { it },
        onApply = actions::setBuffers,
    )
}

private val LogLevel.labelRes: Int
    get() =
        when (this) {
            LogLevel.Verbose -> R.string.log_level_verbose
            LogLevel.Debug -> R.string.log_level_debug
            LogLevel.Info -> R.string.log_level_info
            LogLevel.Warn -> R.string.log_level_warn
            LogLevel.Error -> R.string.log_level_error
            LogLevel.Assert -> R.string.log_level_assert
        }
