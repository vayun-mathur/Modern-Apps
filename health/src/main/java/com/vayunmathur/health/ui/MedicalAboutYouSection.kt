package com.vayunmathur.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.health.data.PregnancyStatus
import com.vayunmathur.health.data.SmokingStatus
import com.vayunmathur.health.domain.SocialHistoryQuestions
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.health.platform.clearSocialHistoryAnswer
import com.vayunmathur.health.platform.setPregnancyStatus
import com.vayunmathur.health.platform.setSmokingStatus
import com.vayunmathur.health.platform.setSocialHistoryAnswer
import com.vayunmathur.health.platform.today
import com.vayunmathur.health.ui.components.AnswerPickerDialog
import com.vayunmathur.health.ui.components.HealthRow
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.dialog.DateSelection
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ResultEffect

/**
 * About you as an expandable category: one row per question, the question as the headline and the
 * current answer beneath it, tapping a row opening its answers.
 *
 * Every question starts at *Not answered* and can be returned to it. Defaulting to the first real
 * option would put "Never" against alcohol for someone who has never opened this screen, and the
 * record would then assert something the user never said.
 */
@Composable
fun MedicalAboutYouSection(
    backStack: NavBackStack<Route>,
    viewModel: MedicalViewModel,
    isExpanded: Boolean,
    onToggle: () -> Unit,
) {
    val profile by viewModel.profile.collectAsState()
    val answers by viewModel.profileAnswers.collectAsState()

    // The due-date picker posts back through the nav result registry; applying it here keeps the
    // result next to the row that asked for it.
    ResultEffect<DateSelection>(ABOUT_YOU_DUE_DATE_KEY) { picked ->
        viewModel.setPregnancyStatus(profile.pregnancyStatus, picked.date)
    }

    MedicalAboutYouContent(
        profile = profile,
        answers = answers,
        isExpanded = isExpanded,
        onToggle = onToggle,
        onPregnancyClick = { backStack.add(Route.PregnancyStatusDialog) },
        onDueDateClick = {
            backStack.add(
                Route.MedicalDatePicker(
                    ABOUT_YOU_DUE_DATE_KEY,
                    profile.dueDate?.toLocalDate() ?: today(),
                    allowClear = true,
                ),
            )
        },
        onSmokingClick = { backStack.add(Route.SmokingStatusDialog) },
        onSocialClick = { loinc -> backStack.add(Route.SocialHistoryAnswerDialog(loinc)) },
    )
}

@Composable
internal fun MedicalAboutYouContent(
    profile: com.vayunmathur.health.data.HealthProfile,
    answers: Map<String, com.vayunmathur.health.data.ProfileAnswer>,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    onPregnancyClick: () -> Unit,
    onDueDateClick: () -> Unit,
    onSmokingClick: () -> Unit,
    onSocialClick: (String) -> Unit,
) {
    val rows = buildList {
        add(
            AboutYouRow(
                headline = stringResource(R.string.about_you_pregnancy_question),
                supporting = stringResource(profile.pregnancyStatus.labelRes()),
                onClick = onPregnancyClick,
            ),
        )
        if (profile.pregnancyStatus == PregnancyStatus.Pregnant) {
            add(
                AboutYouRow(
                    headline = stringResource(R.string.field_due_date),
                    supporting = profile.dueDate?.let { medicalDateString(it) }
                        ?: stringResource(R.string.not_recorded),
                    onClick = onDueDateClick,
                ),
            )
        }
        add(
            AboutYouRow(
                headline = stringResource(R.string.about_you_smoking_question),
                supporting = stringResource(profile.smokingStatus.labelRes()),
                onClick = onSmokingClick,
            ),
        )
        SocialHistoryQuestions.ALL.forEach { question ->
            val selected = question.answers
                .firstOrNull { it.code == answers[question.loinc]?.answerCode }
            add(
                AboutYouRow(
                    headline = stringResource(question.titleRes),
                    supporting = selected?.let { stringResource(it.labelRes) }
                        ?: stringResource(R.string.not_answered),
                    onClick = { onSocialClick(question.loinc) },
                ),
            )
        }
    }

    MedicalCategoryGroup(
        title = stringResource(R.string.about_you),
        icon = { modifier, tint -> IconPerson(modifier, tint) },
        isExpanded = isExpanded,
        onToggle = onToggle,
        itemCount = rows.size,
    ) { index ->
        val row = rows[index]
        HealthRow(
            headline = row.headline,
            supporting = row.supporting,
            leadingIcon = { modifier, tint -> IconPerson(modifier, tint) },
            leadingTint = HealthColors.Medical,
            onClick = row.onClick,
        )
    }
}

/** One question and its current answer, and what tapping it opens. */
private data class AboutYouRow(
    val headline: String,
    val supporting: String,
    val onClick: () -> Unit,
)

internal fun PregnancyStatus.labelRes() = when (this) {
    PregnancyStatus.Unknown -> R.string.answer_unknown
    PregnancyStatus.Pregnant -> R.string.pregnancy_pregnant
    PregnancyStatus.NotPregnant -> R.string.pregnancy_not_pregnant
}

internal fun SmokingStatus.labelRes() = when (this) {
    SmokingStatus.Unknown -> R.string.answer_unknown
    SmokingStatus.Never -> R.string.smoking_never
    SmokingStatus.Former -> R.string.smoking_former
    SmokingStatus.Current -> R.string.smoking_current
}

/** The nav result key for the due-date picker opened from the About you rows. */
internal const val ABOUT_YOU_DUE_DATE_KEY = "about-you/due-date"

/** The expandable-group key for the About you category. */
internal const val CATEGORY_ABOUT_YOU = "about-you"
