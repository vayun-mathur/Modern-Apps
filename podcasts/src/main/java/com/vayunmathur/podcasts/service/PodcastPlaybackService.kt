package com.vayunmathur.podcasts.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.vayunmathur.podcasts.MainActivity
import com.vayunmathur.podcasts.R

/**
 * Background Media3 playback service owning [ExoPlayer] and [MediaSession]
 * with speech-tuned audio attributes and 15s-back / 30s-forward notification controls.
 */
class PodcastPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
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

        val launchIntent = Intent(this, MainActivity::class.java)
        val sessionActivity =
            PendingIntent.getActivity(
                this,
                0,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        mediaSession =
            MediaSession
                .Builder(this, player)
                .setCallback(PodcastSessionCallback())
                .setSessionActivity(sessionActivity)
                .build()
                .also(::installNotificationButtons)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    @OptIn(UnstableApi::class)
    private fun installNotificationButtons(session: MediaSession) {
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
        session.setMediaButtonPreferences(ImmutableList.of(skipBackBtn, skipForwardBtn))
    }

    @OptIn(UnstableApi::class)
    private inner class PodcastSessionCallback : MediaSession.Callback {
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
                            if (dur >
                                0L
                            ) {
                                (player.currentPosition + delta).coerceAtMost(dur)
                            } else {
                                player.currentPosition +
                                    delta
                            }
                        player.seekTo(target)
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                    else -> SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                }
            return Futures.immediateFuture(result)
        }
    }

    /** Custom MediaSession command actions and default seek increments. */
    companion object {
        const val ACTION_SKIP_BACK = "com.vayunmathur.podcasts.ACTION_SKIP_BACK"
        const val ACTION_SKIP_FORWARD = "com.vayunmathur.podcasts.ACTION_SKIP_FORWARD"
        const val EXTRA_DELTA_MS = "delta_ms"
        const val DEFAULT_SKIP_BACK_MS = 15_000L
        const val DEFAULT_SKIP_FORWARD_MS = 30_000L
        const val DEFAULT_SKIP_BACK_SEC = 15
        const val DEFAULT_SKIP_FORWARD_SEC = 30
    }
}
