package com.vayunmathur.uniflix.ui.tv

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvEmptyState
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.TvLoading
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.SubtitleTrack
import com.vayunmathur.uniflix.platform.DetailViewModel
import com.vayunmathur.uniflix.ui.AudioTrackOption
import com.vayunmathur.uniflix.ui.EmbeddedTextTrack
import com.vayunmathur.uniflix.ui.SKIP_MS
import com.vayunmathur.uniflix.ui.audioTrackForLanguage
import com.vayunmathur.uniflix.ui.embeddedTrackForLanguage
import com.vayunmathur.uniflix.ui.subtitleTrackForLanguage
import com.vayunmathur.uniflix.ui.rememberWatchPlayerState
import kotlinx.coroutines.delay

private const val OVERLAY_AUTO_HIDE_MS = 3000L

// DIALOG LOCAL EXCEPTION: the server/subtitle/quality pickers act on the live ExoPlayer in this screen (rendition heights from the current player, the position carried across a server switch, the subtitle track applied to the live player state); those live values cannot be serialised into TvRoute arguments, so the pickers cannot be route destinations yet.
/** Which picker dialog sits over the player, if any. */
private enum class WatchPicker { Server, Subtitles, Audio, Quality }

/**
 * TV watch: the phone's ExoPlayer state/logic ([rememberWatchPlayerState]) with a
 * D-pad overlay (see TvWatchOverlay).
 *
 * CENTER toggles overlay/play-pause, LEFT/RIGHT seek ±10s while the overlay is
 * hidden, BACK hides the overlay before exiting. Server/subtitle/quality pickers
 * are dialogs — no bottom sheets on a TV.
 */
@OptIn(UnstableApi::class)
@Composable
fun TvWatchPage(
    backStack: NavBackStack<TvRoute>,
    mediaType: String,
    tmdbId: Int,
    season: Int,
    episode: Int,
) {
    val type = mediaTypeOf(mediaType)
    val vm: DetailViewModel = viewModel()
    var startPositionMs by remember(tmdbId, season, episode) { mutableLongStateOf(0L) }
    LaunchedEffect(tmdbId, season, episode) {
        vm.load(type, tmdbId)
        vm.loadServers()
        startPositionMs = vm.startPosition(type, tmdbId, season, episode)
        vm.resolve(type, tmdbId, season, episode)
    }
    val state = vm.state
    val source = state.source

    var overlayVisible by remember { mutableStateOf(true) }
    var picker by remember { mutableStateOf<WatchPicker?>(null) }
    var selectedSubtitle by remember(source?.streamUrl) { mutableStateOf<SubtitleTrack?>(null) }
    var selectedEmbedded by remember(source?.streamUrl) { mutableStateOf<EmbeddedTextTrack?>(null) }
    var selectedAudio by remember(source?.streamUrl) { mutableStateOf<AudioTrackOption?>(null) }
    var subtitleTouched by remember(source?.streamUrl) { mutableStateOf(false) }
    var audioTouched by remember(source?.streamUrl) { mutableStateOf(false) }
    var selectedHeight by remember(source?.streamUrl) { mutableStateOf<Int?>(null) }
    var retryTicket by remember { mutableIntStateOf(0) }
    var carriedPosition by remember { mutableStateOf<Long?>(null) }

    val playerState = rememberWatchPlayerState(
        source = source,
        startPositionMs = carriedPosition ?: startPositionMs,
        selectedSubtitle = selectedSubtitle,
        selectedEmbeddedTextTrack = selectedEmbedded,
        maxHeight = selectedHeight,
        ticket = retryTicket,
        onRelease = { positionMs, durationMs ->
            val detail = vm.state.detail ?: return@rememberWatchPlayerState
            vm.savePosition(
                type, tmdbId, detail.title, detail.posterPath,
                season, episode, positionMs, durationMs,
            )
        },
        onClearPosition = { vm.clearPosition(type, tmdbId, season, episode) },
        selectedAudioTrack = selectedAudio,
    )
    val player = playerState.player

    // Saved language choices default the pickers on a new stream until the
    // viewer picks explicitly for this stream.
    LaunchedEffect(source?.streamUrl, source?.subtitles, state.preferredSubtitleLanguage) {
        if (!subtitleTouched) {
            selectedSubtitle =
                subtitleTrackForLanguage(source?.subtitles ?: emptyList(), state.preferredSubtitleLanguage)
        }
    }
    LaunchedEffect(source?.streamUrl, playerState.embeddedTextTracks, state.preferredSubtitleLanguage) {
        if (!subtitleTouched && source?.subtitles.isNullOrEmpty()) {
            selectedEmbedded =
                embeddedTrackForLanguage(playerState.embeddedTextTracks, state.preferredSubtitleLanguage)
        }
    }
    LaunchedEffect(source?.streamUrl, playerState.audioTracks, state.preferredAudioLanguage) {
        if (!audioTouched) {
            selectedAudio = audioTrackForLanguage(playerState.audioTracks, state.preferredAudioLanguage)
        }
    }

    // One automatic next-provider attempt on a licence/HTTP-class failure;
    // the ViewModel bounds this to a single attempt per source.
    LaunchedEffect(playerState.lastFailure) {
        val failure = playerState.lastFailure ?: return@LaunchedEffect
        if (failure.providerFallbackEligible) {
            carriedPosition = playerState.positionMs
            vm.tryProviderFallback(type, tmdbId, season, episode)
        }
    }

    LaunchedEffect(overlayVisible, playerState.isPlaying) {
        if (overlayVisible && playerState.isPlaying && picker == null) {
            delay(OVERLAY_AUTO_HIDE_MS)
            overlayVisible = false
        }
    }
    BackHandler(enabled = picker != null) { picker = null }
    BackHandler(enabled = picker == null && overlayVisible && player != null) { overlayVisible = false }

    val playFocus = remember { FocusRequester() }
    val loadErrorFocus = remember { FocusRequester() }

    val loading = state.resolving || (source == null && state.detail == null && state.resolveError == null)
    val noAddons = source == null && !state.resolving && state.providerMissing
    val loadFailed = source == null && !state.resolving && !state.providerMissing &&
        (state.detail != null || state.resolveError != null)
    if (loadFailed) TvInitialFocus(loadErrorFocus, key = state.resolveError)

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { event ->
                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (player == null) return@onPreviewKeyEvent false
                        if (picker != null) return@onPreviewKeyEvent false
                        if (!overlayVisible) overlayVisible = true else playerState.togglePlay()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        // Only when the overlay is hidden: CENTER reveals it. While the
                        // overlay is up, CENTER must reach the focused overlay button —
                        // consuming it here would make play/pause unreachable.
                        if (player == null || picker != null || overlayVisible) {
                            false
                        } else {
                            overlayVisible = true
                            true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (picker == null && !overlayVisible && player != null) {
                            overlayVisible = true
                            playerState.skipBy(-SKIP_MS)
                            true
                        } else {
                            false
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (picker == null && !overlayVisible && player != null) {
                            overlayVisible = true
                            playerState.skipBy(SKIP_MS)
                            true
                        } else {
                            false
                        }
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> {
                        player?.play(); true
                    }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        player?.pause(); true
                    }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        if (player != null) playerState.skipBy(SKIP_MS)
                        player != null
                    }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        if (player != null) playerState.skipBy(-SKIP_MS)
                        player != null
                    }
                    else -> false
                }
            },
    ) {
        player?.let {
            PlayerSurface(
                player = it,
                modifier = Modifier.fillMaxSize(),
                surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            )
        }
        if (playerState.cues.isNotEmpty()) {
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 132.dp, start = 48.dp, end = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                playerState.cues.forEach { cue ->
                    cue.text?.let { text ->
                        Text(
                            text = text.toString(),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.background(Color.Black.copy(alpha = 0.6f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        if (loading) TvLoading()
        if (noAddons) {
            TvEmptyState(
                title = stringResource(R.string.no_addons_title),
                body = stringResource(R.string.no_addons_body),
                action = {
                    TvButton(
                        text = stringResource(R.string.open_addon_manager),
                        onClick = {
                            backStack.pop()
                            backStack.setLast(TvRoute.Addons)
                        },
                        primary = true,
                    )
                },
            )
        }
        if (loadFailed) {
            Box(Modifier.fillMaxSize().semantics { liveRegion = LiveRegionMode.Polite }) {
                TvEmptyState(
                    title = state.resolveError ?: stringResource(R.string.no_results),
                    isError = true,
                    action = {
                        TvButton(
                            text = stringResource(UiR.string.retry),
                            onClick = { vm.resolve(type, tmdbId, season, episode) },
                            primary = true,
                            modifier = Modifier.focusRequester(loadErrorFocus),
                        )
                    },
                )
            }
        }
        playerState.playerError?.let { error ->
            TvPlaybackErrorPanel(
                error = error,
                onRetry = {
                    // Fresh re-resolve through the registry (new session /
                    // licence), never a replay of the dead source.
                    carriedPosition = playerState.positionMs
                    vm.retryResolve(type, tmdbId, season, episode)
                },
            )
        }
        if (overlayVisible && picker == null && player != null && !loading && !noAddons && !loadFailed &&
            playerState.playerError == null
        ) {
            TvWatchOverlay(
                title = state.detail?.title ?: "",
                serverLabel = source?.title ?: state.selectedServer ?: stringResource(R.string.server),
                showServerPicker = state.servers.size > 1,
                onOpenServerPicker = { picker = WatchPicker.Server },
                playerState = playerState,
                subtitleLabel = (selectedSubtitle?.let { it.displayName.ifBlank { it.language } }
                    ?: selectedEmbedded?.displayName) ?: stringResource(R.string.subtitles_cc),
                showSubtitlePicker = !source?.subtitles.isNullOrEmpty() || playerState.embeddedTextTracks.isNotEmpty(),
                onOpenSubtitlePicker = { picker = WatchPicker.Subtitles },
                audioLabel = selectedAudio?.displayName ?: stringResource(R.string.audio),
                showAudioPicker = playerState.audioTracks.size > 1,
                onOpenAudioPicker = { picker = WatchPicker.Audio },
                qualityLabel = selectedHeight?.let(::resolutionLabel) ?: stringResource(R.string.auto),
                showQualityPicker = playerState.videoHeights.isNotEmpty(),
                onOpenQualityPicker = { picker = WatchPicker.Quality },
                playFocus = playFocus,
                onBack = { backStack.pop() },
            )
        }
        when (picker) {
            WatchPicker.Server -> TvServerPickerDialog(
                servers = state.servers,
                selectedTitle = source?.title ?: state.selectedServer,
                onDismiss = { picker = null },
                onSelect = { server ->
                    carriedPosition = playerState.positionMs
                    vm.selectServer(type, tmdbId, season, episode, server)
                    picker = null
                },
            )
            WatchPicker.Subtitles -> TvSubtitlePickerDialog(
                subtitles = source?.subtitles ?: emptyList(),
                selected = selectedSubtitle,
                onDismiss = { picker = null },
                onSelect = {
                    subtitleTouched = true
                    selectedSubtitle = it
                    if (it != null) selectedEmbedded = null
                    vm.setPreferredSubtitleLanguage(it?.language)
                    picker = null
                },
                embeddedTextTracks = playerState.embeddedTextTracks,
                selectedEmbedded = selectedEmbedded,
                onSelectEmbedded = {
                    subtitleTouched = true
                    selectedEmbedded = it
                    if (it != null) selectedSubtitle = null
                    vm.setPreferredSubtitleLanguage(it?.language)
                    picker = null
                },
            )
            WatchPicker.Audio -> TvAudioPickerDialog(
                audioTracks = playerState.audioTracks,
                selected = selectedAudio,
                onDismiss = { picker = null },
                onSelect = {
                    audioTouched = true
                    selectedAudio = it
                    vm.setPreferredAudioLanguage(it?.language)
                    picker = null
                },
            )
            WatchPicker.Quality -> TvQualityPickerDialog(
                heights = playerState.videoHeights,
                selectedHeight = selectedHeight,
                onDismiss = { picker = null },
                onSelect = { selectedHeight = it; picker = null },
            )
            null -> Unit
        }
    }
}

/**
 * Playback-failure panel: provider-actionable error text under a short title,
 * with a Retry that resumes from the pre-failure position. Rendered instead of
 * the transport overlay. Scrollable: a 280-char error at large fonts would
 * otherwise push Retry off-screen.
 */
@Composable
internal fun TvPlaybackErrorPanel(error: String, onRetry: () -> Unit) {
    val retryFocus = remember { FocusRequester() }
    TvInitialFocus(retryFocus, key = error)
    Box(
        Modifier.fillMaxSize().semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 640.dp).verticalScroll(rememberScrollState())
                .padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.playback_failed),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center,
            )
            Text(
                text = error, style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            TvButton(
                text = stringResource(UiR.string.retry), onClick = onRetry, primary = true,
                modifier = Modifier.focusRequester(retryFocus).padding(top = 12.dp),
            )
        }
    }
}
