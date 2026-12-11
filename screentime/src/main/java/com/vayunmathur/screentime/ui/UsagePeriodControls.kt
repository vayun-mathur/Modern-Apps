package com.vayunmathur.screentime.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconArrowForward
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.UsagePeriod
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeriodToggle(
    period: UsagePeriod,
    onSetPeriod: (UsagePeriod) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        SegmentedButton(
            selected = period == UsagePeriod.Week,
            onClick = { onSetPeriod(UsagePeriod.Week) },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
        ) {
            Text(
                text = stringResource(R.string.period_week),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SegmentedButton(
            selected = period == UsagePeriod.Day,
            onClick = { onSetPeriod(UsagePeriod.Day) },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
        ) {
            Text(
                text = stringResource(R.string.period_day),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun RangeStepper(
    period: UsagePeriod,
    anchor: LocalDate,
    onStep: (Boolean) -> Unit,
) {
    val today = LocalDate.now()
    val canForward =
        if (period == UsagePeriod.Day) {
            anchor.isBefore(today)
        } else {
            weekStart(anchor).isBefore(weekStart(today))
        }
    val backLabel =
        stringResource(
            if (period == UsagePeriod.Day) R.string.a11y_previous_day else R.string.a11y_previous_week,
        )
    val forwardLabel =
        stringResource(
            if (period == UsagePeriod.Day) R.string.a11y_next_day else R.string.a11y_next_week,
        )
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(enabled = true, forward = false, actionLabel = backLabel, onStep = onStep)
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (period == UsagePeriod.Day && anchor == today) {
                Text(
                    text = stringResource(R.string.range_today),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = rangeLabel(period, anchor),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        StepButton(enabled = canForward, forward = true, actionLabel = forwardLabel, onStep = onStep)
    }
}

@Composable
private fun StepButton(
    enabled: Boolean,
    forward: Boolean,
    actionLabel: String,
    onStep: (Boolean) -> Unit,
) {
    val tint =
        if (enabled) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
        }
    Box(
        modifier =
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = actionLabel,
                ) { onStep(forward) },
        contentAlignment = Alignment.Center,
    ) {
        if (forward) IconArrowForward(tint = tint) else IconBack(tint = tint)
    }
}
