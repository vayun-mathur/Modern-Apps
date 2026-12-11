package com.vayunmathur.watch.wear.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.ui.MediaControlsActivity

/**
 * The live watch surface: an ongoing, tappable notification while a
 * phone session exists (mirrors the stock app's ongoing media
 * notification). Its content intent opens [MediaControlsActivity] —
 * never the conduit status activity — and its actions forward
 * play/pause and next ops to the phone bridge.
 */
object MediaControlsNotifier {
    private const val TAG = "MediaControlsNotifier"
    private const val CHANNEL_ID = "media_controls"
    private const val NOTIFICATION_ID = 0x4D43

    fun update(
        context: Context,
        state: MediaControlsState,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val session = state.active
        if (session == null) {
            try {
                manager.cancel(NOTIFICATION_ID)
            } catch (e: SecurityException) {
                Log.status(TAG, "Failed to cancel media controls notification", e)
            }
            return
        }
        try {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.media_controls),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            manager.notify(NOTIFICATION_ID, buildNotification(context, session))
        } catch (e: SecurityException) {
            Log.status(TAG, "Failed to post media controls notification", e)
        }
    }

    private fun buildNotification(
        context: Context,
        session: MediaSessionSnapshot,
    ): Notification {
        val open =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MediaControlsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val title =
            session.title
                .ifBlank { session.appLabel }
                .ifBlank { context.getString(R.string.media_controls) }
        val subtitle =
            listOfNotNull(
                session.artist.takeIf { it.isNotBlank() },
                session.appLabel.takeIf { it.isNotBlank() && session.title.isNotBlank() },
            ).joinToString(" • ")
        val playPauseIcon =
            if (session.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseLabel =
            context.getString(if (session.isPlaying) R.string.media_pause else R.string.media_play)
        val builder =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .addAction(
                    playPauseIcon,
                    playPauseLabel,
                    actionIntent(context, MediaControlReceiver.ACTION_PLAY_PAUSE, 1),
                ).addAction(
                    android.R.drawable.ic_media_next,
                    context.getString(R.string.media_next),
                    actionIntent(context, MediaControlReceiver.ACTION_NEXT, 2),
                )
        if (subtitle.isNotEmpty()) {
            builder.setContentText(subtitle)
        }
        return builder.build()
    }

    private fun actionIntent(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, MediaControlReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
