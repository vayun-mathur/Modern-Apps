package com.vayunmathur.tuner.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.domain.ChordName
import com.vayunmathur.tuner.domain.Voicing
import com.vayunmathur.tuner.platform.TunerUiState

/**
 * Swipeable pager of suggested fret-diagram voicings for a named chord.
 *
 * Rebuilt when the instrument or chord changes so the pager never opens on a stale page,
 * and opened at the recommended shape rather than at the lowest neck position.
 */
@Composable
fun ChordShapesPager(
    state: TunerUiState,
    voicings: List<Voicing>,
    chord: ChordName,
) {
    Text(
        text = stringResource(R.string.shapes_heading),
        style = MaterialTheme.typography.titleSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { heading() },
    )
    if (voicings.isEmpty()) {
        Text(
            text = stringResource(R.string.shapes_none),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }
    key(state.instrument.id, chord) {
        val primary = voicings.indexOfFirst { it.isPrimary }.coerceAtLeast(0)
        val pagerState = rememberPagerState(initialPage = primary, pageCount = { voicings.size })
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth()) { page ->
            val voicing = voicings[page]
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FretDiagram(state.instrument, voicing)
                Text(
                    text =
                        if (voicing.position == 0) {
                            stringResource(R.string.position_open)
                        } else {
                            stringResource(R.string.position_fret, voicing.position)
                        },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (voicing.isPrimary) {
                    Text(
                        text = stringResource(R.string.shape_recommended),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (voicings.size > 1) {
            val pageDescription =
                stringResource(
                    R.string.shape_page_description,
                    pagerState.currentPage + 1,
                    voicings.size,
                )
            Text(
                text = stringResource(R.string.shape_page, pagerState.currentPage + 1, voicings.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { contentDescription = pageDescription },
            )
        }
    }
}
