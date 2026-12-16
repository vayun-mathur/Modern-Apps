package com.vayunmathur.education.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.Band
import com.vayunmathur.education.domain.Lesson
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.education.platform.LocalNarrator
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack

/**
 * K-2 "Guided Playground" home: audio-first, minimal text. Surfaces exactly one
 * "next thing to do" as a big tile, with a mascot, a row of suns for the streak,
 * and a jar of collected stars (no numeric stats). Settings sit behind the PIN
 * parent gate.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun K2HomePage(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
) {
    val learner by viewModel.learner.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val content = viewModel.content
    val narrator = LocalNarrator.current
    val l = learner ?: return

    val lessons =
        remember(content) {
            val course = content.coursesForBand(Band.K2).firstOrNull() ?: content.courses.firstOrNull()
            course?.units?.flatMap { it.lessons } ?: emptyList()
        }
    val nextLesson: Lesson? =
        lessons.firstOrNull { lesson ->
            val ex = lesson.exercise ?: return@firstOrNull true
            averageStars(content.skillIdsOf(ex), progress) < EducationViewModel.MAX_STARS
        } ?: lessons.firstOrNull()

    val greeting =
        if (l.name.isBlank()) {
            stringResource(R.string.tts_k2_greeting_default)
        } else {
            stringResource(R.string.tts_k2_greeting_named, l.name)
        }
    LaunchedEffect(nextLesson?.id, greeting) {
        narrator?.speak("$greeting ${nextLesson?.title.orEmpty()}".trim())
    }

    K2HomeContent(
        avatar = l.avatar,
        streakCount = viewModel.currentStreak(l),
        totalStars = l.totalStars,
        nextLessonTitle = nextLesson?.title,
        onBadgesClick = { backStack.add(Route.Badges) },
        onSettingsClick = { openParentArea(backStack, viewModel) },
        onLessonClick = {
            nextLesson?.let { lesson ->
                narrator?.speak(lesson.title)
                backStack.add(Route.K2Lesson(lesson.id))
            }
        },
    )
}

/** Stateless K-2 home content: renders streak, mascot, single next-lesson tile, and star jar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun K2HomeContent(
    avatar: String,
    streakCount: Int,
    totalStars: Int,
    nextLessonTitle: String?,
    onBadgesClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onLessonClick: () -> Unit,
) {
    val stickersDesc = stringResource(R.string.my_stickers)
    AppScaffold(
        title = { SunStreak(streakCount) },
        actions = {
            IconButton(
                onClick = onBadgesClick,
                modifier = Modifier.semantics { contentDescription = stickersDesc },
            ) {
                Text("\uD83C\uDF1F", fontSize = 24.sp, modifier = Modifier.clearAndSetSemantics {})
            }
            IconButton(onClick = onSettingsClick) { IconSettings() }
        },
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
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
            ) {
                Text(avatar, fontSize = 96.sp, modifier = Modifier.clearAndSetSemantics {})

                if (nextLessonTitle == null) {
                    Text(
                        stringResource(R.string.all_done_great_job),
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Card(
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                            ),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onLessonClick),
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("▶", fontSize = 64.sp, modifier = Modifier.clearAndSetSemantics {})
                            Text(
                                nextLessonTitle,
                                style = MaterialTheme.typography.headlineSmall,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }

                StarJar(totalStars)
            }
        }
    }
}

/** A row of suns representing the streak (visual only, capped). */
@Composable
private fun SunStreak(count: Int) {
    if (count <= 0) return
    val description = pluralStringResource(R.plurals.day_count, count, count)
    Text(
        "☀️".repeat(count.coerceAtMost(5)),
        fontSize = 20.sp,
        modifier = Modifier.clearAndSetSemantics { contentDescription = description },
    )
}

/** Collected stars shown as a jar filling up — no numbers. */
@Composable
private fun StarJar(totalStars: Int) {
    val description = pluralStringResource(R.plurals.stars_count, totalStars, totalStars)
    Row(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("🫙", fontSize = 40.sp)
        Text(
            "⭐".repeat(totalStars.coerceAtMost(6)),
            fontSize = 28.sp,
        )
    }
}
