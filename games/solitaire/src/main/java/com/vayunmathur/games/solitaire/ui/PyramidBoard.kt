package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.data.PyramidState
import com.vayunmathur.games.solitaire.platform.SolitaireActions

private val SelectionColor = Color(0xFFFFC107)

@Composable
fun PyramidBoard(
    state: PyramidState,
    actions: SolitaireActions,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val cardWidth = (maxWidth - 8.dp) / 7
        val cardHeight = cardWidth * 1.4f
        val verticalStep = cardHeight * 0.5f

        Column {
            // Triangular pyramid. Rows are drawn top-to-bottom so the cards that
            // rest on top (lower rows) overlap the ones behind them.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(cardHeight + verticalStep * (state.pyramid.size - 1)),
            ) {
                state.pyramid.forEachIndexed { r, row ->
                    row.forEachIndexed { c, card ->
                        if (card != null) {
                            val id = "pyr_${r}_$c"
                            val xOffset = cardWidth * (c + 3f - r / 2f)
                            val yOffset = verticalStep * r
                            Box(
                                Modifier.offset(x = xOffset, y = yOffset),
                            ) {
                                SelectableCard(
                                    card = card,
                                    selected = state.selectedId == id,
                                    onClick = { actions.pyramidTapCard(id) },
                                    cardWidth = cardWidth,
                                    cardHeight = cardHeight,
                                ) {
                                    CardFace(card, cardWidth = cardWidth, cardHeight = cardHeight)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Stock: deal one card to the waste, or recycle when empty
                // (recycling only in Relaxed mode).
                val canRecycle = state.relaxed && state.waste.isNotEmpty()
                if (state.stock.isNotEmpty()) {
                    val stockDescription =
                        pluralStringResource(R.plurals.stock_cards_left, state.stock.size, state.stock.size)
                    CardBack(
                        modifier =
                            Modifier
                                .clickable(role = Role.Button) { actions.pyramidDealStock() }
                                .semantics { contentDescription = stockDescription },
                        cardWidth = cardWidth,
                        cardHeight = cardHeight,
                    )
                } else {
                    val emptyDescription =
                        if (canRecycle) {
                            stringResource(R.string.passes_unlimited)
                        } else {
                            stringResource(R.string.stock_empty)
                        }
                    EmptySlot(
                        modifier =
                            Modifier
                                .clickable(enabled = canRecycle, role = Role.Button) { actions.pyramidDealStock() }
                                .semantics { contentDescription = emptyDescription },
                        label = if (canRecycle) "↻" else "",
                        cardWidth = cardWidth,
                        cardHeight = cardHeight,
                    )
                }

                // Waste: the top card is playable.
                val wasteTop = state.waste.lastOrNull()
                if (wasteTop != null) {
                    SelectableCard(
                        card = wasteTop,
                        selected = state.selectedId == "waste",
                        onClick = { actions.pyramidTapCard("waste") },
                        cardWidth = cardWidth,
                        cardHeight = cardHeight,
                    ) {
                        CardFace(wasteTop, cardWidth = cardWidth, cardHeight = cardHeight)
                    }
                } else {
                    val emptyWasteLabel = stringResource(R.string.waste_empty)
                    EmptySlot(
                        modifier = Modifier.semantics { contentDescription = emptyWasteLabel },
                        cardWidth = cardWidth,
                        cardHeight = cardHeight,
                    )
                }
            }
        }
    }
}

/** A tappable card that shows a highlight border when [selected]. */
@Composable
private fun SelectableCard(
    card: Card,
    selected: Boolean,
    onClick: () -> Unit,
    cardWidth: Dp,
    cardHeight: Dp,
    content: @Composable () -> Unit,
) {
    val scale = cardWidth.value / CARD_WIDTH.value
    val corner = (8 * scale).dp
    val description =
        stringResource(
            R.string.card_face_up,
            stringResource(rankStringRes(card.rank)),
            stringResource(suitStringRes(card.suit)),
        )
    val selectedLabel = stringResource(R.string.card_selected)
    var m =
        Modifier
            .width(cardWidth)
            .height(cardHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                if (selected) {
                    this.selected = true
                    stateDescription = selectedLabel
                }
            }
    if (selected) {
        m = m.border(3.dp, SelectionColor, RoundedCornerShape(corner))
    }
    Box(m) { content() }
}
