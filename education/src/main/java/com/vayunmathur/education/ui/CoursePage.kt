package com.vayunmathur.education.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.ModuleType
import com.vayunmathur.education.platform.CourseActions
import com.vayunmathur.education.platform.CourseUiState
import com.vayunmathur.education.platform.CourseUnitRow
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.education.platform.pushChain
import com.vayunmathur.library.util.NavBackStack

/** Binds [EducationViewModel] and the back stack to the stateless [ScholarCourseScreen]. */
@Composable
fun ScholarCoursePage(backStack: NavBackStack<Route>, viewModel: EducationViewModel, courseId: String) {
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val content = viewModel.content
    val course = content.course(courseId)

    ScholarCourseScreen(
        state = CourseUiState(
            title = course?.title ?: stringResource(R.string.course),
            description = course?.description.orEmpty(),
            available = course != null,
            units = course?.units.orEmpty().map { unit ->
                CourseUnitRow(
                    id = unit.id,
                    title = unit.title,
                    lessonCount = unit.lessons.size,
                    stars = averageStars(content.skillIdsOfUnit(unit), progress),
                    dueEpochDay = viewModel.deadlineFor(ModuleType.UNIT, unit.id)?.dueEpochDay,
                )
            },
            challenge = course?.challenge,
            titleSharedKey = course?.let { "education-course-title-${it.id}" },
        ),
        actions = object : CourseActions {
            override fun navigateUp() {
                backStack.pop()
            }

            override fun openUnit(unitId: String) {
                backStack.pushChain(Route.UnitScreen(unitId))
            }

            override fun openExercise(exerciseId: String) {
                backStack.add(Route.Quiz(exerciseId))
            }
        },
    )
}


