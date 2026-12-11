package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.games.solitaire.data.SpiderState
import com.vayunmathur.games.solitaire.platform.SolitaireActions
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

private val SpiderStockMinTouchSize = 48.dp

@Composable
fun SpiderBoard(
    state: SpiderState,
    actions: SolitaireActions,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val cardWidth = (maxWidth - 54.dp) / 10
        val cardHeight = cardWidth * 1.4f

        Column {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.completed_8, state.completedSuits),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .weight(1f)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (state.stockGroups.isNotEmpty()) {
                    val stockDescription =
                        pluralStringResource(
                            R.plurals.spider_stock_deals_left,
                            state.stockGroups.size,
                            state.stockGroups.size,
                        )
                    Row(
                        modifier =
                            Modifier
                                .defaultMinSize(minWidth = SpiderStockMinTouchSize, minHeight = SpiderStockMinTouchSize)
                                .clickable(role = Role.Button) { actions.dealSpiderStock() }
                                .semantics(mergeDescendants = true) { contentDescription = stockDescription },
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(state.stockGroups.size) {
                            CardBack(
                                cardWidth = cardWidth,
                                cardHeight = cardHeight,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for (i in 0 until 10) {
                    TableauColumn(
                        pile = state.tableauPiles[i],
                        columnIndex = i,
                        actions = actions,
                        modifier = Modifier.weight(1f),
                        cardWidth = cardWidth,
                        cardHeight = cardHeight,
                    )
                }
            }
        }
    }
}
