package com.vayunmathur.logviewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconZoomIn
import com.vayunmathur.library.ui.IconZoomOut
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogLevel
import com.vayunmathur.logviewer.platform.LogcatFilters
import com.vayunmathur.logviewer.platform.LogcatReader
import kotlin.math.roundToInt

/**
 * Side panel for expanded-width windows showing logcat regex, severity level, buffer, and text-size
 * controls beside the log list so tablets and desktop windows do not rely on compact 1-letter
 * top-bar menus or pinch-only zooming.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LogcatFilterSidePanel(
    filters: LogcatFilters,
    fontSizeSp: Float,
    onShowFilter: () -> Unit,
    onClearFilter: () -> Unit,
    onSelectLevel: (LogLevel) -> Unit,
    onSetBuffers: (List<String>) -> Unit,
    onZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.filters_heading),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            RegexFilterSection(
                filterRegex = filters.filterRegex,
                onShowFilter = onShowFilter,
                onClearFilter = onClearFilter,
            )
            HorizontalDivider()
            LevelFilterSection(
                selectedLevel = filters.level,
                onSelectLevel = onSelectLevel,
            )
            HorizontalDivider()
            BufferFilterSection(
                selectedBuffers = filters.buffers,
                onSetBuffers = onSetBuffers,
            )
            HorizontalDivider()
            TextSizeSection(
                fontSizeSp = fontSizeSp,
                onZoom = onZoom,
            )
        }
    }
}

@Composable
private fun RegexFilterSection(
    filterRegex: String,
    onShowFilter: () -> Unit,
    onClearFilter: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.filter_regex_heading),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedButton(
                onClick = onShowFilter,
                modifier = Modifier.weight(1f),
            ) {
                IconSearch()
                Text(
                    text = filterRegex.ifEmpty { stringResource(R.string.filter_none) },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (filterRegex.isNotEmpty()) {
                IconButton(onClick = onClearFilter) {
                    IconClear()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LevelFilterSection(
    selectedLevel: LogLevel,
    onSelectLevel: (LogLevel) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.log_level_heading),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (level in LogLevel.entries) {
                FilterChip(
                    selected = level == selectedLevel,
                    onClick = { onSelectLevel(level) },
                    label = { Text(stringResource(level.panelLabelRes)) },
                    modifier = Modifier.semantics { role = Role.RadioButton },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BufferFilterSection(
    selectedBuffers: List<String>,
    onSetBuffers: (List<String>) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.log_buffers_heading),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (buffer in LogcatReader.ALL_BUFFERS) {
                val isSelected = buffer in selectedBuffers
                val isLastSelected = isSelected && selectedBuffers.size <= 1
                FilterChip(
                    selected = isSelected,
                    enabled = !isLastSelected,
                    onClick = {
                        val next =
                            if (isSelected) {
                                selectedBuffers.filterNot { it == buffer }
                            } else {
                                LogcatReader.ALL_BUFFERS.filter { it == buffer || it in selectedBuffers }
                            }
                        if (next.isNotEmpty()) onSetBuffers(next)
                    },
                    label = { Text(buffer) },
                    modifier = Modifier.semantics { role = Role.Checkbox },
                )
            }
        }
    }
}

@Composable
private fun TextSizeSection(
    fontSizeSp: Float,
    onZoom: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.text_size_heading),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = { onZoom(ZOOM_OUT_FACTOR) }) {
                IconZoomOut()
            }
            Text(
                text = stringResource(R.string.text_size_value, fontSizeSp.roundToInt()),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            IconButton(onClick = { onZoom(ZOOM_IN_FACTOR) }) {
                IconZoomIn()
            }
        }
    }
}

private const val ZOOM_OUT_FACTOR = 0.85f
private const val ZOOM_IN_FACTOR = 1.18f

private val LogLevel.panelLabelRes: Int
    get() =
        when (this) {
            LogLevel.Verbose -> R.string.log_level_verbose
            LogLevel.Debug -> R.string.log_level_debug
            LogLevel.Info -> R.string.log_level_info
            LogLevel.Warn -> R.string.log_level_warn
            LogLevel.Error -> R.string.log_level_error
            LogLevel.Assert -> R.string.log_level_assert
        }
