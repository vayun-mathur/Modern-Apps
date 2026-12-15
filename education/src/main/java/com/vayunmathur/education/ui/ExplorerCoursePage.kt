package com.vayunmathur.education.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.CourseUnit
import com.vayunmathur.education.domain.Exercise
import com.vayunmathur.education.domain.ModuleType
import com.vayunmathur.education.domain.Subject
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.education.platform.pushChain
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExplorerCoursePage(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
    courseId: String,
) {
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val content = viewModel.content
    val course = content.course(courseId)
    val nextUnitId =
        course?.units?.firstOrNull { u ->
            averageStars(content.skillIdsOfUnit(u), progress) < EducationViewModel.MAX_STARS
        }?.id

    ExplorerCourseContent(
        title = course?.title ?: stringResource(R.string.topic),
        available = course != null,
        courseId = course?.id,
        subject = course?.subject,
        units =
            course?.units.orEmpty().map { unit ->
                ExplorerUnitUi(
                    unit = unit,
                    stars = averageStars(content.skillIdsOfUnit(unit), progress),
                    dueEpochDay = viewModel.deadlineFor(ModuleType.UNIT, unit.id)?.dueEpochDay,
                )
            },
        nextUnitId = nextUnitId,
        challenge = course?.challenge,
        onNavigateBack = { backStack.pop() },
        onUnitClick = { unitId -> backStack.pushChain(Route.UnitScreen(unitId)) },
        onChallengeClick = { challengeId -> backStack.add(Route.Quiz(challengeId)) },
    )
}

/** One unit node on the explorer course path. */
internal data class ExplorerUnitUi(
    val unit: CourseUnit,
    val stars: Int,
    val dueEpochDay: Long? = null,
)

/** Stateless explorer-course content: renders the unit path or unavailable fallback. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExplorerCourseContent(
    title: String,
    available: Boolean,
    courseId: String?,
    subject: Subject?,
    units: List<ExplorerUnitUi>,
    nextUnitId: String?,
    challenge: Exercise?,
    onNavigateBack: () -> Unit,
    onUnitClick: (String) -> Unit,
    onChallengeClick: (String) -> Unit,
) {
    val accent =
        subject?.let { subjectColors(it) }
            ?: SubjectColors(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)

    AppScaffold(
        title = {
            Text(
                title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    courseId
                        ?.let { Modifier.sharedText("education-course-title-$it") }
                        ?: Modifier,
            )
        },
        onNavigateBack = onNavigateBack,
    ) { padding ->
        if (!available) {
            MissingContent(padding, stringResource(R.string.this_topic_is_unavailable))
            return@AppScaffold
        }

        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 12.dp),
            ) {
                itemsIndexed(units, key = { _, row -> row.unit.id }) { index, row ->
                    PathNode(
                        number = index + 1,
                        unit = row.unit,
                        stars = row.stars,
                        accent = accent,
                        isNext = row.unit.id == nextUnitId,
                        dueEpochDay = row.dueEpochDay,
                        onClick = { onUnitClick(row.unit.id) },
                    )
                }
                challenge?.let { ch ->
                    item {
                        FilledTonalButton(
                            onClick = { onChallengeClick(ch.id) },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                        ) {
                            Text(
                                ch.title.ifBlank { stringResource(R.string.big_challenge) },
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

@Composable
private fun PathNode(
    number: Int,
    unit: CourseUnit,
    stars: Int,
    accent: SubjectColors,
    isNext: Boolean,
    dueEpochDay: Long?,
    onClick: () -> Unit,
) {
    val mastered = stars >= EducationViewModel.MAX_STARS
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (mastered) accent.container else MaterialTheme.colorScheme.surfaceVariant)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (mastered) "★" else "$number",
                color = if (mastered) accent.onContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Card(
            modifier =
                Modifier
                    .weight(1f)
                    .clickable(onClick = onClick),
            shape = RoundedCornerShape(16.dp),
            colors =
                if (isNext) {
                    CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                } else {
                    CardDefaults.cardColors()
                },
        ) {
            Column(Modifier.padding(16.dp)) {
                if (isNext) {
                    Text(
                        stringResource(R.string.start_here),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    unit.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.sharedText("education-unit-title-${unit.id}"),
                )
                Row(
                    Modifier.padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StarRow(stars)
                    dueEpochDay?.let { DeadlineChip(it) }
                }
            }
        }
    }
}
