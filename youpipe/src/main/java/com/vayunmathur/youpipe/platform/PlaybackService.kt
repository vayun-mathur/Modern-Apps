package com.vayunmathur.youpipe.platform
import android.content.Intent
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.vayunmathur.library.log.Log
import com.vayunmathur.youpipe.network.sabr.LocalDomPoTokenProvider
import com.vayunmathur.youpipe.network.sabr.SabrNgDashMediaSource
import com.vayunmathur.youpipe.network.sabr.SabrNgSessionStore
import com.vayunmathur.youpipe.platform.CastAudioTap
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getAndroidUserAgent
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getIosUserAgent
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getVisionOsUserAgent
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.isAndroidStreamingUrl
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.isIosStreamingUrl
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.isVisionOsStreamingUrl
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.isWebStreamingUrl

/** Playback Service: a media session service implementation for playback service. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    // Lock-free playhead snapshot updated on ExoPlayer's main looper and read off-thread
    // by SABR pump threads. Reading ExoPlayer.currentPosition off the application thread
    // throws IllegalStateException, so the pump interpolates from this volatile anchor.
    private data class PlayheadAnchor(
        val positionMs: Long,
        val realtimeMs: Long,
        val isPlaying: Boolean,
        val speed: Float,
    )

    @Volatile
    private var playheadAnchor: PlayheadAnchor? = null

    @Volatile
    private var servicePlayer: ExoPlayer? = null

    private fun buildDataSourceFactory(defaultUserAgent: String): DefaultDataSource.Factory {
        // Prefer HttpURLConnection-backed default datasource; SABR path uses library:network.
        // Inject per-request User-Agent via ResolvingDataSource so range/redirect code still inherits it.
        val httpFactory =
            DefaultHttpDataSource.Factory().apply {
                setUserAgent(defaultUserAgent)
                setConnectTimeoutMs(HTTP_TIMEOUT_MS)
                setReadTimeoutMs(HTTP_TIMEOUT_MS)
                setAllowCrossProtocolRedirects(true)
            }

        val resolvingFactory =
            androidx.media3.datasource.ResolvingDataSource.Factory(httpFactory) { dataSpec ->
                val url = dataSpec.uri.toString()
                val userAgent =
                    when {
                        isAndroidStreamingUrl(url) -> getAndroidUserAgent(null)
                        isIosStreamingUrl(url) -> getIosUserAgent(null)
                        isVisionOsStreamingUrl(url) -> getVisionOsUserAgent(null)
                        else -> defaultUserAgent
                    }
                val headers =
                    buildMap {
                        put("User-Agent", userAgent)
                        if (isWebStreamingUrl(url) || url.contains("/api/timedtext")) {
                            put("Origin", YOUTUBE_ORIGIN)
                            put("Referer", YOUTUBE_ORIGIN)
                        }
                        dataSpec.httpRequestHeaders.forEach { (k, v) ->
                            if (!k.equals("User-Agent", ignoreCase = true)) put(k, v)
                        }
                    }
                dataSpec.withRequestHeaders(headers)
            }

        val chunkedFactory = ChunkedYoutubeDataSource.Factory(resolvingFactory)

        return DefaultDataSource.Factory(this, chunkedFactory)
    }

    private fun buildCustomMediaSourceFactory(
        defaultMediaSourceFactory: DefaultMediaSourceFactory,
        dataSourceFactory: DefaultDataSource.Factory,
        sabrPlayheadMsProvider: () -> Long?,
        sabrPlaybackSpeedProvider: () -> Float,
    ): MediaSource.Factory =
        object : MediaSource.Factory {
            override fun createMediaSource(mediaItem: MediaItem): MediaSource {
                val subtitleSources = SubtitleMediaSources.buildSubtitleSources(mediaItem, dataSourceFactory)
                val baseMediaItem = SubtitleMediaSources.stripSubtitleConfigurations(mediaItem)

                // SABR: the sabr:// video URI carries both audio and video via one MediaSource.
                val vUri = baseMediaItem.localConfiguration?.uri
                if (vUri != null && vUri.scheme == "sabr") {
                    return createSabrSource(
                        baseMediaItem,
                        vUri.toString(),
                        subtitleSources,
                        sabrPlayheadMsProvider,
                        sabrPlaybackSpeedProvider,
                    )
                }

                val audioUriString =
                    baseMediaItem.localConfiguration?.tag as? String
                        ?: baseMediaItem.mediaMetadata.extras?.getString(EXTRA_AUDIO_URI)

                return if (audioUriString != null) {
                    val videoSource =
                        ProgressiveMediaSource
                            .Factory(dataSourceFactory)
                            .createMediaSource(baseMediaItem)
                    val audioSource =
                        ProgressiveMediaSource
                            .Factory(dataSourceFactory)
                            .createMediaSource(MediaItem.fromUri(audioUriString))
                    MergingMediaSource(
                        // adjustPeriodTimeOffsets=
                        true,
                        videoSource,
                        audioSource,
                        *subtitleSources.toTypedArray(),
                    )
                } else {
                    val videoSource = defaultMediaSourceFactory.createMediaSource(baseMediaItem)
                    SubtitleMediaSources.mergeWithSubtitles(videoSource, subtitleSources)
                }
            }

            override fun setDrmSessionManagerProvider(
                drmSessionManagerProvider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider,
            ) = apply { defaultMediaSourceFactory.setDrmSessionManagerProvider(drmSessionManagerProvider) }

            override fun setLoadErrorHandlingPolicy(
                loadErrorHandlingPolicy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy,
            ) = apply { defaultMediaSourceFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy) }

            override fun getSupportedTypes(): IntArray = defaultMediaSourceFactory.supportedTypes
        }

    private fun createSabrSource(
        mediaItem: MediaItem,
        videoUri: String,
        subtitleSources: List<MediaSource>,
        sabrPlayheadMsProvider: () -> Long?,
        sabrPlaybackSpeedProvider: () -> Float,
    ): MediaSource {
        val vUri = videoUri.toUri()
        val videoId =
            vUri.host
                ?: throw IllegalArgumentException("SABR media item is missing a video id: $videoUri")
        val vitag = vUri.getQueryParameter("v")?.toIntOrNull() ?: 0
        val extras = mediaItem.mediaMetadata.extras
        val rawAudioUri =
            mediaItem.localConfiguration?.tag as? String
                ?: extras?.getString(EXTRA_AUDIO_URI)
        var audioItag = extras?.getInt(EXTRA_AUDIO_ITAG, 0) ?: 0
        val audioTrackIdOverride: String? = extras?.getString(EXTRA_AUDIO_TRACK_ID)
        if (audioItag == 0 && rawAudioUri != null) {
            try {
                val aUri = rawAudioUri.toUri()
                if (aUri.scheme == "sabr") {
                    audioItag = aUri.getQueryParameter("a")?.toIntOrNull() ?: 0
                }
            } catch (e: IllegalArgumentException) {
                Log.dev("YouPipeSabr", "Failed to parse audio itag from $rawAudioUri", e)
            }
        }
        val provider = LocalDomPoTokenProvider.shared(applicationContext)
        val localization = Localization("en", "US")
        // Defer SABR info lookup/refresh, PO-token minting, and init-segment fetch to the SABR
        // source's background open path. If cached SABR info expired while paused, this transparently
        // fetches fresh info instead of failing on the main thread.
        val vAudioItag = audioItag
        val vAudioTrackId = audioTrackIdOverride
        val tokenMinter: (Boolean) -> ByteArray? = { force ->
            provider.getPoTokenBytes(videoId, force)
        }
        val specSupplier: () -> com.vayunmathur.youpipe.network.sabr.SabrNgSourceSpec = {
            val info = SabrNgSessionStore.getOrFetchExtractorInfo(videoId, localization)
            val poToken = tokenMinter(false)
            SabrNgSessionStore.createSourceSpec(
                videoId,
                vitag,
                vAudioItag,
                vAudioTrackId,
                info,
                poToken,
                localization,
                tokenMinter,
            )
        }
        val sabrSource =
            SabrNgDashMediaSource(
                this,
                mediaItem,
                videoId,
                specSupplier,
                tokenMinter,
                sabrPlayheadMsProvider,
                sabrPlaybackSpeedProvider,
            )
        return SubtitleMediaSources.mergeWithSubtitles(sabrSource, subtitleSources)
    }

    private fun buildRenderersFactory(): androidx.media3.exoplayer.DefaultRenderersFactory =
        object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            /**
             * Insert the cast PCM tap into the audio sink's processor chain.
             *
             * This is the hook the cast path needs: `CastAudioTap` sees the decoded samples on their
             * way to the speaker, so casting does not have to re-decode anything. It costs nothing
             * when no cast session is open - the tap has no output stream and drops the buffer - and
             * local muting still works, because `volume` is applied in the sink *after* the chain, so
             * the tap sees full-scale PCM either way.
             */
            @Suppress("DEPRECATION")
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink
                    .Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(
                        arrayOf(
                            androidx.media3.exoplayer.audio
                                .TeeAudioProcessor(CastAudioTap),
                        ),
                    ).build()

            @OptIn(ExperimentalApi::class)
            @Suppress("DEPRECATION")
            override fun buildTextRenderers(
                context: android.content.Context,
                output: androidx.media3.exoplayer.text.TextOutput,
                outputLooper: android.os.Looper,
                extensionRendererMode: Int,
                out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
            ) {
                super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
                out.filterIsInstance<androidx.media3.exoplayer.text.TextRenderer>().forEach { textRenderer ->
                    try {
                        textRenderer.experimentalSetLegacyDecodingEnabled(true)
                    } catch (e: IllegalStateException) {
                        Log.dev("YouPipeSubs", "Could not enable legacy text decoding", e)
                    }
                }
                if (out.none { it.trackType == androidx.media3.common.C.TRACK_TYPE_TEXT }) {
                    val tr =
                        androidx.media3.exoplayer.text
                            .TextRenderer(output, outputLooper)
                    try {
                        tr.experimentalSetLegacyDecodingEnabled(true)
                    } catch (e: IllegalStateException) {
                        Log.dev("YouPipeSubs", "Could not enable legacy text decoding on fallback renderer", e)
                    }
                    out.add(tr)
                }
            }
        }.setEnableDecoderFallback(true)
            .setExtensionRendererMode(
                androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
            )

    /** Shared constants and helpers for PlaybackService. */
    companion object {
        const val EXTRA_AUDIO_URI = "extra_audio_uri"
        const val EXTRA_AUDIO_TRACK_ID = "extra_audio_track_id"
        const val EXTRA_AUDIO_ITAG = "extra_audio_itag"
        private const val HTTP_TIMEOUT_MS = 30_000
        private const val YOUTUBE_ORIGIN = "https://www.youtube.com"

        @Volatile
        private var activePlayer: ExoPlayer? = null

        /**
         * Enables or disables video decoding on the live [ExoPlayer] instance from its main looper.
         * Used when the activity leaves the foreground (audio-only background playback) and returns.
         */
        fun setVideoTrackEnabled(enabled: Boolean) {
            val player = activePlayer ?: return
            android.os.Handler(player.applicationLooper).post {
                if (activePlayer !== player) return@post
                try {
                    player.trackSelectionParameters =
                        player.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled)
                            .build()
                } catch (e: IllegalStateException) {
                    Log.dev("YouPipePlayer", "Failed to toggle video track enabled=$enabled", e)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        val defaultUserAgent = "Mozilla/5.0 (Android 14; Mobile; rv:128.0) Gecko/128.0 Firefox/128.0"
        val dataSourceFactory = buildDataSourceFactory(defaultUserAgent)

        // Kept nullable (never coalesced to 0) so a missing player falls back to
        // segment-tracked progress in SabrNgSession instead of shadowing it with 0.
        // Interpolates from the main-thread anchor so the SABR pump thread never touches
        // ExoPlayer off its application looper.
        val sabrPlayheadMsProvider: () -> Long? = {
            val anchor = playheadAnchor
            if (anchor == null || servicePlayer == null) {
                null
            } else {
                val elapsed =
                    if (anchor.isPlaying) {
                        ((SystemClock.elapsedRealtime() - anchor.realtimeMs).coerceAtLeast(0L) * anchor.speed).toLong()
                    } else {
                        0L
                    }
                (anchor.positionMs + elapsed).coerceAtLeast(0L)
            }
        }

        val sabrPlaybackSpeedProvider: () -> Float = {
            playheadAnchor?.speed ?: 1f
        }

        // 1. Use delegation instead of inheritance
        val defaultMediaSourceFactory =
            DefaultMediaSourceFactory(this)
                .setDataSourceFactory(dataSourceFactory)

        val customMediaSourceFactory =
            buildCustomMediaSourceFactory(
                defaultMediaSourceFactory,
                dataSourceFactory,
                sabrPlayheadMsProvider,
                sabrPlaybackSpeedProvider,
            )

        val audioAttributes =
            AudioAttributes
                .Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build()

        Log.dev("YouPipeSubs", "Attempting to enable legacy text decoding")

        val renderersFactory = buildRenderersFactory()

        val player =
            ExoPlayer
                .Builder(this)
                .setRenderersFactory(renderersFactory)
                .setMediaSourceFactory(customMediaSourceFactory)
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(true)
                .build()

        player.addListener(
            object : Player.Listener {
                override fun onEvents(
                    player: Player,
                    events: Player.Events,
                ) {
                    refreshPlayheadAnchor(player)
                }
            },
        )
        servicePlayer = player
        activePlayer = player

        mediaSession =
            MediaSession
                .Builder(this, player)
                .setCallback(buildMediaSessionCallback())
                .build()
    }

    private fun buildMediaSessionCallback(): MediaSession.Callback =
        object : MediaSession.Callback {
            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: MutableList<MediaItem>,
            ): ListenableFuture<MutableList<MediaItem>> {
                val updatedItems =
                    mediaItems
                        .map { item ->
                            val extras = item.mediaMetadata.extras
                            val audioUri = extras?.getString(EXTRA_AUDIO_URI)
                            item
                                .buildUpon()
                                .setTag(audioUri)
                                .build()
                        }.toMutableList()
                return Futures.immediateFuture(updatedItems)
            }
        }

    private fun refreshPlayheadAnchor(player: Player) {
        val pos = player.currentPosition
        playheadAnchor =
            if (pos == C.TIME_UNSET) {
                null
            } else {
                PlayheadAnchor(
                    positionMs = pos.coerceAtLeast(0L),
                    realtimeMs = SystemClock.elapsedRealtime(),
                    isPlaying = player.isPlaying,
                    speed = player.playbackParameters.speed.takeIf { it > 0f } ?: 1f,
                )
            }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    // #810: crash after exiting fullscreen.
    // Exiting fullscreen (orientation restore, PiP auto-enter, or leaving the video) can
    // leave a MediaSessionService start intent in flight while the activity is already
    // backgrounded. On Android 12+ the startForeground() inside Media3's onStartCommand ->
    // stopSelfSafely then throws ForegroundServiceStartNotAllowedException (an
    // IllegalStateException) and ActivityThread takes down the whole process. Drop the
    // start instead of crashing; the session keeps its state for the next foreground start.
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int =
        try {
            super.onStartCommand(intent, flags, startId)
        } catch (e: IllegalStateException) {
            Log.error("YouPipePlayer", "PlaybackService start suppressed in background", e)
            try {
                stopSelf(startId)
            } catch (stopError: IllegalStateException) {
                Log.dev("YouPipePlayer", "stopSelf failed after suppressed start", stopError)
            }
            START_NOT_STICKY
        }

    override fun onDestroy() {
        playheadAnchor = null
        if (activePlayer === servicePlayer) activePlayer = null
        servicePlayer = null
        mediaSession?.run {
            player.stop()
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player?.isPlaying == true) {
            try {
                player.trackSelectionParameters =
                    player.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                        .build()
            } catch (e: IllegalStateException) {
                Log.dev("YouPipePlayer", "Failed to disable video track on task removal", e)
            }
            return
        }
        player?.let {
            it.pause()
            it.stop()
        }
        stopSelf()
    }

    override fun onUpdateNotification(
        session: MediaSession,
        startInForegroundRequired: Boolean,
    ) {
        if (session.player.playbackState == Player.STATE_IDLE ||
            session.player.playbackState == Player.STATE_ENDED
        ) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            return
        }
        super.onUpdateNotification(session, startInForegroundRequired)
    }
}
