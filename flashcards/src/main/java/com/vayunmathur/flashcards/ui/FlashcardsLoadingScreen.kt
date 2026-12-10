package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd

/**
 * Startup loading screen for `Route.Loading`: keeps the home deck-list chrome
 * (top app bar and add-deck FAB, inside the tabbed bottom navigation host)
 * visible with the scaffold's pull-to-refresh indicator while Room emits the
 * initial decks and cards, leaving the content area clean with no empty state.
 */
@Composable
fun FlashcardsLoadingScreen(
    onAddDeck: () -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.app_name),
        floatingActionButton = {
            FloatingActionButton(onClick = onAddDeck) { IconAdd() }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) { paddingValues ->
        Box(Modifier.fillMaxSize().padding(paddingValues))
    }
}
