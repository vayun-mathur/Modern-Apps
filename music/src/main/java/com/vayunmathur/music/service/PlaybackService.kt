package com.vayunmathur.music.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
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
import com.vayunmathur.library.log.Log
import com.vayunmathur.music.MainActivity
import com.vayunmathur.music.intents.AudioPreviewUriValidator
import com.vayunmathur.music.platform.FormFactor
import com.vayunmathur.music.platform.nextRepeatMode

/**
 * Playback + media-browse service.
 *
 * Extends [MediaLibraryService] to serve the phone app, Android Auto, and MA Auto
 * from a single [CastingPlayer]-backed session. Exposes custom Shuffle, Repeat,
 * and Favorite playback actions so head units and notifications render interactive
 * transport controls alongside the browse tree from [MusicLibraryTree].
 */
class PlaybackService : MediaLibraryService() {
    private var mediaSession: MediaLibrarySession? = null
    private lateinit var libraryTree: MusicLibraryTree
    private var castQueue: CastQueue? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val playerListener =
        object : Player.Listener {
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = updateNotificationButtons()

            override fun onRepeatModeChanged(repeatMode: Int) = updateNotificationButtons()

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int,
            ) {
                mediaItem?.let { libraryTree.markPlayed(listOf(it.mediaId)) }
                updateNotificationButtons()
            }
        }

    /** Custom media-session command actions for [PlaybackService]. */
    companion object {
        const val ACTION_SHUFFLE = "ACTION_SHUFFLE"
        const val ACTION_REPEAT = "ACTION_REPEAT"
        const val ACTION_FAVORITE = "ACTION_FAVORITE"
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        if (FormFactor.isWatch(this)) return

        libraryTree = MusicLibraryTree(this)

        val audioAttributes =
            AudioAttributes
                .Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build()

        val local =
            ExoPlayer
                .Builder(this)
                .setDeviceVolumeControlEnabled(true)
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(true)
                .build()
        val player = CastingPlayer(local)
        castQueue = CastQueue(this, local)

        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        mediaSession =
            MediaLibrarySession
                .Builder(this, player, MediaSessionCallback())
                .setSessionActivity(pendingIntent)
                .build()

        libraryTree.onLibraryChanged = {
            mainHandler.post {
                notifyBrowseChildrenChanged()
                updateNotificationButtons()
            }
        }

        player.addListener(playerListener)
        updateNotificationButtons()
    }

    @OptIn(UnstableApi::class)
    private fun notifyBrowseChildrenChanged() {
        val session = mediaSession ?: return
        libraryTree.refreshableParents().forEach { parentId ->
            session.notifyChildrenChanged(parentId, libraryTree.childCount(parentId), null)
        }
    }

    /** Publishes Shuffle, Repeat, and Favorite buttons to the Media3 session and head-unit UI. */
    @OptIn(UnstableApi::class)
    private fun updateNotificationButtons() {
        val session = mediaSession ?: return
        val player = session.player

        val shuffleIcon =
            if (player.shuffleModeEnabled) {
                CommandButton.ICON_SHUFFLE_ON
            } else {
                CommandButton.ICON_SHUFFLE_OFF
            }
        val shuffleBtn =
            CommandButton
                .Builder(shuffleIcon)
                .setDisplayName(if (player.shuffleModeEnabled) "Shuffle on" else "Shuffle")
                .setSessionCommand(SessionCommand(ACTION_SHUFFLE, Bundle.EMPTY))
                .build()

        val repeatIcon =
            when (player.repeatMode) {
                Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
                Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
                else -> CommandButton.ICON_REPEAT_OFF
            }
        val repeatLabel =
            when (player.repeatMode) {
                Player.REPEAT_MODE_ONE -> "Repeat one"
                Player.REPEAT_MODE_ALL -> "Repeat all"
                else -> "Repeat"
            }
        val repeatBtn =
            CommandButton
                .Builder(repeatIcon)
                .setDisplayName(repeatLabel)
                .setSessionCommand(SessionCommand(ACTION_REPEAT, Bundle.EMPTY))
                .build()

        val isFav = libraryTree.isFavorite(player.currentMediaItem?.mediaId)
        val favoriteIcon =
            if (isFav) {
                CommandButton.ICON_HEART_FILLED
            } else {
                CommandButton.ICON_HEART_UNFILLED
            }
        val favoriteBtn =
            CommandButton
                .Builder(favoriteIcon)
                .setDisplayName(if (isFav) "Unfavorite" else "Favorite")
                .setSessionCommand(SessionCommand(ACTION_FAVORITE, Bundle.EMPTY))
                .build()

        session.setMediaButtonPreferences(ImmutableList.of(shuffleBtn, repeatBtn, favoriteBtn))
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    @OptIn(UnstableApi::class)
    private inner class MediaSessionCallback : MediaLibrarySession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val base = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller).build()
            val sessionCommands =
                base.availableSessionCommands
                    .buildUpon()
                    .add(SessionCommand(ACTION_SHUFFLE, Bundle.EMPTY))
                    .add(SessionCommand(ACTION_REPEAT, Bundle.EMPTY))
                    .add(SessionCommand(ACTION_FAVORITE, Bundle.EMPTY))
                    .build()
            val result =
                MediaSession.ConnectionResult
                    .AcceptedResultBuilder(session, controller)
                    .setAvailableSessionCommands(sessionCommands)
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
            val result =
                when (customCommand.customAction) {
                    ACTION_SHUFFLE -> {
                        session.player.shuffleModeEnabled = !session.player.shuffleModeEnabled
                        updateNotificationButtons()
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                    ACTION_REPEAT -> {
                        session.player.repeatMode = nextRepeatMode(session.player.repeatMode)
                        updateNotificationButtons()
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                    ACTION_FAVORITE -> {
                        libraryTree.toggleFavorite(session.player.currentMediaItem?.mediaId)
                        updateNotificationButtons()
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
                    ImmutableList.copyOf(paginateItems(libraryTree.children(parentId), page, pageSize)),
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
                    ImmutableList.copyOf(paginateItems(libraryTree.searchResults(query), page, pageSize)),
                    params,
                ),
            )

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val samePackage = controller.packageName == packageName
            val resolved = mutableListOf<MediaItem>()
            for (item in mediaItems) {
                val query = item.requestMetadata.searchQuery
                val localUri = item.localConfiguration?.uri
                when {
                    !query.isNullOrBlank() -> resolved.addAll(libraryTree.searchPlayableSongs(query))
                    localUri != null -> {
                        val allowed =
                            samePackage ||
                                AudioPreviewUriValidator.isSafeExternalMediaUri(this@PlaybackService, localUri)
                        if (allowed) {
                            resolved.add(item)
                        } else {
                            Log.status(
                                "PlaybackService",
                                "Rejected unsafe external media URI from ${controller.packageName}",
                            )
                        }
                    }
                    else -> libraryTree.resolveForPlayback(item.mediaId)?.let { resolved.add(it) }
                }
            }
            return Futures.immediateFuture(resolved)
        }
    }

    override fun onDestroy() {
        if (FormFactor.isWatch(this)) {
            super.onDestroy()
            return
        }
        libraryTree.release()
        mainHandler.removeCallbacksAndMessages(null)
        castQueue?.release()
        castQueue = null
        mediaSession?.run {
            player.removeListener(playerListener)
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
