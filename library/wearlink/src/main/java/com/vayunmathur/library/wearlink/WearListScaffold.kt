package com.vayunmathur.library.wearlink

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListAnchorType
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold

/** Default round-safe content padding for top-pinned watch lists beneath [WearCurvedTitle]. */
val WEAR_LIST_CONTENT_PADDING: PaddingValues =
    PaddingValues(top = 34.dp, bottom = 44.dp, start = 10.dp, end = 10.dp)

/**
 * Standard top-pinned Wear OS list screen: renders [title] in the curved top
 * arc with no clock time, pins item 0 directly beneath it (`autoCentering = null`,
 * `anchorType = ScalingLazyListAnchorType.ItemStart`, `initialCenterItemIndex = 0`)
 * so list content starts at the top and cannot be pulled down into the center
 * of the screen, and pairs the list with a Wear [PositionIndicator].
 */
@Composable
fun WearListScaffold(
    title: String?,
    modifier: Modifier = Modifier,
    state: ScalingLazyListState = rememberScalingLazyListState(initialCenterItemIndex = 0),
    contentPadding: PaddingValues = WEAR_LIST_CONTENT_PADDING,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(4.dp, Alignment.Top),
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    content: ScalingLazyListScope.() -> Unit,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        timeText = {
            if (!title.isNullOrBlank()) {
                WearCurvedTitle(title = title)
            }
        },
        positionIndicator = { PositionIndicator(scalingLazyListState = state) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = contentPadding,
            verticalArrangement = verticalArrangement,
            horizontalAlignment = horizontalAlignment,
            autoCentering = null,
            anchorType = ScalingLazyListAnchorType.ItemStart,
            content = content,
        )
    }
}
