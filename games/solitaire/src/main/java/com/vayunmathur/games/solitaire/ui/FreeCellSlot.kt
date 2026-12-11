package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.platform.SolitaireActions

/** A FreeCell cell. The empty outline stays drawn under the card, which can be hidden mid-move. */
@Composable
fun FreeCellSlot(
    card: Card?,
    index: Int,
    actions: SolitaireActions,
    modifier: Modifier = Modifier,
    cardWidth: Dp = CARD_WIDTH,
    cardHeight: Dp = CARD_HEIGHT,
) {
    val pileId = "freecell_$index"
    val selectedSource by actions.selectedSourceId.collectAsState()
    val hasSelection = selectedSource != null
    val emptyDescription = stringResource(R.string.freecell_empty, index + 1)
    val moveHereLabel = stringResource(R.string.card_action_move_selected_here)
    DropTarget(pileId, actions, modifier) {
        Box {
            EmptySlot(
                modifier =
                    if (card == null) {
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
            if (card != null) {
                DraggableCard(
                    card = card,
                    sourceId = pileId,
                    pileId = pileId,
                    index = 0,
                    actions = actions,
                ) {
                    CardFace(card, cardWidth = cardWidth, cardHeight = cardHeight)
                }
            }
        }
    }
}
