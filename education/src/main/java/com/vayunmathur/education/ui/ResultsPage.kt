package com.vayunmathur.education.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Scaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.education.Route
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.util.NavBackStack
import androidx.compose.ui.res.stringResource
import com.vayunmathur.education.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultsPage(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
    total: Int,
    correct: Int,
    stars: Int,
) {
    val learner by viewModel.learner.collectAsStateWithLifecycle()

    ResultsContent(
        backStack = backStack,
        correct = correct,
        total = total,
        stars = stars,
        streak = learner?.let { viewModel.currentStreak(it) },
        onKeepGoing = { backStack.pop() },
        onHome = { backStack.reset(Route.Home) },
    )
}

/** Stateless results content: the route entry supplies the score and callbacks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ResultsContent(
    backStack: NavBackStack<Route>,
    correct: Int,
    total: Int,
    stars: Int,
    streak: Int?,
    onKeepGoing: () -> Unit,
    onHome: () -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.results),
        backStack = backStack,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) {
            StarRow(stars)
            Text(
                stringResource(R.string.correct, correct, total),
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                encouragement(stars),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.primary,
            )
            streak?.let { StreakChip(it) }

            Button(
                onClick = onKeepGoing,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.keep_going)) }
            OutlinedButton(
                onClick = onHome,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.home)) }
        }
    }

}

private fun encouragement(stars: Int): String = when (stars) {
    3 -> "Perfect! You mastered this."
    2 -> "Great work!"
    1 -> "Good effort — keep going!"
    else -> "Keep practicing — you've got this!"
}
