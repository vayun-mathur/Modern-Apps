package com.vayunmathur.education.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.education.R
import com.vayunmathur.education.platform.CourseActions
import com.vayunmathur.education.platform.CourseUiState
import com.vayunmathur.education.platform.CourseUnitRow
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DetailLazyColumn
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.sharedText

private val COURSE_WIDE_BREAKPOINT = 600.dp

/**
 * A course's units, with no dependency on the ViewModel or the back stack so it can be
 * rendered from a `@Preview` — see `src/screenshotTest`, which is where the store listing
 * images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScholarCourseScreen(
    state: CourseUiState,
    actions: CourseActions,
) {
    if (!state.available) {
        AppScaffold(
            title = state.title,
            onNavigateBack = { actions.navigateUp() },
        ) { padding ->
            MissingContent(padding, stringResource(R.string.this_course_is_unavailable))
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoColumns = maxWidth >= COURSE_WIDE_BREAKPOINT
        DetailLazyColumn(
            title = {
                Text(
                    state.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        state.titleSharedKey
                            ?.let { Modifier.sharedText(it) }
                            ?: Modifier,
                )
            },
            onNavigateBack = { actions.navigateUp() },
        ) {
            if (state.description.isNotBlank()) {
                item {
                    Text(
                        state.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (twoColumns) {
                val rows = state.units.chunked(2)
                items(rows, key = { row -> "unit-row-${row.first().id}" }) { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        row.forEach { unit ->
                            ScholarUnitCard(
                                unit = unit,
                                onClick = { actions.openUnit(unit.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (row.size == 1) Box(Modifier.weight(1f))
                    }
                }
            } else {
                items(state.units, key = { it.id }) { unit ->
                    ScholarUnitCard(
                        unit = unit,
                        onClick = { actions.openUnit(unit.id) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            state.challenge?.let { challenge ->
                item {
                    FilledTonalButton(
                        onClick = { actions.openExercise(challenge.id) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            challenge.title.ifBlank { stringResource(R.string.course_challenge) },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScholarUnitCard(
    unit: CourseUnitRow,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    unit.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .weight(1f)
                            .sharedText("education-unit-title-${unit.id}"),
                )
                StarRow(unit.stars)
            }
            Text(
                pluralStringResource(R.plurals.lessons, unit.lessonCount, unit.lessonCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            unit.dueEpochDay?.let {
                Row(Modifier.padding(top = 8.dp)) { DeadlineChip(it) }
            }
        }
    }
}
