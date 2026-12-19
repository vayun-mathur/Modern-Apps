package com.vayunmathur.watch.wear.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.domain.NowPlayingLayoutMetrics
import com.vayunmathur.watch.wear.domain.RotaryVolumeAccumulator
import com.vayunmathur.watch.wear.domain.computeNowPlayingMetrics
import kotlinx.coroutines.delay

private const val MEDIA_CONTENT_TAG = "MediaControlsContent"
private const val BACKDROP_PRIMARY_ALPHA = 0.16f
private const val EMPTY_BODY_WIDTH_FRACTION = 0.78f
private const val MILLIS_PER_SECOND = 1000L
private const val SECONDS_PER_HOUR = 3600L
private const val SECONDS_PER_MINUTE = 60L
private const val VOLUME_RECONCILE_DELAY_MS = 1200L

internal const val ROTARY_DETENT_DP = 24f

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
 * optional player-switcher band, rotary crown volume control, and a
 * right-edge curved volume arc.
 */
@Composable
fun MediaControlsContent(
    state: MediaControlsState,
    onOp: (MediaControlOp) -> Unit,
    initialShowMore: Boolean = false,
    focusRequestTick: Int = 0,
    showMoreTimeText: Boolean = false,
    onOtherPlayersOpenChanged: (Boolean) -> Unit = {},
) {
    val configuration = LocalConfiguration.current
    val metrics =
        remember(configuration.screenHeightDp, configuration.screenWidthDp) {
            computeNowPlayingMetrics(configuration.screenHeightDp, configuration.screenWidthDp)
        }
    val session = state.active
    val hasOtherPlayers = state.sessions.size > 1
    var showOtherPlayers by remember(initialShowMore) {
        mutableStateOf(initialShowMore && session != null && hasOtherPlayers)
    }
    LaunchedEffect(hasOtherPlayers, session) {
        if ((!hasOtherPlayers || session == null) && showOtherPlayers) {
            showOtherPlayers = false
        }
    }
    LaunchedEffect(showOtherPlayers) {
        onOtherPlayersOpenChanged(showOtherPlayers)
    }

    var displayedVolume by remember(state.volume, state.maxVolume, state.generation) {
        mutableIntStateOf(state.volume)
    }
    LaunchedEffect(displayedVolume, state.volume, state.generation) {
        if (displayedVolume != state.volume) {
            delay(VOLUME_RECONCILE_DELAY_MS)
            displayedVolume = state.volume
        }
    }
    val dispatchOp: (MediaControlOp) -> Unit = { op ->
        if (op.kind == MediaOpKind.ADJUST_VOLUME && state.maxVolume > 0) {
            displayedVolume = (displayedVolume + op.volumeDelta).coerceIn(0, state.maxVolume)
        }
        onOp(op)
    }

    if (showOtherPlayers && session != null && hasOtherPlayers) {
        BackHandler { showOtherPlayers = false }
        MediaControlsMoreContent(
            state = state,
            session = session,
            onOp = dispatchOp,
            onClose = { showOtherPlayers = false },
            showTimeText = showMoreTimeText,
        )
        return
    }

    val density = LocalDensity.current
    val rotaryAccumulator =
        remember(density.density) {
            RotaryVolumeAccumulator(detentPx = ROTARY_DETENT_DP * density.density)
        }
    val focusRequester = remember { FocusRequester() }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(showOtherPlayers, focusRequestTick) {
        if (!showOtherPlayers) {
            rotaryAccumulator.reset()
            try {
                focusRequester.requestFocus()
            } catch (e: IllegalStateException) {
                Log.dev(MEDIA_CONTENT_TAG, "Rotary focus requester not yet attached", e)
            }
        }
    }

    val backdropBrush =
        Brush.radialGradient(
            colors =
                listOf(
                    MaterialTheme.colors.primary.copy(alpha = BACKDROP_PRIMARY_ALPHA),
                    Color.Transparent,
                ),
        )

    // onRotaryScrollEvent must precede focusRequester/focusable so Compose's
    // ancestor walk from the focused FocusTargetNode reaches this handler.
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(backdropBrush)
                .onRotaryScrollEvent { event ->
                    val volumeDelta = rotaryAccumulator.onVerticalScrollPixels(event.verticalScrollPixels)
                    if (volumeDelta != 0) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        dispatchOp(
                            MediaControlOp(
                                MediaOpKind.ADJUST_VOLUME,
                                volumeDelta = volumeDelta,
                            ),
                        )
                    }
                    event.verticalScrollPixels != 0f
                }.focusRequester(focusRequester)
                .focusable(),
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
                MediaControlsTransportRow(session = session, metrics = metrics, onOp = dispatchOp)
                MediaControlsBottomRow(
                    state = state,
                    session = session,
                    metrics = metrics,
                    onOp = dispatchOp,
                    onOpenOtherPlayers = { showOtherPlayers = true },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    displayedVolume = displayedVolume,
                )
            }
            MediaControlsVolumeArc(volume = displayedVolume, maxVolume = state.maxVolume)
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
