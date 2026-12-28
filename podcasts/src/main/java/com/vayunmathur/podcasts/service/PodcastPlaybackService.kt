package com.vayunmathur.podcasts.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.vayunmathur.podcasts.MainActivity
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.domain.PlaybackDomain
import kotlin.math.abs

/**
 * Android Auto and phone Media3 [MediaLibraryService] owning [ExoPlayer],
 * [MediaLibrarySession], the browsable [PodcastLibraryTree], and custom
 * podcast transport actions (Skip Back 15s, Skip Forward 30s, Playback Speed).
 */
class PodcastPlaybackService : MediaLibraryService() {
    private var mediaSession: MediaLibrarySession? = null
    private lateinit var libraryTree: PodcastLibraryTree
    private val mainHandler = Handler(Looper.getMainLooper())

    private val playerListener =
        object : Player.Listener {
            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                updateCustomButtons()
            }
        }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        libraryTree = PodcastLibraryTree(this)

        val audioAttributes =
            AudioAttributes
                .Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build()

        val player =
            ExoPlayer
                .Builder(this)
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(true)
                .setSeekBackIncrementMs(DEFAULT_SKIP_BACK_MS)
                .setSeekForwardIncrementMs(DEFAULT_SKIP_FORWARD_MS)
                .build()
        player.addListener(playerListener)

        val launchIntent = Intent(this, MainActivity::class.java)
        val sessionActivity =
            PendingIntent.getActivity(
                this,
                0,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        mediaSession =
            MediaLibrarySession
                .Builder(this, player, PodcastLibraryCallback())
                .setSessionActivity(sessionActivity)
                .build()

        libraryTree.onLibraryChanged = {
            mainHandler.post { notifyBrowseChildrenChanged() }
        }
        updateCustomButtons()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    override fun onDestroy() {
        libraryTree.release()
        mainHandler.removeCallbacksAndMessages(null)
        mediaSession?.run {
            player.removeListener(playerListener)
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    @OptIn(UnstableApi::class)
    private fun notifyBrowseChildrenChanged() {
        val session = mediaSession ?: return
        libraryTree.refreshableParents().forEach { parentId ->
            session.notifyChildrenChanged(parentId, libraryTree.childCount(parentId), null)
        }
    }

    @OptIn(UnstableApi::class)
    private fun updateCustomButtons() {
        val session = mediaSession ?: return
        val speed = session.player.playbackParameters.speed
        val skipBackBtn =
            CommandButton
                .Builder(CommandButton.ICON_SKIP_BACK_15)
                .setDisplayName(getString(R.string.a11y_skip_back, DEFAULT_SKIP_BACK_SEC))
                .setSessionCommand(SessionCommand(ACTION_SKIP_BACK, Bundle.EMPTY))
                .build()
        val skipForwardBtn =
            CommandButton
                .Builder(CommandButton.ICON_SKIP_FORWARD_30)
                .setDisplayName(getString(R.string.a11y_skip_forward, DEFAULT_SKIP_FORWARD_SEC))
                .setSessionCommand(SessionCommand(ACTION_SKIP_FORWARD, Bundle.EMPTY))
                .build()
        val speedBtn =
            CommandButton
                .Builder(speedIconFor(speed))
                .setDisplayName("Speed ${PlaybackDomain.formatSpeed(speed)}")
                .setSessionCommand(SessionCommand(ACTION_CYCLE_SPEED, Bundle.EMPTY))
                .build()
        session.setMediaButtonPreferences(ImmutableList.of(skipBackBtn, skipForwardBtn, speedBtn))
    }

    @OptIn(UnstableApi::class)
    private inner class PodcastLibraryCallback : MediaLibrarySession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val base = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller).build()
            val commands =
                base.availableSessionCommands
                    .buildUpon()
                    .add(SessionCommand(ACTION_SKIP_BACK, Bundle.EMPTY))
                    .add(SessionCommand(ACTION_SKIP_FORWARD, Bundle.EMPTY))
                    .add(SessionCommand(ACTION_CYCLE_SPEED, Bundle.EMPTY))
                    .build()
            val result =
                MediaSession.ConnectionResult
                    .AcceptedResultBuilder(session, controller)
                    .setAvailableSessionCommands(commands)
                    .setAvailablePlayerCommands(base.availablePlayerCommands)
                    .build()
            return Futures.immediateFuture(result)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val player = session.player
            val result =
                when (customCommand.customAction) {
                    ACTION_SKIP_BACK -> {
                        val delta = args.getLong(EXTRA_DELTA_MS, DEFAULT_SKIP_BACK_MS)
                        player.seekTo((player.currentPosition - delta).coerceAtLeast(0L))
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                    ACTION_SKIP_FORWARD -> {
                        val delta = args.getLong(EXTRA_DELTA_MS, DEFAULT_SKIP_FORWARD_MS)
                        val dur = player.duration
                        val target =
                            if (dur > 0L) {
                                (player.currentPosition + delta).coerceAtMost(dur)
                            } else {
                                player.currentPosition + delta
                            }
                        player.seekTo(target)
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                    ACTION_CYCLE_SPEED -> {
                        val next = nextCarSpeed(player.playbackParameters.speed)
                        player.playbackParameters = PlaybackParameters(next, NORMAL_PITCH)
                        updateCustomButtons()
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                    else -> SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                }
            return Futures.immediateFuture(result)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(libraryTree.rootItem(), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            Futures.immediateFuture(
                LibraryResult.ofItemList(
                    ImmutableList.copyOf(paginatePodcastItems(libraryTree.children(parentId), page, pageSize)),
                    params,
                ),
            )

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item =
                libraryTree.item(mediaId)
                    ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            return Futures.immediateFuture(LibraryResult.ofItem(item, null))
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            val count = libraryTree.searchResults(query).size
            session.notifySearchResultChanged(browser, query, count, params)
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            Futures.immediateFuture(
                LibraryResult.ofItemList(
                    ImmutableList.copyOf(paginatePodcastItems(libraryTree.searchResults(query), page, pageSize)),
                    params,
                ),
            )

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val resolved = mutableListOf<MediaItem>()
            for (item in mediaItems) {
                val query = item.requestMetadata.searchQuery
                when {
                    !query.isNullOrBlank() -> resolved.addAll(libraryTree.searchPlayableItems(query))
                    item.localConfiguration?.uri != null -> resolved.add(item)
                    else -> libraryTree.resolveForPlayback(item.mediaId)?.let(resolved::add)
                }
            }
            return Futures.immediateFuture(resolved)
        }
    }

    /** Custom MediaSession command actions, seek increments, and car playback speed steps. */
    companion object {
        const val ACTION_SKIP_BACK = "com.vayunmathur.podcasts.ACTION_SKIP_BACK"
        const val ACTION_SKIP_FORWARD = "com.vayunmathur.podcasts.ACTION_SKIP_FORWARD"
        const val ACTION_CYCLE_SPEED = "com.vayunmathur.podcasts.ACTION_CYCLE_SPEED"
        const val EXTRA_DELTA_MS = "delta_ms"
        const val DEFAULT_SKIP_BACK_MS = 15_000L
        const val DEFAULT_SKIP_FORWARD_MS = 30_000L
        const val DEFAULT_SKIP_BACK_SEC = 15
        const val DEFAULT_SKIP_FORWARD_SEC = 30

        private const val NORMAL_PITCH = 1.0f
        private const val SPEED_EPSILON = 0.05f
        private const val SPEED_1_0 = 1.0f
        private const val SPEED_1_25 = 1.25f
        private const val SPEED_1_5 = 1.5f
        private const val SPEED_2_0 = 2.0f

        val CAR_SPEED_STEPS: List<Float> = listOf(SPEED_1_0, SPEED_1_25, SPEED_1_5, SPEED_2_0)

        /** Advances [currentSpeed] through `1× -> 1.25× -> 1.5× -> 2× -> 1×`. */
        fun nextCarSpeed(currentSpeed: Float): Float {
            val idx = CAR_SPEED_STEPS.indexOfFirst { abs(it - currentSpeed) < SPEED_EPSILON }
            return if (idx < 0) SPEED_1_25 else CAR_SPEED_STEPS[(idx + 1) % CAR_SPEED_STEPS.size]
        }

        /** Maps [speed] to the closest Media3 speed button icon constant. */
        @OptIn(UnstableApi::class)
        fun speedIconFor(speed: Float): Int =
            when {
                abs(speed - SPEED_1_0) < SPEED_EPSILON -> CommandButton.ICON_PLAYBACK_SPEED_1_0
                abs(speed - SPEED_1_25) < SPEED_EPSILON -> CommandButton.ICON_PLAYBACK_SPEED_1_2
                abs(speed - SPEED_1_5) < SPEED_EPSILON -> CommandButton.ICON_PLAYBACK_SPEED_1_5
                abs(speed - SPEED_2_0) < SPEED_EPSILON -> CommandButton.ICON_PLAYBACK_SPEED_2_0
                else -> CommandButton.ICON_PLAYBACK_SPEED
            }
    }
}

/** Slices a browse/search result list according to Media3's 0-based [page] and [pageSize]. */
internal fun paginatePodcastItems(
    items: List<MediaItem>,
    page: Int,
    pageSize: Int,
): List<MediaItem> {
    if (items.isEmpty() || page < 0 || pageSize <= 0) return emptyList()
    if (page == 0 && pageSize >= items.size) return items
    val fromIndex = page.toLong() * pageSize.toLong()
    if (fromIndex >= items.size) return emptyList()
    val toIndex = minOf(items.size.toLong(), fromIndex + pageSize.toLong()).toInt()
    return items.subList(fromIndex.toInt(), toIndex)
}
