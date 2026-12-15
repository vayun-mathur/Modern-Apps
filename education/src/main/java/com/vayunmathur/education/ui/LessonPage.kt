package com.vayunmathur.education.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.VideoRef
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedCard
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LessonPage(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
    lessonId: String,
) {
    val content = viewModel.content
    val lesson = content.lesson(lessonId)

    if (lesson == null) {
        LessonScreenContent(
            title = stringResource(R.string.lesson),
            available = false,
            videos = emptyList(),
            exerciseTitle = null,
            onNavigateBack = { backStack.pop() },
            onVideoClick = {},
            onExerciseClick = {},
        )
        return
    }
    LessonScreenContent(
        title = lesson.title,
        titleModifier = Modifier.sharedText("education-lesson-title-${lesson.id}"),
        videos = lesson.videos,
        exerciseTitle = lesson.exercise?.title,
        onNavigateBack = { backStack.pop() },
        onVideoClick = { video -> backStack.add(Route.VideoPlayer(video.videoUrl, video.title)) },
        onExerciseClick = { lesson.exercise?.let { backStack.add(Route.Quiz(it.id)) } },
    )
}

/** Stateless lesson-screen content: the route entry supplies videos and callbacks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LessonScreenContent(
    title: String,
    titleModifier: Modifier = Modifier,
    available: Boolean = true,
    videos: List<VideoRef>,
    exerciseTitle: String?,
    onNavigateBack: () -> Unit,
    onVideoClick: (VideoRef) -> Unit,
    onExerciseClick: () -> Unit,
) {
    if (!available) {
        AppScaffold(
            title = title,
            onNavigateBack = onNavigateBack,
        ) { padding -> MissingContent(padding, stringResource(R.string.this_lesson_is_unavailable)) }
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
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (videos.isNotEmpty()) {
                    Text(
                        stringResource(R.string.watch),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    videos.forEach { video ->
                        VideoRow(video) { onVideoClick(video) }
                    }
                }
                exerciseTitle?.let { label ->
                    Button(
                        onClick = onExerciseClick,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            label.ifBlank { stringResource(R.string.start_exercise) },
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
private fun VideoRow(
    video: VideoRef,
    onPlay: () -> Unit,
) {
    OutlinedCard(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(onClick = onPlay),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    video.title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (video.durationSeconds > 0) {
                    Text(
                        formatDuration(video.durationSeconds),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconPlay()
        }
    }
}

private fun formatDuration(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return String.format(Locale.ROOT, "%d:%02d", m, s)
}
