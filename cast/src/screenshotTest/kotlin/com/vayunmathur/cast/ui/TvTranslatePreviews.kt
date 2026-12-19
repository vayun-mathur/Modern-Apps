package com.vayunmathur.cast.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.cast.protocol.LyricLine
import com.vayunmathur.cast.protocol.NowPlaying
import com.vayunmathur.cast.protocol.PlaybackState
import com.vayunmathur.cast.R
import com.vayunmathur.cast.Route
import com.vayunmathur.cast.platform.PlaybackSnapshot
import com.vayunmathur.cast.platform.ReceiverFailure
import com.vayunmathur.cast.platform.ReceiverUiState
import com.vayunmathur.library.ui.PreviewStringCapture

private const val TV_TRANSLATE = "spec:width=960dp,height=540dp,dpi=320"

private val translateState = ReceiverUiState(
    deviceName = "Living Room TV",
    networkLabel = "HomeWi-Fi · 192.168.1.4",
)

private val translateNowPlaying = NowPlaying(
    title = "Midnight Run",
    author = "The Night Trains",
    album = "Northbound",
    lyrics = listOf(
        LyricLine(atMs = 0L, text = "City lights are fading"),
        LyricLine(atMs = 5_000L, text = "Northbound on the midnight run"),
    ),
)

private val pausedPlayback = PlaybackSnapshot(
    state = PlaybackState(
        positionMs = 62_000L,
        durationMs = 214_000L,
        playing = false,
        buffering = false,
        speed = 1.5f,
        hasNext = true,
        hasPrevious = true,
    ),
    receivedAtMs = 0L,
)

private val bufferingPlayback = PlaybackSnapshot(
    state = PlaybackState(
        positionMs = 62_000L,
        durationMs = 214_000L,
        playing = false,
        buffering = true,
        hasNext = true,
        hasPrevious = true,
    ),
    receivedAtMs = 0L,
)

private fun fixtureCoverBitmap(): ImageBitmap =
    Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        .apply { eraseColor(0xFF284162.toInt()) }
        .asImageBitmap()

/**
 * Non-store screenshot captures (`group = "translate"`) covering secondary TV states,
 * error variants, and accessibility labels so every UI string has a red-box entry in
 * `metadata_data/photos/cast-tv/strings.json` without cluttering the TV store listing.
 */
class TvTranslatePreviews {

    @PreviewTest
    @Preview(name = "90-ready-unknown-name", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview90ReadyUnknownName() {
        PreviewStringCapture {
            CastTvTheme {
                ReceiverContent(route = Route.Ready, state = translateState.copy(deviceName = ""))
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-pairing-new-code", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview91PairingNewCode() {
        PreviewStringCapture {
            CastTvTheme {
                ReceiverContent(
                    route = Route.Pairing(
                        senderName = "Pixel 9",
                        code = "654321",
                        attemptsLeft = 3,
                        codeChanged = true,
                    ),
                    state = translateState,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-failed-no-decoder", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview92FailedNoDecoder() {
        PreviewStringCapture {
            CastTvTheme {
                ReceiverContent(route = Route.Failed(reason = ReceiverFailure.NoDecoder), state = translateState)
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-failed-no-audio-decoder", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview93FailedNoAudioDecoder() {
        PreviewStringCapture {
            CastTvTheme {
                ReceiverContent(route = Route.Failed(reason = ReceiverFailure.NoAudioDecoder), state = translateState)
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-failed-missing-codec-config", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview94FailedMissingCodecConfig() {
        PreviewStringCapture {
            CastTvTheme {
                ReceiverContent(
                    route = Route.Failed(reason = ReceiverFailure.MissingCodecConfig),
                    state = translateState,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-now-playing-paused-artwork", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview95NowPlayingPausedArtwork() {
        PreviewStringCapture {
            CastTvTheme {
                val cover = remember { fixtureCoverBitmap() }
                Box(Modifier.fillMaxSize().background(Color(0xFF101418))) {
                    NowPlayingScreen(
                        nowPlaying = translateNowPlaying,
                        snapshot = pausedPlayback,
                        sourceName = "Music",
                        positionMs = { 62_000L },
                        artwork = null,
                        initialCover = cover,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-now-playing-buffering", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview96NowPlayingBuffering() {
        PreviewStringCapture {
            CastTvTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF101418))) {
                    NowPlayingScreen(
                        nowPlaying = translateNowPlaying,
                        snapshot = bufferingPlayback,
                        sourceName = "Music",
                        positionMs = { 62_000L },
                        artwork = null,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-transport-paused-speed", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview97TransportPausedSpeed() {
        PreviewStringCapture {
            CastTvTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF202830))) {
                    TransportOverlay(
                        snapshot = pausedPlayback,
                        sourceName = "Music",
                        nowPlaying = translateNowPlaying,
                        positionMs = { 62_000L },
                        scrubbing = false,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-settings-unavailable", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview98SettingsUnavailable() {
        PreviewStringCapture {
            CastTvTheme {
                Box(Modifier.fillMaxSize()) {
                    ReceiverContent(route = Route.Ready, state = translateState.copy(localNetworkBlocked = true))
                    Snackbar(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    ) {
                        Text(
                            text = stringResource(R.string.tv_settings_unavailable),
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-ready-auto-open-hint", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview99ReadyAutoOpenHint() {
        PreviewStringCapture {
            CastTvTheme {
                ReadyScreen(
                    deviceName = translateState.deviceName,
                    networkLabel = translateState.networkLabel,
                    showAutoOpenHint = true,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "100-connected", device = TV_TRANSLATE, group = "translate")
    @Composable
    fun Preview100Connected() {
        PreviewStringCapture {
            CastTvTheme {
                ReceiverContent(
                    route = Route.Connected(senderName = "Pixel 9"),
                    state = translateState,
                )
            }
        }
    }
}
