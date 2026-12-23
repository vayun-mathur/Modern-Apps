package com.vayunmathur.youpipe

import android.content.Intent
import android.content.res.Configuration
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.youpipe.data.SubscriptionRepository
import com.vayunmathur.youpipe.intents.YouPipeLaunchIntent
import com.vayunmathur.youpipe.platform.CastPlayback
import com.vayunmathur.youpipe.platform.DEFAULT_PAGE_KEY
import com.vayunmathur.youpipe.platform.PlaybackService
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import com.vayunmathur.youpipe.platform.YouPipeViewModelFactory
import com.vayunmathur.youpipe.platform.defaultBackStack

/** Main Activity: a ma activity implementation for main activity. */
class MainActivity : MaActivity() {
    private val youPipeViewModel: YouPipeViewModel by viewModels {
        YouPipeViewModelFactory(
            application,
            SubscriptionRepository.get(application),
        )
    }
    private lateinit var initialBackStack: List<Route>

    override fun onCreateBeforeContent() {
        // Touch the VM so its init { setupHourlyTask(...) } runs at startup
        // (replaces the previous LaunchedEffect(Unit) in setContent).
        youPipeViewModel
        initialBackStack = resolveInitialBackStack(intent)
    }

    @Composable
    override fun Content() {
        OfflineAware {
            // XR: spatial panel on headsets, direct render everywhere else.
            // (ui.tv.TvMainActivity is a separate activity and is not wrapped.)
            SpatialAppHost {
                Navigation(initialBackStack, youPipeViewModel)
            }
        }
    }

    /**
     * Decide the initial backstack at launch. A shared YouTube URL (ACTION_SEND) routes to the
     * video, optionally seeding an add-to-Watch-later or add-to-playlist dialog depending on which
     * share target was tapped. Otherwise a `watch` deep-link wins; failing that, fall back to the
     * user's chosen default page (see [DEFAULT_PAGE_KEY]), defaulting to Home. Read synchronously
     * here because this runs in [onCreate] before `setContent`.
     */
    private fun resolveInitialBackStack(intent: Intent): List<Route> =
        when (val launch = YouPipeLaunchIntent.fromIntent(intent, packageName)) {
            YouPipeLaunchIntent.OpenSettings -> listOf(Route.Settings)
            is YouPipeLaunchIntent.AddToWatchLater ->
                listOf(Route.Home, Route.VideoPage(launch.videoId), Route.AddToWatchLater(launch.videoId))
            is YouPipeLaunchIntent.AddToPlaylist -> listOf(
                Route.Home,
                Route.VideoPage(launch.videoId),
                Route.AddToPlaylist(launch.videoId, includeWatchLater = false),
            )
            is YouPipeLaunchIntent.OpenVideo -> listOf(Route.Home, Route.VideoPage(launch.videoId))
            YouPipeLaunchIntent.Default ->
                defaultBackStack(DataStoreUtils.getInstance(this).getString(DEFAULT_PAGE_KEY))
        }
    override fun onStart() {
        super.onStart()
        // Re-enable video decoding whenever the app returns to the foreground (either full
        // VideoPage or the in-app mini-player live thumbnail).
        PlaybackService.setVideoTrackEnabled(true)
    }

    override fun onStop() {
        super.onStop()
        // Switch to audio-only background mode once no visible UI (including PiP) remains on
        // screen, saving bandwidth and decoder power while keeping audio playing continuously.
        // Skip during configuration changes (rotation) and active TV casting.
        if (!isChangingConfigurations && CastPlayback.state.value !is CastPlayback.State.Casting) {
            PlaybackService.setVideoTrackEnabled(false)
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // Previously we stopped PlaybackService when PiP closed (isFinishing). New behavior:
        // Keep audio playing and switch to audio-only when PiP is dismissed. PlaybackService
        // handles the audio-only switch via track selection override; we do NOT stop it here.
    }

    override fun onDestroy() {
        // Only stop service when truly destroying the whole activity, not when entering PiP.
        // When the user swipes away PiP window, system destroys activity with isFinishing=true,
        // but we want to KEEP audio (background playback). So we do NOT stop service here.
        // PlaybackService's own onTaskRemoved will handle final cleanup when notification is
        // dismissed or user explicitly stops.
        super.onDestroy()
    }
}
