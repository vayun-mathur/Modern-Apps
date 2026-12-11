package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.games.solitaire.data.TableauPile
import com.vayunmathur.games.solitaire.platform.SolitaireActions

@Composable
fun TableauColumn(
    pile: TableauPile,
    columnIndex: Int,
    actions: SolitaireActions,
    modifier: Modifier = Modifier,
    cardWidth: Dp = CARD_WIDTH,
    cardHeight: Dp = CARD_HEIGHT,
) {
    val isEmpty = pile.faceDown.isEmpty() && pile.faceUp.isEmpty()
    val totalHeight =
        if (isEmpty) {
            cardHeight
        } else {
            tableauCardOffset(pile.faceDown.size, maxOf(0, pile.faceUp.size - 1)) + cardHeight
        }
    val pileId = "tableau_$columnIndex"
    val selectedSource by actions.selectedSourceId.collectAsState()
    val hasSelection = selectedSource != null
    val emptyDescription = stringResource(R.string.tableau_empty, columnIndex + 1)
    val moveHereLabel = stringResource(R.string.card_action_move_selected_here)

    DropTarget(pileId, actions, modifier) {
        Box(modifier = Modifier.heightIn(min = totalHeight)) {
            // Drawn under the cards too, so a column whose every card is being carried
            // or is in the air reads as the empty column it is about to be.
            if (pile.faceDown.isEmpty()) {
                EmptySlot(
                    modifier =
                        if (isEmpty) {
                            Modifier.semantics {
                                contentDescription = emptyDescription
                                if (hasSelection) {
                                    onClick(moveHereLabel) { actions.moveSelectedCardTo(pileId) }
                                    customActions =
                                        listOf(
                                            CustomAccessibilityAction(moveHereLabel) {
                                                actions.moveSelectedCardTo(pileId)
                                            },
                                        )
                                }
                            }
                        } else {
                            Modifier
                        },
                    cardWidth = cardWidth,
                    cardHeight = cardHeight,
                )
            }
            pile.faceDown.indices.forEach { i ->
                CardBack(
                    modifier =
                        Modifier
                            .offset(y = tableauCardOffset(i, 0))
                            .semantics { hideFromAccessibility() },
                    cardWidth = cardWidth,
                    cardHeight = cardHeight,
                )
            }
            pile.faceUp.forEachIndexed { index, card ->
                DraggableCard(
                    card = card,
                    sourceId = "${pileId}_$index",
                    pileId = pileId,
                    index = index,
                    actions = actions,
                    modifier = Modifier.offset(y = tableauCardOffset(pile.faceDown.size, index)),
                ) {
                    CardFace(
                        card = card,
                        cardWidth = cardWidth,
                        cardHeight = cardHeight,
                    )
                }
            }
        }
    }
}
