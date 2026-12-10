package com.vayunmathur.games.solitaire.platform

import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.data.FreeCellState
import com.vayunmathur.games.solitaire.data.GameConfig
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.Rank
import com.vayunmathur.games.solitaire.data.alternatesColorWith
import com.vayunmathur.games.solitaire.data.isOneHigherThan
import kotlinx.coroutines.flow.update

// ---- FreeCell ----
// Moved from SolitaireViewModel.kt (FileLength split); behavior identical.

fun SolitaireViewModel.newFreeCellGame() = newFreeCellGameImpl()

fun SolitaireViewModel.freeCellMoveToFreeCell(fromColumn: Int, cellIndex: Int) =
    freeCellMoveToFreeCellImpl(fromColumn, cellIndex)

fun SolitaireViewModel.freeCellMoveFromFreeCell(cellIndex: Int, toColumn: Int) =
    freeCellMoveFromFreeCellImpl(cellIndex, toColumn)

fun SolitaireViewModel.freeCellMoveFreeCellToFoundation(cellIndex: Int, foundationIndex: Int) =
    freeCellMoveFreeCellToFoundationImpl(cellIndex, foundationIndex)

fun SolitaireViewModel.freeCellMoveTableauToFoundation(fromColumn: Int, foundationIndex: Int) =
    freeCellMoveTableauToFoundationImpl(fromColumn, foundationIndex)

fun SolitaireViewModel.freeCellMoveTableauToTableau(fromColumn: Int, cardIndex: Int, toColumn: Int) =
    freeCellMoveTableauToTableauImpl(fromColumn, cardIndex, toColumn)

/** A new game on a solver-proven deal (see SolitaireDealSource). */
internal fun SolitaireViewModel.newFreeCellGameImpl() = startNewDeal(GameMode.FREECELL, GameConfig())

internal fun SolitaireViewModel.freeCellMoveToFreeCellImpl(fromColumn: Int, cellIndex: Int) {
    val state = uiStateInternal.value.freeCell ?: return
    if (state.isWon) return
    val pile = state.tableauPiles[fromColumn]
    if (pile.isEmpty()) return
    if (state.freeCells[cellIndex] != null) return
    saveHistory()
    val card = pile.last()
    val newPiles = state.tableauPiles.toMutableList()
    newPiles[fromColumn] = pile.dropLast(1)
    val newCells = state.freeCells.toMutableList()
    newCells[cellIndex] = card
    uiStateInternal.update {
        it.copy(freeCell = state.copy(
            tableauPiles = newPiles,
            freeCells = newCells,
            moveCount = state.moveCount + 1
        ))
    }
}

internal fun SolitaireViewModel.freeCellMoveFromFreeCellImpl(cellIndex: Int, toColumn: Int) {
    val state = uiStateInternal.value.freeCell ?: return
    if (state.isWon) return
    val card = state.freeCells[cellIndex] ?: return
    val pile = state.tableauPiles[toColumn]
    if (!canPlaceOnFreeCellTableau(card, pile)) return
    saveHistory()
    val newPiles = state.tableauPiles.toMutableList()
    newPiles[toColumn] = pile + card
    val newCells = state.freeCells.toMutableList()
    newCells[cellIndex] = null
    uiStateInternal.update {
        it.copy(freeCell = state.copy(
            tableauPiles = newPiles,
            freeCells = newCells,
            moveCount = state.moveCount + 1
        ))
    }
}

internal fun SolitaireViewModel.freeCellMoveFreeCellToFoundationImpl(cellIndex: Int, foundationIndex: Int) {
    val state = uiStateInternal.value.freeCell ?: return
    if (state.isWon) return
    val card = state.freeCells[cellIndex] ?: return
    if (!canPlaceOnFoundation(card, state.foundations[foundationIndex], foundationIndex)) return
    saveHistory()
    val newCells = state.freeCells.toMutableList()
    newCells[cellIndex] = null
    val newFoundations = state.foundations.toMutableList()
    newFoundations[foundationIndex] = newFoundations[foundationIndex] + card
    uiStateInternal.update {
        it.copy(freeCell = state.copy(
            freeCells = newCells,
            foundations = newFoundations,
            moveCount = state.moveCount + 1
        ))
    }
    checkFreeCellWin()
}

internal fun SolitaireViewModel.freeCellMoveTableauToFoundationImpl(fromColumn: Int, foundationIndex: Int) {
    val state = uiStateInternal.value.freeCell ?: return
    if (state.isWon) return
    val pile = state.tableauPiles[fromColumn]
    if (pile.isEmpty()) return
    val card = pile.last()
    if (!canPlaceOnFoundation(card, state.foundations[foundationIndex], foundationIndex)) return
    saveHistory()
    val newPiles = state.tableauPiles.toMutableList()
    newPiles[fromColumn] = pile.dropLast(1)
    val newFoundations = state.foundations.toMutableList()
    newFoundations[foundationIndex] = newFoundations[foundationIndex] + card
    uiStateInternal.update {
        it.copy(freeCell = state.copy(
            tableauPiles = newPiles,
            foundations = newFoundations,
            moveCount = state.moveCount + 1
        ))
    }
    checkFreeCellWin()
}

internal fun SolitaireViewModel.freeCellMoveTableauToTableauImpl(fromColumn: Int, cardIndex: Int, toColumn: Int) {
    val state = uiStateInternal.value.freeCell ?: return
    if (state.isWon || fromColumn == toColumn) return
    if (fromColumn !in state.tableauPiles.indices || toColumn !in state.tableauPiles.indices) return
    val fromPile = state.tableauPiles[fromColumn]
    if (cardIndex < 0 || cardIndex >= fromPile.size) return
    val movingCards = fromPile.subList(cardIndex, fromPile.size)
    if (!isFreeCellSequence(movingCards)) return
    val toPile = state.tableauPiles[toColumn]
    if (movingCards.size > 1 && movingCards.size > freeCellMaxMove(state, fromColumn, toColumn)) return
    if (!canPlaceOnFreeCellTableau(movingCards.first(), toPile)) return
    saveHistory()
    val newPiles = state.tableauPiles.toMutableList()
    newPiles[fromColumn] = fromPile.subList(0, cardIndex)
    newPiles[toColumn] = toPile + movingCards
    uiStateInternal.update {
        it.copy(freeCell = state.copy(
            tableauPiles = newPiles,
            moveCount = state.moveCount + 1
        ))
    }
}

internal fun SolitaireViewModel.isFreeCellSequence(cards: List<Card>): Boolean =
    cards.zipWithNext().all { (a, b) -> a.alternatesColorWith(b) && a.isOneHigherThan(b) }

internal fun SolitaireViewModel.canPlaceOnFreeCellTableau(card: Card, pile: List<Card>): Boolean =
    pile.isEmpty() || (card.alternatesColorWith(pile.last()) && pile.last().isOneHigherThan(card))

internal fun SolitaireViewModel.checkFreeCellWin() {
    val state = uiStateInternal.value.freeCell ?: return
    if (state.foundations.all { it.size == Rank.KING.value }) {
        uiStateInternal.update { it.copy(freeCell = state.copy(isWon = true)) }
        onGameWon(GameMode.FREECELL, state.elapsedSeconds, state.usedUndo)
    }
}

internal fun SolitaireViewModel.handleFreeCellDropImpl(sourceId: String, targetId: String) {
    when {
        targetId.startsWith("freecell_") -> {
            val ci = targetId.removePrefix("freecell_").toInt()
            // A free cell holds one card, so only a single-card drag may land
            // here; otherwise a stack drag would move the pile's top card,
            // which the player never grabbed.
            if (isSingleCardDrag(sourceId) && sourceId.startsWith("tableau_")) {
                val col = sourceId.removePrefix("tableau_").substringBefore("_").toInt()
                freeCellMoveToFreeCell(col, ci)
            }
        }
        targetId.startsWith("foundation_") -> {
            val fi = targetId.removePrefix("foundation_").toInt()
            if (isSingleCardDrag(sourceId)) {
                when {
                    sourceId.startsWith("freecell_") -> {
                        val ci = sourceId.removePrefix("freecell_").toInt()
                        freeCellMoveFreeCellToFoundation(ci, fi)
                    }
                    sourceId.startsWith("tableau_") -> {
                        val col = sourceId.removePrefix("tableau_").substringBefore("_").toInt()
                        freeCellMoveTableauToFoundation(col, fi)
                    }
                }
            }
        }
        targetId.startsWith("tableau_") -> {
            val toCol = targetId.removePrefix("tableau_").toInt()
            when {
                sourceId.startsWith("freecell_") -> {
                    val ci = sourceId.removePrefix("freecell_").toInt()
                    freeCellMoveFromFreeCell(ci, toCol)
                }
                sourceId.startsWith("tableau_") -> {
                    val parts = sourceId.removePrefix("tableau_").split("_")
                    val fromCol = parts[0].toInt()
                    val cardIdx = parts.getOrNull(1)?.toInt() ?: return
                    freeCellMoveTableauToTableau(fromCol, cardIdx, toCol)
                }
            }
        }
    }
}

internal fun SolitaireViewModel.freeCellAutoMoveImpl(sourceId: String) {
    val targetId = resolveFreeCellAutoMoveTarget(sourceId) ?: return
    handleFreeCellDropImpl(sourceId, targetId)
}

/**
 * The destination [freeCellAutoMoveImpl] would take [sourceId] to — a foundation
 * first, then a viable tableau column, then an empty cell — as a drop-target id,
 * or null when there is no legal move. Pure: resolves without moving anything, so
 * both the instant auto-move and the staged flight commit through the same drop
 * handler.
 */
internal fun SolitaireViewModel.resolveFreeCellAutoMoveTarget(sourceId: String): String? {
    val state = uiStateInternal.value.freeCell?.takeUnless { it.isWon } ?: return null
    val cards = draggedCards(sourceId)
    val origin = freeCellMoveOrigin(sourceId)
    if (cards.isEmpty() || origin == null) return null
    val single = cards.size == SINGLE_CARD
    val foundation = if (single) {
        state.foundations.indices.firstOrNull { fi -> canPlaceOnFoundation(cards.first(), state.foundations[fi], fi) }
    } else {
        null
    }
    val column = state.tableauPiles.indices.firstOrNull { toCol ->
        toCol != origin.fromCol && isViableTableauTarget(state, cards, origin, toCol)
    }
    // Empty free cell — last resort for a single card off a tableau column.
    val cell = state.freeCells.indexOfFirst { it == null }
        .takeIf { it >= 0 && single && origin.fromCol != null }
    return when {
        foundation != null -> "foundation_$foundation"
        column != null -> "tableau_$column"
        cell != null -> "freecell_$cell"
        else -> null
    }
}

private data class FreeCellMoveOrigin(val fromCol: Int?, val fromIdx: Int, val fromCell: Int?)

private fun freeCellMoveOrigin(sourceId: String): FreeCellMoveOrigin? {
    if (sourceId.startsWith("tableau_")) {
        val parts = sourceId.removePrefix("tableau_").split("_")
        return FreeCellMoveOrigin(
            fromCol = parts.getOrNull(0)?.toIntOrNull() ?: return null,
            fromIdx = parts.getOrNull(1)?.toIntOrNull() ?: 0,
            fromCell = null,
        )
    }
    if (sourceId.startsWith("freecell_")) {
        return FreeCellMoveOrigin(
            fromCol = null,
            fromIdx = 0,
            fromCell = sourceId.removePrefix("freecell_").toIntOrNull() ?: return null,
        )
    }
    return null
}

private fun isLoneCardChurn(
    state: FreeCellState,
    cards: List<Card>,
    origin: FreeCellMoveOrigin,
    toPile: List<Card>,
): Boolean {
    if (toPile.isNotEmpty() || origin.fromCol == null) return false
    if (cards.size != SINGLE_CARD) return false
    return state.tableauPiles[origin.fromCol].size == SINGLE_CARD
}

/**
 * The supermove limit for moving a run from [fromColumn] onto [toColumn]:
 * `(1 + empty free cells) * 2^empty columns`, with empty columns other than
 * the source and the target as buffers (the target column itself, empty or
 * not, can never hold a card mid-move). Shared by the move itself and by
 * auto-move target resolution, so a target is only ever resolved to when the
 * move it names would actually be accepted.
 */
private fun freeCellMaxMove(state: FreeCellState, fromColumn: Int, toColumn: Int): Int {
    val emptyFreeCells = state.freeCells.count { it == null }
    val emptyColumns = state.tableauPiles.indices.count {
        it != fromColumn && it != toColumn && state.tableauPiles[it].isEmpty()
    }
    return (1 + emptyFreeCells) * (1 shl emptyColumns)
}

private fun SolitaireViewModel.isViableTableauTarget(
    state: FreeCellState,
    cards: List<Card>,
    origin: FreeCellMoveOrigin,
    toCol: Int,
): Boolean {
    val toPile = state.tableauPiles[toCol]
    if (!canPlaceOnFreeCellTableau(cards.first(), toPile)) return false
    // The run must be a legal supermove for this target, not just landable:
    // an empty target cannot serve as its own buffer, so a run that fits
    // onto a card (other empties counting) may exceed the limit there, and
    // resolving to it would strand the tap even though a legal move exists.
    if (!isFreeCellSequence(cards)) return false
    val fromCol = origin.fromCol
    if (fromCol != null && cards.size > 1 && cards.size > freeCellMaxMove(state, fromCol, toCol)) return false
    // Skip moving a lone card between empty columns — pointless churn.
    return !isLoneCardChurn(state, cards, origin, toPile)
}

internal const val SINGLE_CARD = 1
