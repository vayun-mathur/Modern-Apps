package com.vayunmathur.measure.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.measure.R
import com.vayunmathur.measure.domain.Units
import com.vayunmathur.measure.platform.ArMeasureUiState

/** Floating AR distance, total polyline, area, and perimeter readout card. */
@Composable
fun ArReadoutCard(
    state: ArMeasureUiState,
    modifier: Modifier = Modifier,
) {
    if (state.distanceM == null && state.areaM2 == null && !state.polygonClosed) return
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            state.distanceM?.let {
                Text(
                    Units.formatLength(it, state.unitSystem, state.useFractionalInches),
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            state.totalDistanceM?.let { total ->
                if (state.anchors.size > 2) {
                    Text(
                        stringResource(
                            R.string.ar_total,
                            Units.formatLength(total, state.unitSystem, state.useFractionalInches),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (state.polygonClosed && !state.areaTrustworthy) {
                Text(
                    stringResource(R.string.ar_area_unreliable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            state.areaM2?.let {
                Text(
                    stringResource(R.string.ar_area, Units.formatArea(it, state.unitSystem)),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            state.perimeterM?.let {
                Text(
                    stringResource(
                        R.string.ar_perimeter,
                        Units.formatLength(it, state.unitSystem, state.useFractionalInches),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
