package com.vayunmathur.games.solitaire.ui

import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.data.DrawMode
import com.vayunmathur.games.solitaire.data.FOUNDATION_COUNT
import com.vayunmathur.games.solitaire.data.FREECELL_COUNT
import com.vayunmathur.games.solitaire.data.FREECELL_TABLEAU_COUNT
import com.vayunmathur.games.solitaire.data.FreeCellState
import com.vayunmathur.games.solitaire.data.GameConfig
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.KLONDIKE_TABLEAU_COUNT
import com.vayunmathur.games.solitaire.data.KlondikeDifficulty
import com.vayunmathur.games.solitaire.data.KlondikeState
import com.vayunmathur.games.solitaire.data.PYRAMID_ROWS
import com.vayunmathur.games.solitaire.data.PyramidState
import com.vayunmathur.games.solitaire.data.Rank
import com.vayunmathur.games.solitaire.data.SPIDER_TABLEAU_COUNT
import com.vayunmathur.games.solitaire.data.SolitaireUiState
import com.vayunmathur.games.solitaire.data.SpiderState
import com.vayunmathur.games.solitaire.data.Suit
import com.vayunmathur.games.solitaire.data.TableauPile
import com.vayunmathur.games.solitaire.data.createDeck
import com.vayunmathur.games.solitaire.data.redeals
import com.vayunmathur.games.solitaire.domain.SolvableDeals

/**
 * Deterministic, deck-valid board fixtures for Solitaire E2E tests.
 *
 * Every fixture satisfies [com.vayunmathur.games.solitaire.data.SolitaireDeckValidation] so
 * [com.vayunmathur.games.solitaire.data.SolitaireProgressCodec] decodes it without fallback,
 * using fixed card layouts and fixed seeds (no wall-clock or unseeded randomness).
 */
internal object SolitaireE2eFixtures {
    private const val FIXED_SEED = 42L

    private fun suitRun(
        suit: Suit,
        fromRank: Rank = Rank.ACE,
        toRank: Rank = Rank.KING,
    ): List<Card> =
        Rank.entries
            .filter { it.value in fromRank.value..toRank.value }
            .map { Card(suit, it) }

    /** Klondike fixture with [stockCards] in stock and the rest of the 52-card deck on tableau. */
    fun klondikeStockFixture(
        stockCards: List<Card>,
        drawMode: DrawMode,
        difficulty: KlondikeDifficulty,
    ): SolitaireUiState {
        val remaining = createDeck().filterNot { it in stockCards }
        val piles = distributeToKlondikeTableau(remaining)
        val config = GameConfig(drawMode = drawMode, klondikeDifficulty = difficulty)
        return SolitaireUiState(
            gameMode = GameMode.KLONDIKE,
            klondike =
                KlondikeState(
                    stock = stockCards,
                    waste = emptyList(),
                    tableauPiles = piles,
                    foundations = List(FOUNDATION_COUNT) { emptyList() },
                    drawMode = drawMode,
                    difficulty = difficulty,
                    redealsRemaining = difficulty.redeals(),
                    variant = SolvableDeals.variant(GameMode.KLONDIKE, config),
                    seed = FIXED_SEED,
                ),
        )
    }

    /**
     * Klondike fixture where column 0 has `Ace of Hearts` face up over face-down `Five of Diamonds`,
     * and waste holds `Six of Clubs` which legally auto-moves onto column 1's `Seven of Hearts`.
     */
    fun klondikeTapAndFlipFixture(): SolitaireUiState {
        val aceHearts = Card(Suit.HEARTS, Rank.ACE)
        val fiveDiamonds = Card(Suit.DIAMONDS, Rank.FIVE)
        val sixClubs = Card(Suit.CLUBS, Rank.SIX)
        val sevenHearts = Card(Suit.HEARTS, Rank.SEVEN)
        val reserved = setOf(aceHearts, fiveDiamonds, sixClubs, sevenHearts)
        val rest = createDeck().filterNot { it in reserved }
        val piles =
            listOf(
                TableauPile(faceDown = listOf(fiveDiamonds), faceUp = listOf(aceHearts)),
                TableauPile(faceDown = emptyList(), faceUp = listOf(sevenHearts)),
                TableauPile(faceDown = rest.subList(0, 4), faceUp = listOf(rest[4])),
                TableauPile(faceDown = rest.subList(5, 9), faceUp = listOf(rest[9])),
                TableauPile(faceDown = rest.subList(10, 14), faceUp = listOf(rest[14])),
                TableauPile(faceDown = rest.subList(15, 19), faceUp = listOf(rest[19])),
                TableauPile(faceDown = rest.subList(20, 24), faceUp = listOf(rest[24])),
            )
        val stock = rest.subList(25, rest.size)
        val config = GameConfig(drawMode = DrawMode.DRAW_ONE, klondikeDifficulty = KlondikeDifficulty.REGULAR)
        return SolitaireUiState(
            gameMode = GameMode.KLONDIKE,
            klondike =
                KlondikeState(
                    stock = stock,
                    waste = listOf(sixClubs),
                    tableauPiles = piles,
                    foundations = List(FOUNDATION_COUNT) { emptyList() },
                    drawMode = config.drawMode,
                    difficulty = config.klondikeDifficulty,
                    redealsRemaining = config.klondikeDifficulty.redeals(),
                    variant = SolvableDeals.variant(GameMode.KLONDIKE, config),
                    seed = FIXED_SEED,
                ),
        )
    }

    /**
     * Klondike auto-complete fixture: zero face-down cards, foundations built up to [foundationMaxRank],
     * remaining higher cards placed face-up in descending order (lowest rank exposed on top) across
     * columns 0..3 so [com.vayunmathur.games.solitaire.platform.canKlondikeAutoComplete] is true.
     */
    fun klondikeAutoCompleteFixture(foundationMaxRank: Rank): SolitaireUiState {
        val foundations =
            Suit.entries.map { suit ->
                suitRun(suit, Rank.ACE, foundationMaxRank)
            }
        val piles =
            List(KLONDIKE_TABLEAU_COUNT) { col ->
                if (col < Suit.entries.size) {
                    val suit = Suit.entries[col]
                    val remaining =
                        Rank.entries
                            .filter { it.value > foundationMaxRank.value }
                            .sortedByDescending { it.value }
                            .map { Card(suit, it) }
                    TableauPile(faceDown = emptyList(), faceUp = remaining)
                } else {
                    TableauPile()
                }
            }
        val config = GameConfig(drawMode = DrawMode.DRAW_ONE, klondikeDifficulty = KlondikeDifficulty.REGULAR)
        return SolitaireUiState(
            gameMode = GameMode.KLONDIKE,
            klondike =
                KlondikeState(
                    stock = emptyList(),
                    waste = emptyList(),
                    tableauPiles = piles,
                    foundations = foundations,
                    drawMode = config.drawMode,
                    difficulty = config.klondikeDifficulty,
                    redealsRemaining = config.klondikeDifficulty.redeals(),
                    variant = SolvableDeals.variant(GameMode.KLONDIKE, config),
                    seed = FIXED_SEED,
                    elapsedSeconds = 12,
                ),
        )
    }

    /**
     * 4-suit Spider fixture with 6 suits already completed (26 cards left): 10 cards in 1 stock group
     * and 16 cards on the tableau. When [leaveEmptyColumn] is true, column 9 is empty (blocking stock deals).
     */
    fun spiderStockDealFixture(leaveEmptyColumn: Boolean): SolitaireUiState {
        val stockGroup = suitRun(Suit.DIAMONDS, Rank.ACE, Rank.TEN)
        val tableauCards = suitRun(Suit.SPADES) + suitRun(Suit.HEARTS, Rank.ACE, Rank.THREE)
        val piles =
            if (leaveEmptyColumn) {
                listOf(
                    TableauPile(listOf(tableauCards[0]), listOf(tableauCards[1])),
                    TableauPile(listOf(tableauCards[2]), listOf(tableauCards[3])),
                    TableauPile(listOf(tableauCards[4]), listOf(tableauCards[5])),
                    TableauPile(listOf(tableauCards[6]), listOf(tableauCards[7])),
                    TableauPile(listOf(tableauCards[8]), listOf(tableauCards[9])),
                    TableauPile(listOf(tableauCards[10]), listOf(tableauCards[11])),
                    TableauPile(listOf(tableauCards[12]), listOf(tableauCards[13])),
                    TableauPile(emptyList(), listOf(tableauCards[14])),
                    TableauPile(emptyList(), listOf(tableauCards[15])),
                    TableauPile(),
                )
            } else {
                listOf(
                    TableauPile(listOf(tableauCards[0]), listOf(tableauCards[1])),
                    TableauPile(listOf(tableauCards[2]), listOf(tableauCards[3])),
                    TableauPile(listOf(tableauCards[4]), listOf(tableauCards[5])),
                    TableauPile(listOf(tableauCards[6]), listOf(tableauCards[7])),
                    TableauPile(listOf(tableauCards[8]), listOf(tableauCards[9])),
                    TableauPile(listOf(tableauCards[10]), listOf(tableauCards[11])),
                    TableauPile(emptyList(), listOf(tableauCards[12])),
                    TableauPile(emptyList(), listOf(tableauCards[13])),
                    TableauPile(emptyList(), listOf(tableauCards[14])),
                    TableauPile(emptyList(), listOf(tableauCards[15])),
                )
            }
        val config = GameConfig(spiderSuits = 4)
        return SolitaireUiState(
            gameMode = GameMode.SPIDER,
            spider =
                SpiderState(
                    tableauPiles = piles,
                    stockGroups = listOf(stockGroup),
                    suitCount = 4,
                    variant = SolvableDeals.variant(GameMode.SPIDER, config),
                    completedSuits = 6,
                    seed = FIXED_SEED,
                ),
        )
    }

    /**
     * 4-suit Spider fixture at 6/8 completed suits: column 0 holds K♥..2♥ face up, column 1 holds A♥ face up.
     * Dragging A♥ onto 2♥ completes the 7th suit without winning yet.
     */
    fun spiderOneDragToCompleteSuitFixture(): SolitaireUiState {
        val heartsKToTwo = suitRun(Suit.HEARTS, Rank.TWO, Rank.KING).reversed()
        val spadesKToTwo = suitRun(Suit.SPADES, Rank.TWO, Rank.KING).reversed()
        val piles =
            List(SPIDER_TABLEAU_COUNT) { col ->
                when (col) {
                    0 -> TableauPile(faceDown = emptyList(), faceUp = heartsKToTwo)
                    1 -> TableauPile(faceDown = emptyList(), faceUp = listOf(Card(Suit.HEARTS, Rank.ACE)))
                    2 -> TableauPile(faceDown = spadesKToTwo, faceUp = listOf(Card(Suit.SPADES, Rank.ACE)))
                    else -> TableauPile()
                }
            }
        val config = GameConfig(spiderSuits = 4)
        return SolitaireUiState(
            gameMode = GameMode.SPIDER,
            spider =
                SpiderState(
                    tableauPiles = piles,
                    stockGroups = emptyList(),
                    suitCount = 4,
                    variant = SolvableDeals.variant(GameMode.SPIDER, config),
                    completedSuits = 6,
                    seed = FIXED_SEED,
                ),
        )
    }

    /**
     * 1-suit Spider fixture at 7/8 completed suits: column 0 holds K♠..2♠ face up, column 1 holds A♠ face up.
     * Dragging A♠ onto 2♠ completes the 8th suit and wins the game.
     */
    fun spiderOneDragToWinFixture(): SolitaireUiState {
        val spadesKToTwo = suitRun(Suit.SPADES, Rank.TWO, Rank.KING).reversed()
        val piles =
            List(SPIDER_TABLEAU_COUNT) { col ->
                when (col) {
                    0 -> TableauPile(faceDown = emptyList(), faceUp = spadesKToTwo)
                    1 -> TableauPile(faceDown = emptyList(), faceUp = listOf(Card(Suit.SPADES, Rank.ACE)))
                    else -> TableauPile()
                }
            }
        val config = GameConfig(spiderSuits = 1)
        return SolitaireUiState(
            gameMode = GameMode.SPIDER,
            spider =
                SpiderState(
                    tableauPiles = piles,
                    stockGroups = emptyList(),
                    suitCount = 1,
                    variant = SolvableDeals.variant(GameMode.SPIDER, config),
                    completedSuits = 7,
                    seed = FIXED_SEED,
                    elapsedSeconds = 25,
                ),
        )
    }

    /**
     * FreeCell fixture with all 8 columns non-empty, 4 empty free cells, 4 empty foundations:
     * column 0 ends in `Ace of Hearts` (tapping moves to Hearts foundation) and column 1 ends in
     * `King of Spades` (tapping moves to Empty free cell 1 because no column is empty).
     */
    fun freeCellFoundationAndCellMoveFixture(): SolitaireUiState {
        val aceHearts = Card(Suit.HEARTS, Rank.ACE)
        val kingSpades = Card(Suit.SPADES, Rank.KING)
        val others = createDeck().filterNot { it == aceHearts || it == kingSpades }
        val buckets = List(FREECELL_TABLEAU_COUNT) { mutableListOf<Card>() }
        others.forEachIndexed { idx, card -> buckets[idx % FREECELL_TABLEAU_COUNT].add(card) }
        buckets[0].add(aceHearts)
        buckets[1].add(kingSpades)
        return SolitaireUiState(
            gameMode = GameMode.FREECELL,
            freeCell =
                FreeCellState(
                    tableauPiles = buckets.map { it.toList() },
                    freeCells = List(FREECELL_COUNT) { null },
                    foundations = List(FOUNDATION_COUNT) { emptyList() },
                    variant = SolvableDeals.variant(GameMode.FREECELL, GameConfig()),
                    seed = FIXED_SEED,
                ),
        )
    }

    /** FreeCell fixture 1 tap away from winning: 51 cards on foundations and `King of Clubs` on column 0. */
    fun freeCellOneTapToWinFixture(): SolitaireUiState {
        val foundations =
            listOf(
                suitRun(Suit.HEARTS),
                suitRun(Suit.DIAMONDS),
                suitRun(Suit.SPADES),
                suitRun(Suit.CLUBS, Rank.ACE, Rank.QUEEN),
            )
        val piles =
            List(FREECELL_TABLEAU_COUNT) { col ->
                if (col == 0) listOf(Card(Suit.CLUBS, Rank.KING)) else emptyList()
            }
        return SolitaireUiState(
            gameMode = GameMode.FREECELL,
            freeCell =
                FreeCellState(
                    tableauPiles = piles,
                    freeCells = List(FREECELL_COUNT) { null },
                    foundations = foundations,
                    variant = SolvableDeals.variant(GameMode.FREECELL, GameConfig()),
                    seed = FIXED_SEED,
                    elapsedSeconds = 18,
                ),
        )
    }

    /**
     * Pyramid fixture with bottom row (row 6) holding exposed `King of Hearts` (col 0), `Queen of Spades`
     * (col 1), `Ace of Clubs` (col 2), plus [stockCards] in stock.
     */
    fun pyramidPlayableFixture(
        relaxed: Boolean,
        stockCards: List<Card>,
    ): SolitaireUiState {
        val kingHearts = Card(Suit.HEARTS, Rank.KING)
        val queenSpades = Card(Suit.SPADES, Rank.QUEEN)
        val aceClubs = Card(Suit.CLUBS, Rank.ACE)
        val reserved = (listOf(kingHearts, queenSpades, aceClubs) + stockCards).toSet()
        val fillers = createDeck().filterNot { it in reserved }
        var fillerIdx = 0
        val rows =
            List(PYRAMID_ROWS) { r ->
                List(r + 1) { c ->
                    when {
                        r == 6 && c == 0 -> kingHearts
                        r == 6 && c == 1 -> queenSpades
                        r == 6 && c == 2 -> aceClubs
                        else -> fillers[fillerIdx++]
                    }
                }
            }
        val config = GameConfig(relaxed = relaxed)
        return SolitaireUiState(
            gameMode = GameMode.PYRAMID,
            pyramid =
                PyramidState(
                    pyramid = rows,
                    stock = stockCards,
                    waste = emptyList(),
                    relaxed = relaxed,
                    variant = SolvableDeals.variant(GameMode.PYRAMID, config),
                    seed = FIXED_SEED,
                ),
        )
    }

    /** Pyramid fixture 1 tap away from winning: only the apex `King of Spades` at (0, 0) remains. */
    fun pyramidOneTapToWinFixture(): SolitaireUiState {
        val rows =
            List(PYRAMID_ROWS) { r ->
                List(r + 1) { c ->
                    if (r == 0 && c == 0) Card(Suit.SPADES, Rank.KING) else null
                }
            }
        val config = GameConfig(relaxed = false)
        return SolitaireUiState(
            gameMode = GameMode.PYRAMID,
            pyramid =
                PyramidState(
                    pyramid = rows,
                    stock = emptyList(),
                    waste = emptyList(),
                    relaxed = false,
                    variant = SolvableDeals.variant(GameMode.PYRAMID, config),
                    seed = FIXED_SEED,
                    elapsedSeconds = 9,
                ),
        )
    }

    private fun distributeToKlondikeTableau(cards: List<Card>): List<TableauPile> {
        val perColumn = cards.size / KLONDIKE_TABLEAU_COUNT
        val extra = cards.size % KLONDIKE_TABLEAU_COUNT
        var cursor = 0
        return List(KLONDIKE_TABLEAU_COUNT) { col ->
            val count = perColumn + if (col < extra) 1 else 0
            val slice = cards.subList(cursor, cursor + count)
            cursor += count
            if (slice.isEmpty()) {
                TableauPile()
            } else {
                TableauPile(faceDown = slice.dropLast(1), faceUp = listOf(slice.last()))
            }
        }
    }
}
