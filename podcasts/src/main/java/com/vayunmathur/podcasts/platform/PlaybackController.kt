package com.vayunmathur.podcasts.platform

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.vayunmathur.library.log.Log
import com.vayunmathur.podcasts.data.PodcastsRepository
import com.vayunmathur.podcasts.domain.ChapterMark
import com.vayunmathur.podcasts.domain.PlayableItem
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.domain.SleepTimerMode
import com.vayunmathur.podcasts.domain.SleepTimerState
import com.vayunmathur.podcasts.service.PodcastPlaybackService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException

/**
 * Application-scoped Media3 controller binding UI and ViewModel to [PodcastPlaybackService].
 *
 * Persists exact resume positions to [PodcastsRepository], enforces pitch-corrected playback
 * speed (`0.5×`–`3.0×`), drives the sleep timer countdown/end-of-episode stop, and tracks
 * the active chapter marker.
 */
class PlaybackController private constructor(
    context: Context,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private val appContext = context.applicationContext
    private val repository = PodcastsRepository.get(appContext)
    private val scope = CoroutineScope(mainDispatcher + SupervisorJob())
    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var pendingItem: PlayableItem? = null
    private var progressJob: Job? = null
    private var sleepJob: Job? = null
    private var onItemCompleted: (suspend (PlayableItem) -> Unit)? = null

    private val _currentItem = MutableStateFlow<PlayableItem?>(null)
    val currentItem: StateFlow<PlayableItem?> = _currentItem.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(PlaybackDomain.DEFAULT_SPEED)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _sleepTimer = MutableStateFlow(SleepTimerState())
    val sleepTimer: StateFlow<SleepTimerState> = _sleepTimer.asStateFlow()

    private val _activeChapter = MutableStateFlow<ChapterMark?>(null)
    val activeChapter: StateFlow<ChapterMark?> = _activeChapter.asStateFlow()

    private val playerListener =
        object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                _isPlaying.value = playing
                if (!playing) persistCurrentPosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val player = controller ?: return
                val dur = player.duration.coerceAtLeast(0L)
                if (dur > 0L) _durationMs.value = dur
                val pos = player.currentPosition.coerceAtLeast(0L)
                _positionMs.value = pos
                updateActiveChapter(pos)
                if (playbackState == Player.STATE_ENDED) handlePlaybackEnded()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val pos = controller?.currentPosition?.coerceAtLeast(0L) ?: return
                _positionMs.value = pos
                updateActiveChapter(pos)
            }
        }

    init {
        connectController()
    }

    /** Registers a callback invoked when an item finishes playing (for Up Next auto-advance). */
    fun setOnItemCompletedListener(listener: suspend (PlayableItem) -> Unit) {
        onItemCompleted = listener
    }

    /** Starts playing [item], resuming from its saved position with pitch-corrected speed. */
    fun playItem(item: PlayableItem) {
        persistCurrentPosition()
        _currentItem.value = item
        val speed = PlaybackDomain.clampSpeed(item.playbackSpeed)
        _playbackSpeed.value = speed
        val startPos = PlaybackDomain.computeResumeStart(item.resumePositionMs, item.durationMs)
        _positionMs.value = startPos
        _durationMs.value = item.durationMs.coerceAtLeast(0L)
        updateActiveChapter(startPos)
        val player = controller
        if (player == null) {
            pendingItem = item
            connectController()
            return
        }
        pendingItem = null
        loadIntoPlayer(player, item, startPos, speed)
    }

    /** Toggles play/pause, replaying from the start if currently at `STATE_ENDED`. */
    fun togglePlayPause() {
        val player = controller ?: return
        if (player.isPlaying) {
            player.pause()
            persistCurrentPosition()
            return
        }
        if (player.playbackState == Player.STATE_ENDED && player.mediaItemCount > 0) {
            player.seekTo(0, 0L)
        } else if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
            player.prepare()
        }
        player.play()
    }

    /** Seeks to [positionMs] and immediately updates position/chapter state and Room. */
    fun seekTo(positionMs: Long) {
        val dur = _durationMs.value
        val clamped = if (dur > 0L) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
        controller?.seekTo(clamped)
        _positionMs.value = clamped
        updateActiveChapter(clamped)
        persistCurrentPosition()
    }

    /** Skips backward by [seconds] seconds (default 15s). */
    fun skipBack(seconds: Int = PlaybackDomain.DEFAULT_SKIP_BACK_SEC) {
        val delta = seconds.coerceAtLeast(1) * MILLIS_PER_SECOND
        seekTo((_positionMs.value - delta).coerceAtLeast(0L))
    }

    /** Skips forward by [seconds] seconds (default 30s). */
    fun skipForward(seconds: Int = PlaybackDomain.DEFAULT_SKIP_FORWARD_SEC) {
        val delta = seconds.coerceAtLeast(1) * MILLIS_PER_SECOND
        seekTo(_positionMs.value + delta)
    }

    /** Sets pitch-corrected playback speed (`0.5×`–`3.0×`) and persists per-book/show override. */
    fun setSpeed(speed: Float) {
        val clamped = PlaybackDomain.clampSpeed(speed)
        _playbackSpeed.value = clamped
        controller?.playbackParameters = PlaybackParameters(clamped, NORMAL_PITCH)
        val item = _currentItem.value ?: return
        _currentItem.value = item.copy(playbackSpeed = clamped)
        scope.launch { repository.saveSpeedForItem(item.id, item.isAudiobook, clamped) }
    }

    /** Configures or cancels the sleep timer. */
    fun setSleepTimer(mode: SleepTimerMode) {
        sleepJob?.cancel()
        sleepJob = null
        val state = PlaybackDomain.startSleepTimer(mode)
        _sleepTimer.value = state
        if (state.mode is SleepTimerMode.Minutes) {
            sleepJob =
                scope.launch {
                    while (true) {
                        delay(SLEEP_TICK_MS)
                        val (next, shouldPause) = PlaybackDomain.tickSleepTimer(_sleepTimer.value, SLEEP_TICK_MS)
                        _sleepTimer.value = next
                        if (shouldPause) {
                            controller?.pause()
                            persistCurrentPosition()
                            break
                        }
                    }
                }
        }
    }

    /** Releases the MediaController binding and internal coroutines. */
    fun release() {
        persistCurrentPosition()
        progressJob?.cancel()
        sleepJob?.cancel()
        controller?.removeListener(playerListener)
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        scope.cancel()
    }

    private fun connectController() {
        if (controller != null || controllerFuture != null) return
        val token = SessionToken(appContext, ComponentName(appContext, PodcastPlaybackService::class.java))
        val future =
            MediaController
                .Builder(appContext, token)
                .setListener(
                    object : MediaController.Listener {
                        override fun onDisconnected(disconnected: MediaController) {
                            if (controller === disconnected) {
                                disconnected.removeListener(playerListener)
                                controller = null
                                controllerFuture = null
                                _isPlaying.value = false
                                progressJob?.cancel()
                            }
                        }
                    },
                ).buildAsync()
        controllerFuture = future
        future.addListener({ onControllerConnected(future) }, ContextCompat.getMainExecutor(appContext))
    }

    private fun onControllerConnected(future: ListenableFuture<MediaController>) {
        if (controllerFuture !== future) return
        try {
            val connected = future.get()
            connected.addListener(playerListener)
            controller = connected
            _isPlaying.value = connected.isPlaying
            val pending = pendingItem
            if (pending != null) {
                pendingItem = null
                val startPos = PlaybackDomain.computeResumeStart(pending.resumePositionMs, pending.durationMs)
                loadIntoPlayer(connected, pending, startPos, PlaybackDomain.clampSpeed(pending.playbackSpeed))
            }
            startProgressLoop()
        } catch (e: IllegalStateException) {
            controllerFuture = null
            Log.error(TAG, "MediaController init failed", e)
        } catch (e: SecurityException) {
            controllerFuture = null
            Log.error(TAG, "MediaController permission denied", e)
        } catch (e: CancellationException) {
            controllerFuture = null
            Log.error(TAG, "MediaController connection cancelled", e)
        } catch (e: ExecutionException) {
            controllerFuture = null
            Log.error(TAG, "MediaController execution failed", e)
        } catch (e: InterruptedException) {
            controllerFuture = null
            Thread.currentThread().interrupt()
            Log.error(TAG, "MediaController interrupted", e)
        }
    }

    private fun loadIntoPlayer(
        player: MediaController,
        item: PlayableItem,
        startPosMs: Long,
        speed: Float,
    ) {
        val metadataBuilder =
            MediaMetadata
                .Builder()
                .setTitle(item.title)
                .setArtist(item.subtitle)
        item.artworkUri?.takeIf { it.isNotBlank() }?.let { metadataBuilder.setArtworkUri(it.toUri()) }
        val mediaItem =
            MediaItem
                .Builder()
                .setMediaId(item.id)
                .setUri(item.mediaUri.toUri())
                .setMediaMetadata(metadataBuilder.build())
                .build()
        player.stop()
        player.setMediaItem(mediaItem, startPosMs)
        player.playbackParameters = PlaybackParameters(speed, NORMAL_PITCH)
        player.prepare()
        player.play()
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob =
            scope.launch {
                _isPlaying.collectLatest { playing ->
                    if (!playing) return@collectLatest
                    var ticks = 0
                    while (true) {
                        controller?.let { p ->
                            val pos = p.currentPosition.coerceAtLeast(0L)
                            val dur = p.duration.coerceAtLeast(0L)
                            _positionMs.value = pos
                            if (dur > 0L) _durationMs.value = dur
                            updateActiveChapter(pos)
                        }
                        ticks++
                        if (ticks % PERSIST_INTERVAL_TICKS == 0) persistCurrentPosition()
                        delay(PROGRESS_TICK_MS)
                    }
                }
            }
    }

    private fun handlePlaybackEnded() {
        val item = _currentItem.value ?: return
        val dur = _durationMs.value.coerceAtLeast(item.durationMs).coerceAtLeast(1L)
        scope.launch {
            repository.saveProgress(item.id, item.isAudiobook, dur, dur)
            if (_sleepTimer.value.mode == SleepTimerMode.EndOfEpisode) {
                _sleepTimer.value = SleepTimerState(SleepTimerMode.Off, 0L)
                controller?.pause()
            } else {
                onItemCompleted?.invoke(item)
            }
        }
    }

    private fun persistCurrentPosition() {
        val item = _currentItem.value ?: return
        val pos = _positionMs.value
        val dur = _durationMs.value.coerceAtLeast(item.durationMs)
        scope.launch { repository.saveProgress(item.id, item.isAudiobook, pos, dur) }
    }

    private fun updateActiveChapter(posMs: Long) {
        val chapters = _currentItem.value?.chapters.orEmpty()
        _activeChapter.value = PlaybackDomain.chapterAt(chapters, posMs)
    }

    /** Process-wide singleton accessor for [PlaybackController]. */
    companion object {
        private const val TAG = "PlaybackController"
        private const val NORMAL_PITCH = 1.0f
        private const val MILLIS_PER_SECOND = 1_000L
        private const val PROGRESS_TICK_MS = 1_000L
        private const val SLEEP_TICK_MS = 1_000L
        private const val PERSIST_INTERVAL_TICKS = 5

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: PlaybackController? = null

        fun getInstance(context: Context): PlaybackController =
            instance ?: synchronized(this) {
                instance ?: PlaybackController(context.applicationContext).also { instance = it }
            }
    }
}
