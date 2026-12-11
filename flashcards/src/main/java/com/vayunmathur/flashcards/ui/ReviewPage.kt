package com.vayunmathur.flashcards.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.flashcards.Route
import com.vayunmathur.flashcards.domain.Grade
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.flashcards.platform.gradeCurrentImpl
import com.vayunmathur.flashcards.platform.speakImpl
import com.vayunmathur.flashcards.platform.startSessionImpl
import com.vayunmathur.flashcards.platform.stopSpeakingImpl
import com.vayunmathur.flashcards.platform.suspendCurrentCardImpl
import com.vayunmathur.flashcards.platform.undoReviewImpl
import com.vayunmathur.library.util.NavBackStack

/** Binds an in-memory review session over [deckId] to the stateless [ReviewScreen]. */
@Composable
fun ReviewPage(
    backStack: NavBackStack<Route>,
    viewModel: FlashcardsViewModel,
    deckId: Long,
    mode: Int = 0,
    count: Int = 20,
    daysAhead: Int = 3,
    tags: List<String> = emptyList(),
) {
    LaunchedEffect(deckId, mode, count, daysAhead, tags) {
        val params = StudyParams(
            mode = StudyMode.entries.getOrElse(mode) { StudyMode.DUE },
            count = count,
            daysAhead = daysAhead,
        )
        viewModel.startSessionImpl(deckId, params, tags.toSet())
    }
    DisposableEffect(viewModel) {
        onDispose { viewModel.stopSpeakingImpl() }
    }
    val state by viewModel.review.collectAsStateWithLifecycle()
    val actions = remember(backStack, viewModel) {
        object : ReviewActions {
            override fun back() { backStack.pop() }
            override fun grade(grade: Grade) { viewModel.gradeCurrentImpl(grade) }
            override fun undo() { viewModel.undoReviewImpl() }
            override fun suspend() { viewModel.suspendCurrentCardImpl() }
            override fun speak(text: String) { viewModel.speakImpl(text) }
        }
    }

    ReviewScreen(
        state = state,
        actions = actions,
    )
}
