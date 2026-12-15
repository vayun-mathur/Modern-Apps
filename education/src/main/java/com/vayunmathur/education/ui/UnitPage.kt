package com.vayunmathur.education.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.ModuleType
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.education.platform.pushChain
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnitPage(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
    unitId: String,
) {
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val content = viewModel.content
    val unit = content.unit(unitId)

    if (unit == null) {
        UnitScreenContent(
            title = stringResource(R.string.unit),
            available = false,
            deadlineEpochDay = null,
            lessons = emptyList(),
            quizTitle = null,
            onNavigateBack = { backStack.pop() },
            onLessonClick = {},
            onQuizClick = {},
        )
        return
    }
    UnitScreenContent(
        title = unit.title,
        titleModifier = Modifier.sharedText("education-unit-title-${unit.id}"),
        deadlineEpochDay = viewModel.deadlineFor(ModuleType.UNIT, unit.id)?.dueEpochDay,
        lessons =
            unit.lessons.map { lesson ->
                val skills = lesson.exercise?.let { content.skillIdsOf(it) } ?: emptyList()
                UnitLessonUi(
                    id = lesson.id,
                    title = lesson.title,
                    videoCount = lesson.videos.size,
                    hasExercise = lesson.exercise != null,
                    stars = averageStars(skills, progress),
                )
            },
        quizTitle = unit.quiz?.title,
        onNavigateBack = { backStack.pop() },
        onLessonClick = { lessonId -> backStack.pushChain(Route.LessonScreen(lessonId)) },
        onQuizClick = { unit.quiz?.let { backStack.add(Route.Quiz(it.id)) } },
    )
}

/** One lesson row on the unit screen. */
internal data class UnitLessonUi(
    val id: String,
    val title: String,
    val videoCount: Int,
    val hasExercise: Boolean,
    val stars: Int,
)

/** Stateless unit-screen content: the route entry supplies rows and callbacks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnitScreenContent(
    title: String,
    titleModifier: Modifier = Modifier,
    available: Boolean = true,
    deadlineEpochDay: Long?,
    lessons: List<UnitLessonUi>,
    quizTitle: String?,
    onNavigateBack: () -> Unit,
    onLessonClick: (String) -> Unit,
    onQuizClick: () -> Unit,
) {
    if (!available) {
        AppScaffold(
            title = title,
            onNavigateBack = onNavigateBack,
        ) { padding -> MissingContent(padding, stringResource(R.string.this_unit_is_unavailable)) }
        return
    }
    AppScaffold(
        title = {
            Text(
                title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = titleModifier,
            )
        },
        onNavigateBack = onNavigateBack,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                deadlineEpochDay?.let { day ->
                    item {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            DeadlineChip(day)
                        }
                    }
                }
                items(lessons, key = { it.id }) { lesson ->
                    ElevatedCard(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .clickable { onLessonClick(lesson.id) },
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    lesson.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.sharedText("education-lesson-title-${lesson.id}"),
                                )
                                val videoText =
                                    pluralStringResource(
                                        R.plurals.video_count,
                                        lesson.videoCount,
                                        lesson.videoCount,
                                    )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        videoText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (lesson.hasExercise) {
                                        Text(
                                            stringResource(R.string.exercise),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            StarRow(lesson.stars)
                        }
                    }
                }
                quizTitle?.let { quizLabel ->
                    item {
                        FilledTonalButton(
                            onClick = onQuizClick,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                        ) {
                            Text(
                                quizLabel.ifBlank { stringResource(R.string.unit_quiz) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
