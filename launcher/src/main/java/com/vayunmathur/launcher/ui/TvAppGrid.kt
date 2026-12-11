package com.vayunmathur.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.animatedOffsetX
import com.vayunmathur.launcher.domain.TvFocusGrid
import com.vayunmathur.launcher.domain.TvRowOrder
import com.vayunmathur.launcher.platform.TvHomeState
import com.vayunmathur.launcher.ui.components.TvBannerTile

/**
 * The Apps rows: every app on the home row, chunked six 16:9 banners per row.
 *
 * All rows render (the screen scrolls vertically past two rows); nothing is
 * truncated. Focus rules live in [TvFocusGrid]: Left/Right never wrap, Up/Down
 * keep the column, and the first focus landing — cold start or HOME — restores
 * [TvHomeState.lastFocusedPackage] when it is still on the row, else the first
 * tile. While a tile is held, focus chases it by package identity and its
 * neighbours glide aside on the reorder spec, as before.
 */
@Composable
fun TvAppGrid(
    state: TvHomeState,
    onPressTile: (String) -> Unit,
    onOpenEditMenu: (String) -> Unit,
    onMoveKey: (String, Int) -> Unit,
    onFocusTile: (String) -> Unit = {},
) {
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    var restored by rememberSaveable { mutableStateOf(false) }
    val tiles = state.rowApps
    LaunchedEffect(tiles) {
        val active = tiles.mapTo(mutableSetOf()) { it.packageName }
        requesters.keys.retainAll(active)
    }
    val movingKey = state.movingKey
    LaunchedEffect(movingKey, state.rowApps) {
        if (movingKey != null) {
            runCatching { requesters.getOrPut(movingKey) { FocusRequester() }.requestFocus() }
        }
    }
    LaunchedEffect(state.loading, tiles.isNotEmpty()) {
        if (!restored && tiles.isNotEmpty() && !state.loading) {
            restored = true
            val index = TvFocusGrid.restoreIndex(
                tiles.map { it.packageName },
                state.lastFocusedPackage,
            )
            val target = tiles.getOrNull(index) ?: tiles.first()
            runCatching { requesters.getOrPut(target.packageName) { FocusRequester() }.requestFocus() }
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val gap = TvHomeDesign.TileGap
        val tileW = (maxWidth - gap * (TvRowOrder.PER_ROW - 1)) / TvRowOrder.PER_ROW
        val artH = tileW * 9f / 16f
        val pitch = tileW + gap
        val rows = tiles.chunked(TvRowOrder.PER_ROW)
        Column(
            verticalArrangement = Arrangement.spacedBy(gap),
            modifier = Modifier.fillMaxWidth(),
        ) {
            for ((rowIndex, row) in rows.withIndex()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(artH + TvHomeDesign.CaptionReserve),
                ) {
                    for ((indexInRow, tile) in row.withIndex()) {
                        val globalIndex = rowIndex * TvRowOrder.PER_ROW + indexInRow
                        key(tile.packageName) {
                            Box(
                                modifier = Modifier
                                    .width(tileW)
                                    .height(artH + TvHomeDesign.CaptionReserve)
                                    // Placement-phase glide: a move frame re-runs only
                                    // layout placement, never this tile's composition.
                                    .animatedOffsetX(pitch * indexInRow),
                            ) {
                                val held = movingKey == tile.packageName
                                val tileRequester = remember(tile.packageName) {
                                    requesters.getOrPut(tile.packageName) { FocusRequester() }
                                }
                                TvBannerTile(
                                    tile = tile,
                                    tileWidth = tileW,
                                    artHeight = artH,
                                    moving = held,
                                    dimmed = movingKey != null && !held,
                                    focusRequester = tileRequester,
                                    onPress = { onPressTile(tile.packageName) },
                                    onEdit = { onOpenEditMenu(tile.packageName) },
                                    onMove = { step -> onMoveKey(tile.packageName, step) },
                                    onFocusTile = onFocusTile,
                                    showLabel = true,
                                    onNavigate = { rowDelta, colDelta ->
                                        val targetIndex = TvFocusGrid.target(
                                            current = globalIndex,
                                            rowDelta = rowDelta,
                                            colDelta = colDelta,
                                            count = tiles.size,
                                        )
                                        if (targetIndex == globalIndex) {
                                            // Edge of the Apps rows: let the default
                                            // search reach the header, Inputs or More
                                            // rows that share this column grid.
                                            false
                                        } else {
                                            val targetPkg = tiles[targetIndex].packageName
                                            runCatching {
                                                requesters.getOrPut(targetPkg) { FocusRequester() }
                                                    .requestFocus()
                                            }.isSuccess
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
