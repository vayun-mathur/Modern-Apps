package com.vayunmathur.games.solitaire.data

import android.content.Context

/** Player preferences that are not part of a game's state, backed by [SolitairePrefs]. */
class SolitaireSettingsRepository(
    private val prefs: SolitairePrefs,
) {
    constructor(context: Context) : this(SolitairePrefs(context))

    fun getCardColorScheme(): CardColorScheme = prefs.getCardColorScheme()

    fun setCardColorScheme(scheme: CardColorScheme) {
        prefs.setCardColorScheme(scheme)
    }
}
