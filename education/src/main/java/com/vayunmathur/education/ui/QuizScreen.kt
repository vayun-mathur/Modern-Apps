package com.vayunmathur.education.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.education.R
import com.vayunmathur.education.domain.Answer
import com.vayunmathur.education.domain.isCorrect
import com.vayunmathur.education.platform.QuizActions
import com.vayunmathur.education.platform.QuizUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/**
 * The Scholar quiz, with no dependency on the ViewModel or the back stack so it can be
 * rendered from a `@Preview` — see `src/screenshotTest`, which is where the store listing
 * images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuizScreen(
    state: QuizUiState,
    actions: QuizActions,
    /**
     * Seeds for the screen's own UI-only state (which question is showing, whether it has
     * been checked, what has been answered so far). The app always takes the defaults;
     * previews set them so a mid-quiz moment can be captured without driving the UI there.
     */
    initialIndex: Int = 0,
    initialChecked: Boolean = false,
    initialAnswers: Map<String, Answer?> = emptyMap(),
) {
    val questions = state.questions
    val questionKeys = remember(questions) { questions.map { it.id } }

    val answers =
        rememberSaveable(questionKeys, saver = answerMapSaver()) {
            mutableStateMapOfAnswers().apply { putAll(initialAnswers) }
        }
    var index by rememberSaveable(questionKeys) { mutableIntStateOf(initialIndex) }
    var checked by rememberSaveable(questionKeys) { mutableStateOf(initialChecked) }
    var hintsShown by rememberSaveable(questionKeys) { mutableIntStateOf(0) }

    if (questions.isEmpty()) {
        AppScaffold(
            title = state.title,
            onNavigateBack = { actions.navigateUp() },
        ) { padding ->
            MissingContent(padding, stringResource(R.string.this_exercise_has_no_questions_yet))
        }
        return
    }

    val safeIndex = index.coerceIn(0, questions.lastIndex)
    val question = questions[safeIndex]
    val currentAnswer = answers[question.id]

    DetailScaffold(
        title = state.title,
        onNavigateBack = { actions.navigateUp() },
    ) {
        LinearProgressIndicator(
            progress = { (safeIndex + 1f) / questions.size },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            stringResource(R.string.question_of, safeIndex + 1, questions.size),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(question.prompt.text, style = MaterialTheme.typography.headlineSmall)

        key(question.id) {
            QuestionInput(
                question = question,
                answer = currentAnswer,
                enabled = !checked,
                onAnswer = { answers[question.id] = it },
            )
        }

        // Hints (progressive)
        if (!checked && question.hints.isNotEmpty()) {
            question.hints.take(hintsShown).forEach { hint ->
                Text("💡 $hint", style = MaterialTheme.typography.bodyMedium)
            }
            if (hintsShown < question.hints.size) {
                TextButton(onClick = { hintsShown++ }) { Text(stringResource(R.string.show_a_hint)) }
            }
        }

        if (checked) {
            FeedbackCard(
                correct = question.isCorrect(currentAnswer),
                explanation = question.explanation,
            )
        }

        if (!checked) {
            Button(
                onClick = { checked = true },
                enabled = currentAnswer != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.check)) }
        } else if (safeIndex < questions.lastIndex) {
            Button(
                onClick = {
                    index = safeIndex + 1
                    checked = false
                    hintsShown = 0
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.next)) }
        } else {
            Button(
                onClick = { actions.finish(questions, answers) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.finish)) }
        }
    }
}
