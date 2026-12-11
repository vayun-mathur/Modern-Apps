package com.vayunmathur.games.solitaire.platform

import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.data.DrawMode
import com.vayunmathur.games.solitaire.data.GameConfig
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.KlondikeState
import com.vayunmathur.games.solitaire.data.Rank
import com.vayunmathur.games.solitaire.data.Suit
import com.vayunmathur.games.solitaire.data.TableauPile
import com.vayunmathur.games.solitaire.data.alternatesColorWith
import com.vayunmathur.games.solitaire.data.isOneHigherThan
import kotlinx.coroutines.flow.update

// ---- Klondike ----
// Moved from SolitaireViewModel.kt (FileLength split); behavior identical.

fun SolitaireViewModel.newKlondikeGame(config: GameConfig) = newKlondikeGameImpl(config)

fun SolitaireViewModel.klondikeMoveWasteToTableau(columnIndex: Int) = klondikeMoveWasteToTableauImpl(columnIndex)

fun SolitaireViewModel.klondikeMoveWasteToFoundation(foundationIndex: Int) =
    klondikeMoveWasteToFoundationImpl(foundationIndex)

fun SolitaireViewModel.klondikeMoveTableauToFoundation(
    fromColumn: Int,
    foundationIndex: Int,
) = klondikeMoveTableauToFoundationImpl(fromColumn, foundationIndex)

fun SolitaireViewModel.klondikeMoveTableauToTableau(
    fromColumn: Int,
    cardIndex: Int,
    toColumn: Int,
) = klondikeMoveTableauToTableauImpl(fromColumn, cardIndex, toColumn)

fun SolitaireViewModel.tryMoveByDrag(
    sourceId: String,
    dropOffset: androidx.compose.ui.geometry.Offset,
    cardSize: androidx.compose.ui.unit.IntSize = androidx.compose.ui.unit.IntSize.Zero,
): String? = tryMoveByDragImpl(sourceId, dropOffset, cardSize)

/** A new game on a solver-proven deal for [config] (see SolitaireDealSource). */
internal fun SolitaireViewModel.newKlondikeGameImpl(config: GameConfig) = startNewDeal(GameMode.KLONDIKE, config)

internal fun SolitaireViewModel.drawFromStockImpl() {
    val state = uiStateInternal.value.klondike ?: return
    if (state.isWon) return
    if (state.stock.isEmpty() && state.waste.isEmpty()) return
    if (state.stock.isEmpty()) {
        // Recycle the waste into the stock. Redeals are limited by difficulty
        // (Hard = 0, Regular = 2, Relaxed = unlimited).
        if (state.redealsRemaining <= 0) return
        saveHistory()
        uiStateInternal.update {
            it.copy(
                klondike =
                    state.copy(
                        stock = state.waste.reversed(),
                        waste = emptyList(),
                        redealsRemaining = remainingAfterRecycle(state.redealsRemaining),
                        moveCount = state.moveCount + 1,
                    ),
            )
        }
    } else {
        saveHistory()
        val drawCount = if (state.drawMode == DrawMode.DRAW_THREE) 3 else 1
        val drawn = state.stock.takeLast(drawCount).reversed()
        uiStateInternal.update {
            it.copy(
                klondike =
                    state.copy(
                        stock = state.stock.dropLast(drawCount),
                        waste = state.waste + drawn,
                        moveCount = state.moveCount + 1,
                    ),
            )
        }
    }
}

internal fun SolitaireViewModel.klondikeMoveWasteToTableauImpl(columnIndex: Int) {
    val state = uiStateInternal.value.klondike ?: return
    if (state.isWon || state.waste.isEmpty() || columnIndex !in state.tableauPiles.indices) return
    val card = state.waste.last()
    val pile = state.tableauPiles[columnIndex]
    if (!canPlaceOnKlondikeTableau(card, pile)) return
    saveHistory()
    val newPiles = state.tableauPiles.toMutableList()
    newPiles[columnIndex] = pile.copy(faceUp = pile.faceUp + card)
    uiStateInternal.update {
        it.copy(
            klondike =
                state.copy(
                    waste = state.waste.dropLast(1),
                    tableauPiles = newPiles,
                    moveCount = state.moveCount + 1,
                ),
        )
    }
    checkKlondikeWin()
}

internal fun SolitaireViewModel.klondikeMoveWasteToFoundationImpl(foundationIndex: Int) {
    val state = uiStateInternal.value.klondike ?: return
    if (state.isWon || state.waste.isEmpty() || foundationIndex !in state.foundations.indices) return
    val card = state.waste.last()
    if (!canPlaceOnFoundation(card, state.foundations[foundationIndex], foundationIndex)) return
    saveHistory()
    val newFoundations = state.foundations.toMutableList()
    newFoundations[foundationIndex] = newFoundations[foundationIndex] + card
    uiStateInternal.update {
        it.copy(
            klondike =
                state.copy(
                    waste = state.waste.dropLast(1),
                    foundations = newFoundations,
                    moveCount = state.moveCount + 1,
                ),
        )
    }
    checkKlondikeWin()
}

internal fun SolitaireViewModel.klondikeMoveTableauToFoundationImpl(
    fromColumn: Int,
    foundationIndex: Int,
) {
    val state = uiStateInternal.value.klondike ?: return
    if (state.isWon || fromColumn !in state.tableauPiles.indices || foundationIndex !in state.foundations.indices) {
        return
    }
    val pile = state.tableauPiles[fromColumn]
    if (pile.faceUp.isEmpty()) return
    val card = pile.faceUp.last()
    if (!canPlaceOnFoundation(card, state.foundations[foundationIndex], foundationIndex)) return
    saveHistory()
    val newPiles = state.tableauPiles.toMutableList()
    val newFaceUp = pile.faceUp.dropLast(1)
    newPiles[fromColumn] = autoFlip(pile.copy(faceUp = newFaceUp))
    val newFoundations = state.foundations.toMutableList()
    newFoundations[foundationIndex] = newFoundations[foundationIndex] + card
    uiStateInternal.update {
        it.copy(
            klondike =
                state.copy(
                    tableauPiles = newPiles,
                    foundations = newFoundations,
                    moveCount = state.moveCount + 1,
                ),
        )
    }
    checkKlondikeWin()
}

internal fun SolitaireViewModel.klondikeMoveTableauToTableauImpl(
    fromColumn: Int,
    cardIndex: Int,
    toColumn: Int,
) {
    val state = uiStateInternal.value.klondike ?: return
    if (state.isWon || fromColumn == toColumn) return
    if (fromColumn !in state.tableauPiles.indices || toColumn !in state.tableauPiles.indices) return
    val fromPile = state.tableauPiles[fromColumn]
    if (cardIndex < 0 || cardIndex >= fromPile.faceUp.size) return
    val movingCards = fromPile.faceUp.subList(cardIndex, fromPile.faceUp.size)
    if (!isKlondikeSequence(movingCards)) return
    val topCard = movingCards.first()
    val toPile = state.tableauPiles[toColumn]
    if (!canPlaceOnKlondikeTableau(topCard, toPile)) return
    saveHistory()
    val newPiles = state.tableauPiles.toMutableList()
    newPiles[fromColumn] = autoFlip(fromPile.copy(faceUp = fromPile.faceUp.subList(0, cardIndex)))
    newPiles[toColumn] = toPile.copy(faceUp = toPile.faceUp + movingCards)
    uiStateInternal.update {
        it.copy(
            klondike =
                state.copy(
                    tableauPiles = newPiles,
                    moveCount = state.moveCount + 1,
                ),
        )
    }
}

/**
 * Brings the top card of foundation [foundationIndex] back down onto column [toColumn]
 * (standard Klondike: alternate colour, one rank lower, or a King on an empty column).
 * A normal move: one history entry (so undo restores it) and one move counted. Klondike
 * here keeps no score, so there is no foundation-to-tableau penalty to apply.
 */
internal fun SolitaireViewModel.klondikeMoveFoundationToTableauImpl(
    foundationIndex: Int,
    toColumn: Int,
) {
    val state = uiStateInternal.value.klondike ?: return
    if (state.isWon || !canMoveKlondikeFoundationToTableau(state, foundationIndex, toColumn)) return
    val card = state.foundations[foundationIndex].last()
    saveHistory()
    val newFoundations = state.foundations.toMutableList()
    newFoundations[foundationIndex] = newFoundations[foundationIndex].dropLast(1)
    val newPiles = state.tableauPiles.toMutableList()
    newPiles[toColumn] = newPiles[toColumn].let { it.copy(faceUp = it.faceUp + card) }
    uiStateInternal.update {
        it.copy(
            klondike =
                state.copy(
                    foundations = newFoundations,
                    tableauPiles = newPiles,
                    moveCount = state.moveCount + 1,
                ),
        )
    }
}

/** Whether the top of foundation [foundationIndex] may come down onto column [toColumn]. Pure. */
fun canMoveKlondikeFoundationToTableau(
    state: KlondikeState,
    foundationIndex: Int,
    toColumn: Int,
): Boolean {
    val card = state.foundations.getOrNull(foundationIndex)?.lastOrNull() ?: return false
    val pile = state.tableauPiles.getOrNull(toColumn) ?: return false
    return canPlaceCardOnKlondikeTableau(card, pile)
}

/** One fewer recycle left; unlimited (RELAXED) stays unlimited. */
private fun remainingAfterRecycle(redealsRemaining: Int): Int =
    if (redealsRemaining == Int.MAX_VALUE) Int.MAX_VALUE else redealsRemaining - 1

internal fun SolitaireViewModel.canPlaceOnKlondikeTableau(
    card: Card,
    pile: TableauPile,
): Boolean = canPlaceCardOnKlondikeTableau(card, pile)

/**
 * A movable Klondike run: descending by one rank with alternating colours
 * (the same shape FreeCell and Spider demand of their moving runs). Tableau
 * piles built by legal play always satisfy this, but the move itself must
 * enforce it — a pile read back from a saved state is not sequence-checked
 * anywhere else, so this guard is the only thing standing between a stated
 * non-sequence (e.g. 9♠ on 8♠) and an illegal multi-card move.
 */
internal fun SolitaireViewModel.isKlondikeSequence(cards: List<Card>): Boolean =
    cards.zipWithNext().all { (a, b) -> a.alternatesColorWith(b) && a.isOneHigherThan(b) }

/** Klondike tableau rule: a King on an empty column, else alternate colour one rank lower. Pure. */
fun canPlaceCardOnKlondikeTableau(
    card: Card,
    pile: TableauPile,
): Boolean =
    when {
        pile.faceUp.isEmpty() && pile.faceDown.isEmpty() -> card.rank == Rank.KING
        pile.faceUp.isEmpty() -> false
        else -> pile.faceUp.last().isOneHigherThan(card) && card.alternatesColorWith(pile.faceUp.last())
    }

internal fun SolitaireViewModel.canPlaceOnFoundation(
    card: Card,
    foundation: List<Card>,
    foundationIndex: Int,
): Boolean = canPlaceCardOnFoundation(card, foundation, foundationIndex)

/** Foundation rule without a ViewModel receiver, so the board can preview it. */
private fun canPlaceCardOnFoundation(
    card: Card,
    foundation: List<Card>,
    foundationIndex: Int,
): Boolean =
    if (foundation.isEmpty()) {
        card.rank == Rank.ACE && card.suit == Suit.entries.getOrNull(foundationIndex)
    } else {
        card.suit == foundation.last().suit && card.isOneHigherThan(foundation.last())
    }

internal fun SolitaireViewModel.autoFlip(pile: TableauPile): TableauPile =
    if (pile.faceUp.isEmpty() && pile.faceDown.isNotEmpty()) {
        pile.copy(faceDown = pile.faceDown.dropLast(1), faceUp = listOf(pile.faceDown.last()))
    } else {
        pile
    }

internal fun SolitaireViewModel.checkKlondikeWin() {
    val state = uiStateInternal.value.klondike ?: return
    if (state.foundations.all { it.size == Rank.KING.value }) {
        uiStateInternal.update { it.copy(klondike = state.copy(isWon = true)) }
        onGameWon(GameMode.KLONDIKE, state.elapsedSeconds, state.usedUndo)
    }
}

internal fun SolitaireViewModel.handleKlondikeDropImpl(
    sourceId: String,
    targetId: String,
) {
    when {
        targetId.startsWith("foundation_") -> {
            val fi = targetId.removePrefix("foundation_").toIntOrNull() ?: return
            dropOntoKlondikeFoundation(sourceId, fi)
        }
        targetId.startsWith("tableau_") -> {
            val toCol = targetId.removePrefix("tableau_").toIntOrNull() ?: return
            dropOntoKlondikeTableau(sourceId, toCol)
        }
    }
}

private fun SolitaireViewModel.dropOntoKlondikeFoundation(
    sourceId: String,
    foundationIndex: Int,
) {
    if (!isSingleCardDrag(sourceId)) return
    when {
        sourceId == "waste" -> klondikeMoveWasteToFoundation(foundationIndex)
        sourceId.startsWith("tableau_") -> {
            val col = sourceId.removePrefix("tableau_").substringBefore("_").toIntOrNull() ?: return
            klondikeMoveTableauToFoundation(col, foundationIndex)
        }
    }
}

private fun SolitaireViewModel.dropOntoKlondikeTableau(
    sourceId: String,
    toCol: Int,
) {
    when {
        sourceId == "waste" -> klondikeMoveWasteToTableau(toCol)
        sourceId.startsWith(FOUNDATION_PREFIX) -> {
            val fi = sourceId.removePrefix(FOUNDATION_PREFIX).toIntOrNull() ?: return
            klondikeMoveFoundationToTableauImpl(fi, toCol)
        }
        sourceId.startsWith("tableau_") -> {
            val parts = sourceId.removePrefix("tableau_").split("_")
            val fromCol = parts.getOrNull(0)?.toIntOrNull() ?: return
            val cardIdx = parts.getOrNull(1)?.toIntOrNull() ?: return
            klondikeMoveTableauToTableau(fromCol, cardIdx, toCol)
        }
    }
}

internal fun SolitaireViewModel.klondikeAutoMoveImpl(sourceId: String) {
    val targetId = resolveKlondikeAutoMoveTarget(sourceId) ?: return
    handleKlondikeDropImpl(sourceId, targetId)
}

/**
 * The destination [klondikeAutoMoveImpl] would take [sourceId] to — a foundation
 * first, otherwise a viable tableau column — as a drop-target id, or null when
 * there is no legal move. Pure: resolves without moving anything, so both the
 * instant auto-move and the staged flight commit through the same drop handler.
 */
internal fun SolitaireViewModel.resolveKlondikeAutoMoveTarget(sourceId: String): String? {
    val state = uiStateInternal.value.klondike ?: return null
    if (state.isWon) return null
    val cards = draggedCards(sourceId)
    if (cards.isEmpty()) return null
    val origin = klondikeMoveOrigin(sourceId) ?: return null
    // Only a single top card can go up, and it is the preferred move. A card
    // already on a foundation cannot go up, so it only looks for a tableau
    // landing (the drag path down, which tap-to-move must match).
    if (cards.size == SINGLE_CARD && !sourceId.startsWith(FOUNDATION_PREFIX)) {
        for (fi in state.foundations.indices) {
            if (canPlaceOnFoundation(cards.first(), state.foundations[fi], fi)) return "foundation_$fi"
        }
    }
    return state.tableauPiles.indices
        .firstOrNull { toCol ->
            toCol != origin.fromCol && isViableKlondikeTarget(state, cards, origin, toCol)
        }?.let { "tableau_$it" }
}

private data class KlondikeMoveOrigin(
    val fromCol: Int?,
    val fromIdx: Int,
)

private fun klondikeMoveOrigin(sourceId: String): KlondikeMoveOrigin? {
    if (sourceId == "waste") return KlondikeMoveOrigin(fromCol = null, fromIdx = 0)
    // A foundation top has no column to exclude and is never a lone-King
    // shuffle (it left the tableau by going up), so it resolves like the waste.
    if (sourceId.startsWith(FOUNDATION_PREFIX)) return KlondikeMoveOrigin(fromCol = null, fromIdx = 0)
    if (!sourceId.startsWith("tableau_")) return null
    val parts = sourceId.removePrefix("tableau_").split("_")
    return KlondikeMoveOrigin(
        fromCol = parts.getOrNull(0)?.toIntOrNull() ?: return null,
        fromIdx = parts.getOrNull(1)?.toIntOrNull() ?: 0,
    )
}

private fun isLoneKingShuffle(
    state: KlondikeState,
    origin: KlondikeMoveOrigin,
    toPile: TableauPile,
): Boolean {
    if (toPile.faceUp.isNotEmpty() || toPile.faceDown.isNotEmpty()) return false
    if (origin.fromCol == null || origin.fromIdx != 0) return false
    return state.tableauPiles
        .getOrNull(origin.fromCol)
        ?.faceDown
        ?.isEmpty() == true
}

private fun SolitaireViewModel.isViableKlondikeTarget(
    state: KlondikeState,
    cards: List<Card>,
    origin: KlondikeMoveOrigin,
    toCol: Int,
): Boolean {
    val toPile = state.tableauPiles[toCol]
    if (!canPlaceOnKlondikeTableau(cards.first(), toPile)) return false
    // Only ever name a target the move itself would accept (a non-sequence
    // run is not movable, whatever its first card fits).
    if (!isKlondikeSequence(cards)) return false
    // Skip shuffling a lone King between empty columns — it accomplishes nothing.
    return !isLoneKingShuffle(state, origin, toPile)
}
