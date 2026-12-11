package com.vayunmathur.games.solitaire.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.games.solitaire.data.CardColorScheme
import com.vayunmathur.library.ui.SettingsPage
import com.vayunmathur.library.ui.R as UiR

@Composable
fun SettingsScreen(
    cardColorScheme: CardColorScheme,
    onCardColorSchemeChange: (CardColorScheme) -> Unit,
    onBack: () -> Unit,
) {
    // Pre-resolved because Choice's `label` is a plain lambda, not composable.
    val schemeLabels =
        mapOf(
            CardColorScheme.TWO_COLOUR to stringResource(R.string.card_colors_two),
            CardColorScheme.FOUR_COLOUR to stringResource(R.string.card_colors_four),
        )
    SettingsPage(
        title = stringResource(UiR.string.settings),
        onNavigateBack = onBack,
    ) {
        Section {
            Choice(
                title = stringResource(R.string.card_colors),
                selected = cardColorScheme,
                options = CardColorScheme.entries,
                label = { schemeLabels[it] ?: it.name },
                onSelect = onCardColorSchemeChange,
            )
        }
    }
}
