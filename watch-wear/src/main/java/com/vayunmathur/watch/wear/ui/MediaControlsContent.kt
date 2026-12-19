package com.vayunmathur.watch.wear.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.domain.NowPlayingLayoutMetrics
import com.vayunmathur.watch.wear.domain.computeNowPlayingMetrics

private const val BACKDROP_PRIMARY_ALPHA = 0.16f
private const val EMPTY_BODY_WIDTH_FRACTION = 0.78f
private const val MILLIS_PER_SECOND = 1000L
private const val SECONDS_PER_HOUR = 3600L
private const val SECONDS_PER_MINUTE = 60L

private val TITLE_ICON_SIZE = 14.dp
private val TITLE_ICON_GAP = 4.dp
private val EMPTY_ICON_SIZE = 28.dp

/** Formats a media timestamp in milliseconds as `m:ss` or `h:mm:ss`. */
internal fun formatMediaTime(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / MILLIS_PER_SECOND
    val hours = totalSeconds / SECONDS_PER_HOUR
    val minutes = (totalSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    val sec = seconds.toString().padStart(2, '0')
    return if (hours > 0L) {
        val min = minutes.toString().padStart(2, '0')
        "$hours:$min:$sec"
    } else {
        "$minutes:$sec"
    }
}

/**
 * Single-screen non-scrolling Wear OS Now Playing layout matching stock
 * Wear OS Media Controls: top title/artist header band, central transport
 * band with circular progress ring around Play/Pause, bottom volume and
 * overflow/player-switcher band, and a right-edge curved volume arc.
 */
@Composable
fun MediaControlsContent(
    state: MediaControlsState,
    onOp: (MediaControlOp) -> Unit,
    initialShowMore: Boolean = false,
) {
    val configuration = LocalConfiguration.current
    val metrics =
        remember(configuration.screenHeightDp, configuration.screenWidthDp) {
            computeNowPlayingMetrics(configuration.screenHeightDp, configuration.screenWidthDp)
        }
    val session = state.active
    var showMore by remember(session?.id, initialShowMore) { mutableStateOf(initialShowMore && session != null) }

    if (showMore && session != null) {
        BackHandler { showMore = false }
        MediaControlsMoreContent(
            state = state,
            session = session,
            onOp = onOp,
            onClose = { showMore = false },
        )
        return
    }

    val backdropBrush =
        Brush.radialGradient(
            colors =
                listOf(
                    MaterialTheme.colors.primary.copy(alpha = BACKDROP_PRIMARY_ALPHA),
                    Color.Transparent,
                ),
        )

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(backdropBrush),
    ) {
        if (session == null) {
            EmptyNowPlayingContent(listenerGranted = state.listenerGranted)
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Top,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                NowPlayingHeaderBand(session = session, metrics = metrics)
                MediaControlsTransportRow(session = session, metrics = metrics, onOp = onOp)
                MediaControlsBottomRow(
                    state = state,
                    session = session,
                    metrics = metrics,
                    onOp = onOp,
                    onOpenMore = { showMore = true },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
            MediaControlsVolumeArc(volume = state.volume, maxVolume = state.maxVolume)
        }
    }
}

@Composable
private fun EmptyNowPlayingContent(listenerGranted: Boolean) {
    val fallbackTitle = stringResource(R.string.media_controls)
    val body = stringResource(if (listenerGranted) R.string.media_nothing else R.string.media_grant_phone)
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconMusicNote(
            modifier = Modifier.size(EMPTY_ICON_SIZE).clearAndSetSemantics {},
            tint = MaterialTheme.colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            fallbackTitle,
            style = MaterialTheme.typography.title3,
            modifier = Modifier.semantics { heading() },
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            body,
            style = MaterialTheme.typography.caption1,
            color = MaterialTheme.colors.onSurfaceVariant,
            modifier =
                Modifier
                    .fillMaxWidth(EMPTY_BODY_WIDTH_FRACTION)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NowPlayingHeaderBand(
    session: MediaSessionSnapshot,
    metrics: NowPlayingLayoutMetrics,
) {
    val fallbackTitle = stringResource(R.string.media_controls)
    val primaryTitle =
        session.title
            .ifBlank { session.appLabel }
            .ifBlank { fallbackTitle }
    val subtitle =
        listOfNotNull(
            session.artist.takeIf { it.isNotBlank() },
            session.appLabel.takeIf { it.isNotBlank() && session.title.isNotBlank() },
        ).joinToString(" · ")

    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(metrics.headerHeightDp.dp)
                .padding(top = metrics.topPaddingDp.dp, bottom = metrics.headerBottomPaddingDp.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(metrics.titleWidthFraction),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconMusicNote(
                    modifier = Modifier.size(TITLE_ICON_SIZE).clearAndSetSemantics {},
                    tint = MaterialTheme.colors.primary,
                )
                Spacer(Modifier.width(TITLE_ICON_GAP))
                Text(
                    primaryTitle,
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.basicMarquee().semantics { heading() },
                )
            }
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.caption1,
                    color = MaterialTheme.colors.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(metrics.subtitleWidthFraction),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
