package com.vayunmathur.music.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.TopAppBarDefaults
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.isNavLeaving
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.platform.Lyrics
import com.vayunmathur.music.platform.MusicActions
import com.vayunmathur.music.platform.NowPlayingUiState
import com.vayunmathur.music.platform.PlaybackSource
import com.vayunmathur.music.platform.classifyLyrics
import com.vayunmathur.music.platform.currentLyricIndex
import com.vayunmathur.music.ui.components.CastButton

private val COMPACT_PLAYER_MAX_WIDTH = 560.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    state: NowPlayingUiState,
    actions: MusicActions,
    backStack: NavBackStack<Route>,
    /** Expanded queue panel. SongScreen fills it; previews leave it empty. */
    queue: @Composable (Modifier) -> Unit = {},
) {
    // Survives rotation and process death.
    var showLyrics by rememberSaveable { mutableStateOf(false) }

    AppScaffold(
        topBar = {
            TopAppBar(
                title = { },
                navigationIcon = { IconNavigation(backStack) },
                actions = {
                    CastButton(state = state)
                    val sourceName = state.sourceName
                    if (state.sourceId != null && sourceName != null) {
                        TextButton(onClick = {
                            fun goTo(route: Route) {
                                val stack = backStack.backStack
                                if (stack.getOrNull(stack.lastIndex - 1) == route) {
                                    backStack.pop()
                                } else {
                                    backStack.setLast(route)
                                }
                            }
                            when (val src = PlaybackSource.parse(state.sourceId)) {
                                PlaybackSource.AllSongs -> goTo(Route.Home)
                                is PlaybackSource.Album -> goTo(Route.AlbumDetail(src.albumId))
                                is PlaybackSource.Playlist -> goTo(Route.PlaylistDetail(src.playlistId))
                                is PlaybackSource.Artist -> goTo(Route.ArtistDetail(src.artistId))
                                null -> {}
                            }
                        }) {
                            Text(
                                stringResource(R.string.go_to_source, sourceName),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                    ),
            )
        },
    ) { padding ->
        PlayerBody(
            state = state,
            actions = actions,
            backStack = backStack,
            showLyrics = showLyrics,
            onShowLyricsChange = { showLyrics = it },
            modifier = Modifier.fillMaxSize().padding(padding),
            queue = queue,
        )
    }
}

/**
 * The player body: dispatches between Expanded (player beside Queue/Lyrics),
 * landscape phone (`isMediumWidth() && isCompactHeight()`), and portrait column.
 */
@Composable
private fun PlayerBody(
    state: NowPlayingUiState,
    actions: MusicActions,
    backStack: NavBackStack<Route>,
    showLyrics: Boolean,
    onShowLyricsChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    queue: @Composable (Modifier) -> Unit = {},
) {
    val songId = state.songId
    val leaving = isNavLeaving()
    val lyrics = remember(state.lyrics) { classifyLyrics(state.lyrics) }
    val currentIndex =
        remember(lyrics, state.positionMs) {
            (lyrics as? Lyrics.Timed)?.let { currentLyricIndex(it.lines, state.positionMs) } ?: -1
        }
    val onToggleLyrics = { onShowLyricsChange(!showLyrics) }

    if (isExpandedWidth()) {
        NowPlayingWideLayout(
            player = { playerModifier ->
                PlayerColumn(
                    state = state,
                    actions = actions,
                    backStack = backStack,
                    songId = songId,
                    leaving = leaving,
                    lyrics = lyrics,
                    currentIndex = currentIndex,
                    showLyrics = false,
                    onToggleLyrics = onToggleLyrics,
                    modifier = playerModifier.padding(horizontal = 28.dp),
                )
            },
            queue = { sideModifier ->
                ExpandedSidePane(
                    showLyrics = showLyrics,
                    onShowLyricsChange = onShowLyricsChange,
                    lyrics = lyrics,
                    currentIndex = currentIndex,
                    queue = queue,
                    modifier = sideModifier,
                )
            },
            modifier = modifier,
        )
        return
    }
    if (isMediumWidth() && isCompactHeight()) {
        CompactHeightPlayerRow(
            state = state,
            actions = actions,
            backStack = backStack,
            songId = songId,
            leaving = leaving,
            lyrics = lyrics,
            currentIndex = currentIndex,
            showLyrics = showLyrics,
            onToggleLyrics = onToggleLyrics,
            modifier = modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        return
    }
    DesktopMaxWidthContainer(
        modifier = modifier,
        maxWidth = COMPACT_PLAYER_MAX_WIDTH,
    ) {
        PlayerColumn(
            state = state,
            actions = actions,
            backStack = backStack,
            songId = songId,
            leaving = leaving,
            lyrics = lyrics,
            currentIndex = currentIndex,
            showLyrics = showLyrics,
            onToggleLyrics = onToggleLyrics,
            modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp),
        )
    }
}

@Composable
private fun ExpandedSidePane(
    showLyrics: Boolean,
    onShowLyricsChange: (Boolean) -> Unit,
    lyrics: Lyrics,
    currentIndex: Int,
    queue: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = paneContentMargin(), vertical = Spacing.sm),
        ) {
            SegmentedButton(
                selected = !showLyrics,
                onClick = { onShowLyricsChange(false) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                label = { Text(stringResource(R.string.label_queue)) },
            )
            SegmentedButton(
                selected = showLyrics,
                onClick = { onShowLyricsChange(true) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                label = { Text(stringResource(R.string.label_lyrics)) },
            )
        }
        if (showLyrics) {
            LyricsView(
                lyrics = lyrics,
                currentIndex = currentIndex,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else {
            queue(Modifier.weight(1f).fillMaxWidth())
        }
    }
}
