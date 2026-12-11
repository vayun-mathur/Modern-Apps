package com.vayunmathur.games.solitaire.data

/**
 * Physical deck integrity checks for decoded [SolitaireUiState] snapshots.
 *
 * A card count alone is not a deck: a corrupted save can still total 52 (or 104) cards while
 * duplicating one card and dropping another, which no legal game can contain and which may be
 * unwinnable. These checks verify the remaining cards can come from the mode's physical deck.
 */
internal object SolitaireDeckValidation {
    private const val DECK_CARDS = 52
    private const val SPIDER_CARDS = 104
    private val SPIDER_VALID_SUIT_COUNTS = setOf(1, 2, 4)

    fun isValidKlondike(s: KlondikeState): Boolean {
        val cards =
            s.stock + s.waste + s.foundations.flatten() +
                s.tableauPiles.flatMap { it.faceDown + it.faceUp }
        return cards.size == DECK_CARDS &&
            isSingleDeck(cards) &&
            s.moveCount >= 0 &&
            s.elapsedSeconds >= 0
    }

    fun isValidFreeCell(s: FreeCellState): Boolean {
        val cards = s.tableauPiles.flatten() + s.freeCells.filterNotNull() + s.foundations.flatten()
        return cards.size == DECK_CARDS &&
            isSingleDeck(cards) &&
            s.moveCount >= 0 &&
            s.elapsedSeconds >= 0
    }

    fun isValidSpider(s: SpiderState): Boolean {
        if (s.suitCount !in SPIDER_VALID_SUIT_COUNTS) return false
        val cards = s.tableauPiles.flatMap { it.faceDown + it.faceUp } + s.stockGroups.flatten()
        val total = cards.size + s.completedSuits * FULL_SUIT_SIZE
        return total == SPIDER_CARDS &&
            isPhysicalSpiderDeck(s, cards) &&
            s.moveCount >= 0 &&
            s.elapsedSeconds >= 0
    }

    fun isValidPyramid(s: PyramidState): Boolean {
        val cards = s.pyramid.flatten().filterNotNull() + s.stock + s.waste
        return cards.size in 1..DECK_CARDS &&
            isSingleDeck(cards) &&
            s.moveCount >= 0 &&
            s.elapsedSeconds >= 0
    }

    private fun isSingleDeck(cards: List<Card>): Boolean = cards.size == cards.toSet().size

    private fun isPhysicalSpiderDeck(
        s: SpiderState,
        cards: List<Card>,
    ): Boolean {
        val suits =
            when (s.suitCount) {
                1 -> listOf(Suit.SPADES)
                2 -> listOf(Suit.SPADES, Suit.HEARTS)
                else -> Suit.entries
            }
        val copiesPerCard = SPIDER_CARDS / (suits.size * Rank.entries.size)
        return s.completedSuits in 0..TOTAL_SPIDER_SUITS &&
            cards.all { it.suit in suits } &&
            cards
                .groupingBy { it }
                .eachCount()
                .values
                .all { it <= copiesPerCard }
    }
}
