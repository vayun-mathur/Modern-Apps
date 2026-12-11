package com.vayunmathur.education.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.education.R
import com.vayunmathur.education.domain.Answer
import com.vayunmathur.education.domain.MatchingAnswer
import com.vayunmathur.education.domain.MatchingQuestion
import com.vayunmathur.education.domain.OrderingAnswer
import com.vayunmathur.education.domain.OrderingQuestion
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconKeyboardArrowDown
import com.vayunmathur.library.ui.IconKeyboardArrowUp
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedCard
import com.vayunmathur.library.ui.Text

/**
 * Initial display order for an ordering question: a shuffled permutation of
 * the item indices that is never the correct (identity) order, so a question
 * cannot start out already solved and score a free correct answer.
 */
internal fun shuffledOrdering(size: Int): List<Int> {
    val identity = (0 until size).toList()
    if (size <= 1) return identity
    var result = identity.shuffled()
    while (result == identity) result = identity.shuffled()
    return result
}

@Composable
internal fun OrderingInput(
    question: OrderingQuestion,
    answer: Answer?,
    enabled: Boolean,
    onAnswer: (Answer?) -> Unit,
) {
    val restored =
        (answer as? OrderingAnswer)
            ?.order
            ?.takeIf { it.size == question.items.size && it.sorted() == question.items.indices.toList() }
    // Display order holds ORIGINAL item indices; start shuffled (stable per question).
    val order =
        rememberSaveable(saver = intStateListSaver) {
            (restored ?: shuffledOrdering(question.items.size)).toMutableStateList()
        }

    fun publish() = onAnswer(OrderingAnswer(order.toList()))
    // Publish the arrangement so "Check" is enabled.
    LaunchedEffect(Unit) { publish() }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        order.forEachIndexed { pos, itemIndex ->
            val itemText = question.items.getOrNull(itemIndex).orEmpty()
            val moveUpDesc = stringResource(R.string.move_up_item, itemText)
            val moveDownDesc = stringResource(R.string.move_down_item, itemText)
            OutlinedCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        itemText,
                        Modifier
                            .weight(1f)
                            .padding(vertical = 8.dp),
                    )
                    IconButton(
                        enabled = enabled && pos > 0,
                        modifier = Modifier.semantics { contentDescription = moveUpDesc },
                        onClick = {
                            val tmp = order[pos - 1]
                            order[pos - 1] = order[pos]
                            order[pos] = tmp
                            publish()
                        },
                    ) { IconKeyboardArrowUp() }
                    IconButton(
                        enabled = enabled && pos < order.lastIndex,
                        modifier = Modifier.semantics { contentDescription = moveDownDesc },
                        onClick = {
                            val tmp = order[pos + 1]
                            order[pos + 1] = order[pos]
                            order[pos] = tmp
                            publish()
                        },
                    ) { IconKeyboardArrowDown() }
                }
            }
        }
    }
}

@Composable
internal fun MatchingInput(
    question: MatchingQuestion,
    answer: Answer?,
    enabled: Boolean,
    onAnswer: (Answer?) -> Unit,
) {
    val restored =
        (answer as? MatchingAnswer)
            ?.rightForLeft
            ?.takeIf { it.size == question.left.size }
    val chosen =
        rememberSaveable(saver = intStateListSaver) {
            (restored ?: List(question.left.size) { -1 }).toMutableStateList()
        }

    fun publish() {
        onAnswer(if (chosen.any { it < 0 }) null else MatchingAnswer(chosen.toList()))
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        question.left.forEachIndexed { i, leftText ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(leftText, Modifier.weight(1f))
                RightSelector(
                    options = question.right,
                    selectedIndex = chosen[i],
                    enabled = enabled,
                    onSelect = {
                        chosen[i] = it
                        publish()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun RightSelector(
    options: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                options.getOrNull(selectedIndex) ?: stringResource(R.string.choose),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { i, opt ->
                DropdownMenuItem(
                    text = { Text(opt) },
                    onClick = {
                        onSelect(i)
                        expanded = false
                    },
                )
            }
        }
    }
}
