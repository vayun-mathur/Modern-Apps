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
import com.vayunmathur.education.platform.HomeActions
import com.vayunmathur.education.platform.HomeCourse
import com.vayunmathur.education.platform.HomeDeadline
import com.vayunmathur.education.platform.HomeUiState
import com.vayunmathur.library.ui.DetailLazyColumn
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconEmojiEvents
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedCard
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.sharedText

private val WIDE_GRID_BREAKPOINT = 600.dp

/**
 * The catalog, with no dependency on the ViewModel or the back stack so it can be rendered
 * from a `@Preview` — see `src/screenshotTest`, which is where the store listing images
 * come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScholarHomeScreen(
    state: HomeUiState,
    actions: HomeActions,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoColumns = maxWidth >= WIDE_GRID_BREAKPOINT
        DetailLazyColumn(
            title =
                if (state.learnerName.isBlank()) {
                    stringResource(R.string.learn)
                } else {
                    stringResource(R.string.hi_1, state.learnerName)
                },
            actions = {
                IconButton(onClick = { actions.openBadges() }) {
                    IconEmojiEvents()
                }
                IconButton(onClick = { actions.openParentArea() }) {
                    IconSettings()
                }
            },
        ) {
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StreakChip(state.streakCount)
                    StarsChip(state.totalStars)
                }
            }

            if (state.deadlines.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.due_soon)) }
                if (twoColumns) {
                    val rows = state.deadlines.chunked(2)
                    items(rows, key = { row -> "deadline-row-${row.first().id}" }) { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            row.forEach { d ->
                                HomeDeadlineCard(
                                    deadline = d,
                                    todayEpochDay = state.todayEpochDay,
                                    onClick = { actions.openDeadline(d) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (row.size == 1) Box(Modifier.weight(1f))
                        }
                    }
                } else {
                    items(state.deadlines, key = { it.id }) { d ->
                        HomeDeadlineCard(
                            deadline = d,
                            todayEpochDay = state.todayEpochDay,
                            onClick = { actions.openDeadline(d) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            state.sections.forEach { section ->
                item { SectionHeader(stringResource(section.subject.displayNameRes)) }
                if (twoColumns) {
                    val rows = section.courses.chunked(2)
                    items(rows, key = { row -> "course-row-${row.first().id}" }) { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            row.forEach { course ->
                                HomeCourseCard(
                                    course = course,
                                    onClick = { actions.openCourse(course.id) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (row.size == 1) Box(Modifier.weight(1f))
                        }
                    }
                } else {
                    items(section.courses, key = { it.id }) { course ->
                        HomeCourseCard(
                            course = course,
                            onClick = { actions.openCourse(course.id) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (state.sections.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.no_content_packs_are_installed_yet),
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeDeadlineCard(
    deadline: HomeDeadline,
    todayEpochDay: Long?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedCard(
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                deadline.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            DeadlineChip(deadline.dueEpochDay, todayEpochDay = todayEpochDay)
        }
    }
}

@Composable
private fun HomeCourseCard(
    course: HomeCourse,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    course.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.sharedText("education-course-title-${course.id}"),
                )
                Text(
                    pluralStringResource(R.plurals.units, course.unitCount, course.unitCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconChevronRight()
        }
    }
}
