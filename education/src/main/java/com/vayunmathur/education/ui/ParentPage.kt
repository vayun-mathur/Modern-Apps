package com.vayunmathur.education.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.Band
import com.vayunmathur.education.domain.ModuleType
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParentPage(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
) {
    val learner by viewModel.learner.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    // Must be collected, not just read via deadlineFor(): the deadlines
    // StateFlow is WhileSubscribed, so without a collector on this screen it
    // freezes at whatever it last held and deadline edits made here would
    // never show up (Set date would keep reading "Set date").
    val deadlines by viewModel.deadlines.collectAsStateWithLifecycle()
    val content = viewModel.content
    val l = learner ?: return

    val context = LocalContext.current
    ParentContent(
        backStack = backStack,
        initialName = l.name,
        gradeLevel = l.gradeLevel,
        bandOverride = l.bandOverride,
        activeBandLabel = bandLabel(viewModel.bandOf(l)),
        dailyGoal = l.dailyGoal,
        streak = viewModel.currentStreak(l),
        totalStars = l.totalStars,
        practiced = progress.values.count { it.stars > 0 },
        courses =
            content.courses.map { course ->
                ParentCourseUi(
                    title = course.title,
                    units =
                        course.units.map { unit ->
                            val deadline =
                                deadlines.firstOrNull {
                                    it.moduleType == ModuleType.UNIT.name && it.moduleId == unit.id
                                }
                            ParentUnitUi(
                                id = unit.id,
                                title = unit.title,
                                deadlineLabel = deadline?.let { formatEpochDay(context, it.dueEpochDay) },
                            )
                        },
                )
            },
        onNameChange = viewModel::setName,
        onGradeChange = viewModel::setGrade,
        onBandChange = viewModel::setBandOverride,
        onDailyGoalChange = viewModel::setDailyGoal,
        onRemoveDeadline = { unitId ->
            deadlines
                .firstOrNull {
                    it.moduleType == ModuleType.UNIT.name && it.moduleId == unitId
                }?.let { viewModel.removeDeadline(it) }
        },
        onPickDeadline = { unitId -> backStack.add(Route.DeadlineDatePickerDialog(unitId)) },
        onSetPin = viewModel::setPin,
    )
}

/** One course row-group on the parent screen: a title plus its unit rows. */
internal data class ParentCourseUi(
    val title: String,
    val units: List<ParentUnitUi>,
)

/** One unit row on the parent screen, with its formatted deadline label when set. */
internal data class ParentUnitUi(
    val id: String,
    val title: String,
    val deadlineLabel: String?,
)

/**
 * Stateless parent-screen content: the route entry supplies the learner values,
 * course/unit rows, and callbacks, so previews render it with fixed literals.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ParentContent(
    backStack: NavBackStack<Route>,
    initialName: String,
    gradeLevel: Int,
    bandOverride: String?,
    activeBandLabel: String,
    dailyGoal: Int,
    streak: Int,
    totalStars: Int,
    practiced: Int,
    courses: List<ParentCourseUi>,
    onNameChange: (String) -> Unit,
    onGradeChange: (Int) -> Unit,
    onBandChange: (Band?) -> Unit,
    onDailyGoalChange: (Int) -> Unit,
    onRemoveDeadline: (String) -> Unit,
    onPickDeadline: (String) -> Unit,
    onSetPin: (String) -> Unit,
    initialPinSaved: Boolean = false,
) {
    AppScaffold(
        title = stringResource(R.string.parent_settings),
        backStack = backStack,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // --- Learner ---
                SectionHeader(stringResource(R.string.learner))
                var name by rememberSaveable { mutableStateOf(initialName) }
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        onNameChange(it)
                    },
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true,
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.PersonName,
                            imeAction = ImeAction.Done,
                        ),
                    modifier = Modifier.fillMaxWidth(),
                )

                GradeDropdown(current = gradeLevel, onSelect = onGradeChange)
                BandOverrideDropdown(current = bandOverride, onSelect = onBandChange)
                Text(
                    stringResource(R.string.active_band, activeBandLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )

                DailyGoalRow(goal = dailyGoal, onChange = onDailyGoalChange)

                HorizontalDivider()

                // --- Progress ---
                SectionHeader(stringResource(R.string.progress))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StreakChip(streak)
                    StarsChip(totalStars)
                }
                Text(
                    pluralStringResource(R.plurals.skill_stars_earned, practiced, practiced),
                    style = MaterialTheme.typography.bodyMedium,
                )

                HorizontalDivider()

                // --- Deadlines ---
                SectionHeader(stringResource(R.string.module_deadlines))
                courses.forEach { course ->
                    Text(
                        course.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    course.units.forEach { unit ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    unit.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                unit.deadlineLabel?.let {
                                    Text(
                                        stringResource(R.string.due, it),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (unit.deadlineLabel != null) {
                                IconButton(onClick = { onRemoveDeadline(unit.id) }) { IconDelete() }
                            }
                            OutlinedButton(onClick = { onPickDeadline(unit.id) }) {
                                Text(
                                    if (unit.deadlineLabel == null) {
                                        stringResource(R.string.set_date)
                                    } else {
                                        stringResource(R.string.change)
                                    },
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                // --- Security ---
                SectionHeader(stringResource(R.string.security))
                ChangePinRow(onSetPin = onSetPin, initialSaved = initialPinSaved)
            }
        }
    }
}
