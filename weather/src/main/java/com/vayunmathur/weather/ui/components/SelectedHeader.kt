package com.vayunmathur.weather.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.weather.domain.SelectedDateOrTime
import com.vayunmathur.weather.domain.formatDayMonthLabel
import com.vayunmathur.weather.domain.formatSelectedHourLabel

/**
 * Prominent banner shown at the top of the page when the user is inspecting a
 * specific hour or day. Displays a formatted label and a clear (X) button
 * that returns to the live "now / today" view.
 */
@Composable
fun SelectedDateTimeHeader(
    selection: SelectedDateOrTime,
    use24Hour: Boolean,
    onClear: () -> Unit,
) {
    val label =
        when (selection) {
            is SelectedDateOrTime.Time -> formatSelectedHourLabel(selection.isoTime, use24Hour)
            is SelectedDateOrTime.Day -> formatDayMonthLabel(selection.isoDate)
        }

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(vertical = 12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = onClear) {
                IconClose(tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}
