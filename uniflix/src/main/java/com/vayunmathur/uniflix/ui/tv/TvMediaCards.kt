package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.tv.TvAspect
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.TvMediaCard
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.data.TmdbImageUrl
import com.vayunmathur.uniflix.data.WatchlistEntry
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType

/** A resume entry as catalog item, for shared card rendering. */
internal fun ContinueWatchingEntry.toMediaItem(): MediaItem = MediaItem(
    tmdbId = tmdbId,
    mediaType = if (mediaType == "tv") MediaType.TV else MediaType.MOVIE,
    title = title,
    posterPath = posterPath,
)

/** A watchlist row as catalog item, for shared card rendering. */
internal fun WatchlistEntry.toMediaItem(): MediaItem = MediaItem(
    tmdbId = tmdbId,
    mediaType = if (mediaType == "tv") MediaType.TV else MediaType.MOVIE,
    title = title,
    posterPath = posterPath,
)

/** Stable key for lazy-grid items. */
internal fun mediaKey(item: MediaItem): String = "${item.mediaType}:${item.tmdbId}"

/** 0..1 resume fraction, or null when there is nothing meaningful to draw. */
internal fun resumeProgress(positionMs: Long, durationMs: Long): Float? =
    if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else null

/** "Movie"/"Series" subtitle for cards and meta lines. */
@Composable
internal fun typeName(mediaType: MediaType): String =
    stringResource(if (mediaType == MediaType.TV) R.string.type_series else R.string.type_movie)

/** Attaches [firstFocus] to the grid's first item so initial focus lands on content. */
internal fun Modifier.focusIf(key: String, firstKey: String?, firstFocus: FocusRequester): Modifier =
    if (key == firstKey) focusRequester(firstFocus) else this

/**
 * Per-grid focus restoration, following the TvAppFrame rail-restorer pattern:
 * the key of the last focused item is remembered (saveable, so it survives a
 * pushed Detail/Watch page disposing this grid), and on return the initial
 * focus request lands on that item instead of the first one. When the
 * remembered item is gone (or none was focused), [firstKey] is the target.
 * Pass a null [firstKey] for a grid that must not take initial focus at all
 * until an item has been focused once (e.g. under a detail Play button).
 */
internal class TvFocusRestorer(
    val targetKey: String?,
    val requester: FocusRequester,
    val record: (String) -> Unit,
)

@Composable
internal fun rememberTvFocusRestorer(
    itemKeys: Collection<String>,
    firstKey: String?,
): TvFocusRestorer {
    var lastKey by rememberSaveable { mutableStateOf<String?>(null) }
    val requester = remember { FocusRequester() }
    val targetKey = lastKey?.takeIf { it in itemKeys } ?: firstKey
    TvInitialFocus(requester, key = targetKey)
    return remember(targetKey, requester) {
        TvFocusRestorer(targetKey, requester) { key -> lastKey = key }
    }
}

/** Attaches the restorer's requester to its target item. Focus recording
 * goes through the cards' own onFocus callbacks (focus lives on the inner
 * card surface, not the container this modifier lands on). */
internal fun Modifier.tvGridFocus(key: String, restorer: TvFocusRestorer): Modifier =
    if (key == restorer.targetKey) focusRequester(restorer.requester) else this

/**
 * One catalog poster: 2:3 artwork with title + year, opening detail on CENTER.
 * Fills its grid cell — column counts come from the owning [TvGrid].
 */
@Composable
internal fun MediaPosterCard(
    item: MediaItem,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocus: (() -> Unit)? = null,
) {
    TvMediaCard(
        onClick = onOpen,
        image = {
            AsyncImage(
                model = TmdbImageUrl.poster(item.posterPath),
                contentDescription = item.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        },
        modifier = modifier,
        aspectRatio = TvAspect.Poster,
        title = item.title,
        subtitle = item.year?.toString(),
        onLongClick = onLongClick,
        onFocus = onFocus,
    )
}

/**
 * One continue-watching card: landscape artwork with resume bar and S/E badge,
 * resuming playback on CENTER. Fills its grid cell — span 2 of 6 on home so
 * three landscape cards sit in a row.
 */
@Composable
internal fun ContinueEntryCard(
    entry: ContinueWatchingEntry,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
    onFocus: (() -> Unit)? = null,
) {
    TvMediaCard(
        onClick = onResume,
        image = {
            AsyncImage(
                model = TmdbImageUrl.poster(entry.posterPath),
                contentDescription = entry.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        },
        modifier = modifier,
        aspectRatio = TvAspect.Landscape,
        title = entry.title,
        progress = resumeProgress(entry.positionMs, entry.durationMs),
        badge = if (entry.season > 0 || entry.episode > 0) {
            stringResource(R.string.resume_badge, entry.season, entry.episode)
        } else {
            null
        },
        onFocus = onFocus,
    )
}
