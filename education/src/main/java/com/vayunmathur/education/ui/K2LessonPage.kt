package com.vayunmathur.education.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.education.platform.LocalNarrator
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.util.NavBackStack

/** K-2 lesson: two big, narrated tiles — Watch a video, then Play the questions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun K2LessonPage(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
    lessonId: String,
) {
    val content = viewModel.content
    val lesson = content.lesson(lessonId)
    val narrator = LocalNarrator.current

    LaunchedEffect(lessonId) { narrator?.speak(lesson?.title.orEmpty()) }

    if (lesson == null) {
        AppScaffold(
            title = stringResource(R.string.lesson),
            backStack = backStack,
        ) { padding -> MissingContent(padding, stringResource(R.string.let_s_go_back)) }
        return
    }
    K2LessonContent(
        backStack = backStack,
        title = lesson.title,
        hasVideo = lesson.videos.isNotEmpty(),
        hasExercise = lesson.exercise != null,
        onWatch = {
            lesson.videos.firstOrNull()?.let { video ->
                narrator?.stop()
                backStack.add(Route.VideoPlayer(video.videoUrl, video.title))
            }
        },
        onPlay = {
            lesson.exercise?.let { exercise ->
                narrator?.stop()
                backStack.add(Route.K2Quiz(exercise.id))
            }
        },
    )
}

/** Stateless K-2 lesson content: two big tiles for watch and play. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun K2LessonContent(
    backStack: NavBackStack<Route>,
    title: String,
    hasVideo: Boolean,
    hasExercise: Boolean,
    onWatch: () -> Unit,
    onPlay: () -> Unit,
) {
    AppScaffold(
        title = title,
        backStack = backStack,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
            ) {
                if (hasVideo) {
                    K2BigTile(
                        emoji = "📺",
                        label = stringResource(R.string.watch),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = onWatch,
                    )
                }
                if (hasExercise) {
                    K2BigTile(
                        emoji = "🎮",
                        label = stringResource(R.string.play),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        onClick = onPlay,
                    )
                }
            }
        }
    }
}
