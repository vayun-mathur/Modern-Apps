package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRemove
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.travel.R

/** A +/- stepper for a small integer count (passengers). */
@Composable
fun CountStepper(
    label: String,
    count: Int,
    onCount: (Int) -> Unit,
    modifier: Modifier = Modifier,
    min: Int = 1,
    max: Int = 9,
    accessibilityLabel: String = label,
) {
    val decreaseDesc = stringResource(R.string.decrease_count, accessibilityLabel)
    val increaseDesc = stringResource(R.string.increase_count, accessibilityLabel)
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onCount((count - 1).coerceAtLeast(min)) },
                enabled = count > min,
                modifier = Modifier.semantics { contentDescription = decreaseDesc },
            ) {
                IconRemove()
            }
            Text(
                "$count",
                style = MaterialTheme.typography.titleMedium,
                modifier =
                    Modifier
                        .padding(horizontal = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
            IconButton(
                onClick = { onCount((count + 1).coerceAtMost(max)) },
                enabled = count < max,
                modifier = Modifier.semantics { contentDescription = increaseDesc },
            ) {
                IconAdd()
            }
        }
    }
}
