package com.vayunmathur.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SwappedContent
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.music.R
import com.vayunmathur.music.Route
import com.vayunmathur.music.platform.AlbumArt
import com.vayunmathur.music.platform.Lyrics
import com.vayunmathur.music.platform.MusicActions
import com.vayunmathur.music.platform.NowPlayingUiState

/**
 * The phone player column: artwork/lyrics, song info, progress, controls.
 * Shared by the single-pane body and the Expanded player slot.
 */
@Composable
internal fun PlayerColumn(
    state: NowPlayingUiState,
    actions: MusicActions,
    backStack: NavBackStack<Route>,
    songId: Long?,
    leaving: Boolean,
    lyrics: Lyrics,
    currentIndex: Int,
    showLyrics: Boolean,
    onToggleLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        ArtworkOrLyricsCard(
            state = state,
            songId = songId,
            lyrics = lyrics,
            currentIndex = currentIndex,
            showLyrics = showLyrics,
            onToggleLyrics = onToggleLyrics,
            modifier = Modifier.weight(1f, fill = false).aspectRatio(1f),
        )
        PlayerInfoRow(state, backStack, songId, leaving)
        PlayerSeekSection(state, actions)
        PlayerTransportRow(state, actions)
    }
}

/**
 * Landscape-phone / short-window layout: artwork/lyrics on the left beside
 * song info, seek bar, and transport controls on the right so nothing clips.
 */
@Composable
internal fun CompactHeightPlayerRow(
    state: NowPlayingUiState,
    actions: MusicActions,
    backStack: NavBackStack<Route>,
    songId: Long?,
    leaving: Boolean,
    lyrics: Lyrics,
    currentIndex: Int,
    showLyrics: Boolean,
    onToggleLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Box(
            modifier = Modifier.weight(0.42f).fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            ArtworkOrLyricsCard(
                state = state,
                songId = songId,
                lyrics = lyrics,
                currentIndex = currentIndex,
                showLyrics = showLyrics,
                onToggleLyrics = onToggleLyrics,
                modifier = Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true),
            )
        }
        Column(
            modifier = Modifier.weight(0.58f).fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            PlayerInfoRow(state, backStack, songId, leaving)
            PlayerSeekSection(state, actions)
            PlayerTransportRow(state, actions)
        }
    }
}

@Composable
private fun ArtworkOrLyricsCard(
    state: NowPlayingUiState,
    songId: Long?,
    lyrics: Lyrics,
    currentIndex: Int,
    showLyrics: Boolean,
    onToggleLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val inspectMode = LocalInspectionMode.current
    val toggleLabel =
        stringResource(if (showLyrics) R.string.a11y_show_album_art else R.string.a11y_show_lyrics)
    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(24.dp))
                .clickable(onClickLabel = toggleLabel) { onToggleLyrics() }
                .then(if (inspectMode) Modifier.semantics { contentDescription = toggleLabel } else Modifier),
    ) {
        SwappedContent(showLyrics) { isShowingLyrics ->
            if (isShowingLyrics) {
                LyricsView(lyrics, currentIndex)
            } else {
                Card(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(24.dp),
                    elevation = CardDefaults.cardElevation(12.dp),
                ) {
                    AlbumArt(
                        state.artworkUri,
                        Modifier.fillMaxSize().then(
                            if (songId == null) {
                                Modifier
                            } else {
                                Modifier.sharedContainer("music-song-art-$songId")
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerInfoRow(
    state: NowPlayingUiState,
    backStack: NavBackStack<Route>,
    songId: Long?,
    leaving: Boolean,
) {
    val inspectMode = LocalInspectionMode.current
    val openArtistLabel = stringResource(R.string.a11y_open_artist)
    val openAlbumLabel = stringResource(R.string.a11y_open_album)
    val addToPlaylistDesc = stringResource(R.string.dialog_add_to_playlist)

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                state.title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    if (songId == null) {
                        Modifier
                    } else {
                        Modifier.sharedText("music-song-title-$songId")
                    },
            )
            val artistId = state.artistId
            Text(
                state.artist,
                style = MaterialTheme.typography.titleMedium,
                color =
                    if (artistId != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    (
                        when {
                            artistId != null && leaving ->
                                Modifier
                                    .clickable(role = Role.Button, onClickLabel = openArtistLabel) {
                                        backStack.add(Route.ArtistDetail(artistId))
                                    }.sharedText("music-artist-name-$artistId")
                            artistId != null ->
                                Modifier
                                    .clickable(role = Role.Button, onClickLabel = openArtistLabel) {
                                        backStack.add(Route.ArtistDetail(artistId))
                                    }.then(
                                        if (songId == null) {
                                            Modifier
                                        } else {
                                            Modifier.sharedText("music-song-artist-$songId")
                                        },
                                    )
                            songId != null -> Modifier.sharedText("music-song-artist-$songId")
                            else -> Modifier
                        }
                    ).then(
                        if (artistId != null && inspectMode) {
                            Modifier.semantics { contentDescription = openArtistLabel }
                        } else {
                            Modifier
                        },
                    ),
            )
            val albumId = state.albumId
            if (state.album.isNotEmpty()) {
                Text(
                    state.album,
                    style = MaterialTheme.typography.bodyMedium,
                    color =
                        if (albumId != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        if (albumId != null) {
                            Modifier
                                .clickable(role = Role.Button, onClickLabel = openAlbumLabel) {
                                    backStack.add(Route.AlbumDetail(albumId))
                                }.then(
                                    if (leaving) {
                                        Modifier.sharedText("music-album-title-$albumId")
                                    } else {
                                        Modifier
                                    },
                                ).then(
                                    if (inspectMode) {
                                        Modifier.semantics { contentDescription = openAlbumLabel }
                                    } else {
                                        Modifier
                                    },
                                )
                        } else {
                            Modifier
                        },
                )
            }
        }
        if (songId != null) {
            IconButton(
                onClick = { backStack.add(Route.AddToPlaylistDialog(songId)) },
                modifier = Modifier.semantics { contentDescription = addToPlaylistDesc },
            ) {
                IconMoreVert(tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
