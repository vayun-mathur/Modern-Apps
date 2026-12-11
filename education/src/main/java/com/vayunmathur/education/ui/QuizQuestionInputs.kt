package com.vayunmathur.education.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.education.R
import com.vayunmathur.education.domain.Answer
import com.vayunmathur.education.domain.ChoiceAnswer
import com.vayunmathur.education.domain.MatchingQuestion
import com.vayunmathur.education.domain.MultiChoiceAnswer
import com.vayunmathur.education.domain.MultipleChoiceQuestion
import com.vayunmathur.education.domain.MultipleSelectQuestion
import com.vayunmathur.education.domain.NumericAnswer
import com.vayunmathur.education.domain.NumericQuestion
import com.vayunmathur.education.domain.OrderingQuestion
import com.vayunmathur.education.domain.Question
import com.vayunmathur.education.domain.ShortTextQuestion
import com.vayunmathur.education.domain.TextAnswer
import com.vayunmathur.education.domain.TraceAnswer
import com.vayunmathur.education.domain.TracingQuestion
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.Text

internal val intStateListSaver =
    listSaver<SnapshotStateList<Int>, Int>(
        save = { it.toList() },
        restore = { it.toMutableStateList() },
    )

/**
 * Renders the appropriate input for [question], reporting answers via [onAnswer].
 *
 * [answer] is what has already been recorded for this question; an input uses it to seed
 * its own selection state so a question that is being re-shown — or a preview of a quiz
 * mid-attempt — comes up with the learner's choice still highlighted.
 */
@Composable
internal fun QuestionInput(
    question: Question,
    answer: Answer?,
    enabled: Boolean,
    onAnswer: (Answer?) -> Unit,
) {
    when (question) {
        is MultipleChoiceQuestion -> MultipleChoiceInput(question, answer, enabled, onAnswer)
        is MultipleSelectQuestion -> MultipleSelectInput(question, answer, enabled, onAnswer)
        is NumericQuestion -> NumericInput(question, answer, enabled, onAnswer)
        is ShortTextQuestion -> ShortTextInput(answer, enabled, onAnswer)
        is OrderingQuestion -> OrderingInput(question, answer, enabled, onAnswer)
        is MatchingQuestion -> MatchingInput(question, answer, enabled, onAnswer)
        is TracingQuestion ->
            TracingCanvas(
                glyph = question.glyph,
                enabled = enabled,
                onTraced = { onAnswer(TraceAnswer) },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(240.dp),
            )
    }
}

@Composable
private fun MultipleChoiceInput(
    question: MultipleChoiceQuestion,
    answer: Answer?,
    enabled: Boolean,
    onAnswer: (Answer?) -> Unit,
) {
    var selected by rememberSaveable { mutableIntStateOf((answer as? ChoiceAnswer)?.index ?: -1) }
    Column {
        question.choices.forEachIndexed { i, choice ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = selected == i,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = {
                            selected = i
                            onAnswer(ChoiceAnswer(i))
                        },
                    ).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected == i, onClick = null, enabled = enabled)
                Text(
                    choice.text,
                    Modifier
                        .weight(1f)
                        .padding(start = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun MultipleSelectInput(
    question: MultipleSelectQuestion,
    answer: Answer?,
    enabled: Boolean,
    onAnswer: (Answer?) -> Unit,
) {
    val selected =
        rememberSaveable(saver = intStateListSaver) {
            ((answer as? MultiChoiceAnswer)?.indices?.toList() ?: emptyList()).toMutableStateList()
        }
    Column {
        question.choices.forEachIndexed { i, choice ->
            val isChecked = i in selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = isChecked,
                        enabled = enabled,
                        role = Role.Checkbox,
                        onValueChange = {
                            if (it) selected.add(i) else selected.remove(i)
                            onAnswer(if (selected.isEmpty()) null else MultiChoiceAnswer(selected.toSet()))
                        },
                    ).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = isChecked, onCheckedChange = null, enabled = enabled)
                Text(
                    choice.text,
                    Modifier
                        .weight(1f)
                        .padding(start = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun NumericInput(
    question: NumericQuestion,
    answer: Answer?,
    enabled: Boolean,
    onAnswer: (Answer?) -> Unit,
) {
    var text by rememberSaveable {
        mutableStateOf((answer as? NumericAnswer)?.value?.toString().orEmpty())
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onAnswer(
                it
                    .trim()
                    .toDoubleOrNull()
                    ?.takeIf { v -> v.isFinite() }
                    ?.let { v -> NumericAnswer(v) },
            )
        },
        enabled = enabled,
        singleLine = true,
        label = {
            Text(
                question.unit?.let { stringResource(R.string.answer_1, it) }
                    ?: stringResource(R.string.answer),
            )
        },
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done,
            ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ShortTextInput(
    answer: Answer?,
    enabled: Boolean,
    onAnswer: (Answer?) -> Unit,
) {
    var text by rememberSaveable {
        mutableStateOf((answer as? TextAnswer)?.text.orEmpty())
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            val trimmed = it.trim()
            onAnswer(if (trimmed.isEmpty()) null else TextAnswer(trimmed))
        },
        enabled = enabled,
        singleLine = true,
        label = { Text(stringResource(R.string.answer)) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth(),
    )
}
