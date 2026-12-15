package com.vayunmathur.education.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.Course
import com.vayunmathur.education.domain.Subject
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.education.platform.pushChain
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DetailLazyColumn
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconEmojiEvents
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack

private val EXPLORER_WIDE_BREAKPOINT = 600.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExplorerHomePage(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
) {
    val learner by viewModel.learner.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val content = viewModel.content
    val l = learner ?: return
    val band = viewModel.bandOf(l)

    var query by rememberSaveable { mutableStateOf("") }

    // Band-appropriate courses, falling back to everything if none match.
    val bandCourses =
        remember(band) {
            content.coursesForBand(band).ifEmpty { content.courses }
        }
    val visibleCourses =
        remember(bandCourses, query) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) {
                bandCourses
            } else {
                bandCourses.filter { it.title.contains(trimmed, ignoreCase = true) }
            }
        }

    // Recommended "continue": first unit not yet fully mastered.
    val continueUnit =
        remember(bandCourses, progress) {
            bandCourses.firstNotNullOfOrNull { course ->
                course.units.firstOrNull { u ->
                    averageStars(content.skillIdsOfUnit(u), progress) < EducationViewModel.MAX_STARS
                }
            }
        }

    ExplorerHomeContent(
        learnerName = l.name,
        streakCount = viewModel.currentStreak(l),
        totalStars = l.totalStars,
        query = query,
        onQueryChange = { query = it },
        continueUnitTitle = continueUnit?.title,
        subjects = content.subjects,
        courses = visibleCourses,
        onBadgesClick = { backStack.add(Route.Badges) },
        onSettingsClick = { openParentArea(backStack, viewModel) },
        onContinueClick = { continueUnit?.let { backStack.add(Route.UnitScreen(it.id)) } },
        onCourseClick = { courseId -> backStack.pushChain(Route.Course(courseId)) },
    )
}

/** Stateless explorer-home content: renders greeting, streak/stars, continue card, and subject catalog. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExplorerHomeContent(
    learnerName: String,
    streakCount: Int,
    totalStars: Int,
    query: String,
    onQueryChange: (String) -> Unit,
    continueUnitTitle: String?,
    subjects: List<Subject>,
    courses: List<Course>,
    onBadgesClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onContinueClick: () -> Unit,
    onCourseClick: (String) -> Unit,
) {
    val greeting =
        if (learnerName.isBlank()) {
            stringResource(R.string.explore)
        } else {
            stringResource(R.string.hi, learnerName)
        }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoColumns = maxWidth >= EXPLORER_WIDE_BREAKPOINT
        DetailLazyColumn(
            title = greeting,
            search =
                ScaffoldSearch(
                    query = query,
                    onQueryChange = onQueryChange,
                    placeholder = stringResource(R.string.search),
                ),
            actions = {
                IconButton(onClick = onBadgesClick) {
                    IconEmojiEvents()
                }
                IconButton(onClick = onSettingsClick) { IconSettings() }
            },
        ) {
            item {
                Text(
                    greeting,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
            }
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StreakChip(streakCount)
                    StarsChip(totalStars)
                }
            }

            continueUnitTitle?.let { unitTitle ->
                item {
                    Card(
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                            ),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onContinueClick),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                stringResource(R.string.jump_back_in),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                unitTitle,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            subjects.forEach { subject ->
                val subjectCourses = courses.filter { it.subject == subject }
                if (subjectCourses.isNotEmpty()) {
                    item { SectionHeader(stringResource(subject.displayNameRes)) }
                    if (twoColumns) {
                        val rows = subjectCourses.chunked(2)
                        items(rows, key = { row -> "explorer-row-${row.first().id}" }) { row ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                row.forEach { course ->
                                    ExplorerCourseCard(
                                        course = course,
                                        onClick = { onCourseClick(course.id) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (row.size == 1) Box(Modifier.weight(1f))
                            }
                        }
                    } else {
                        items(subjectCourses, key = { it.id }) { course ->
                            ExplorerCourseCard(
                                course = course,
                                onClick = { onCourseClick(course.id) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            if (courses.isEmpty()) {
                item {
                    Text(
                        if (query.isNotBlank()) {
                            stringResource(R.string.no_matching_topics)
                        } else {
                            stringResource(R.string.nothing_here_yet_ask_a_grown_up_to_add_l)
                        },
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExplorerCourseCard(
    course: Course,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = subjectColors(course.subject)
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.container)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(course.subject.displayNameRes).firstOrNull()?.toString().orEmpty(),
                    color = colors.onContainer,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    course.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    pluralStringResource(R.plurals.topics, course.units.size, course.units.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Accent pair per subject for the Explorer shell, drawn from the active theme. */
data class SubjectColors(
    val container: Color,
    val onContainer: Color,
)
