package com.vayunmathur.flashcards.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.flashcards.Route
import com.vayunmathur.flashcards.data.Deck
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.flashcards.platform.reorderDecksImpl
import com.vayunmathur.library.util.NavBackStack

/** Binds [FlashcardsViewModel] and the nav back stack to the stateless [DeckListScreen]. */
@Composable
fun DeckListPage(backStack: NavBackStack<Route>, viewModel: FlashcardsViewModel) {
    val decks by viewModel.decks.collectAsStateWithLifecycle()
    val cards by viewModel.cards.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()

    val now = System.currentTimeMillis()
    val summaries = decks.sortedBy { it.position }.map { deck ->
        val deckCards = cards.filter { it.deckId == deck.id }
        DeckSummary(
            deck = deck,
            dueCount = deckCards.count { !it.isNew && !it.isSuspended && it.dueDate <= now },
            newCount = deckCards.count { it.isNew && !it.isSuspended },
            totalCount = deckCards.size,
            mastery = FlashcardsViewModel.mastery(deckCards),
        )
    }

    val actions = remember(backStack, viewModel) {
        object : DeckListActions {
            override fun openDeck(id: Long) {
                val route = Route.CardList(id)
                // Re-tapping another deck replaces the detail instead of stacking
                // CardList on CardList.
                if (backStack.last() is Route.CardList) backStack.setLast(route) else backStack.add(route)
            }
            override fun openAddDeckDialog() { backStack.add(Route.AddDeckDialog) }
            override fun openDeleteDeckDialog(deckId: Long, deckName: String) {
                backStack.add(Route.DeleteDeckDialog(deckId, deckName))
            }
            override fun startReview(deckId: Long) { backStack.add(Route.Review(deckId)) }
            override fun reorder(decks: List<Deck>) { viewModel.reorderDecksImpl(decks) }
        }
    }

    val selectedDeckId = backStack.backStack
        .filterIsInstance<Route.CardList>()
        .lastOrNull()
        ?.deckId

    DeckListScreen(
        state = DeckListUiState(
            decks = summaries,
            hasLoaded = hasLoaded,
            selectedDeckId = selectedDeckId,
        ),
        actions = actions,
    )
}

