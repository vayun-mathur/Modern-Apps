package com.vayunmathur.watch.wear.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.domain.MediaSurfaceKey
import com.vayunmathur.watch.wear.domain.toMediaSurfaceKey
import com.vayunmathur.watch.wear.ui.MediaControlsActivity

/**
 * The live watch surface: an ongoing, tappable notification while a
 * phone session exists, plus a Wear OS [OngoingActivity] bottom
 * watch-face indicator while [MediaSessionSnapshot.isPlaying] is true.
 * Its content/touch intent opens [MediaControlsActivity] — never the
 * conduit status activity — and its actions forward play/pause and next
 * ops to the phone bridge.
 */
object MediaControlsNotifier {
    private const val TAG = "MediaControlsNotifier"
    private const val CHANNEL_ID = "media_controls"
    private const val NOTIFICATION_ID = 0x4D43
    private const val STATUS_PART_TITLE = "title"
    private const val STATUS_TEMPLATE = "#$STATUS_PART_TITLE#"

    @Volatile private var lastPostedKey: MediaSurfaceKey? = null

    @Volatile private var hasPosted: Boolean = false

    fun update(
        context: Context,
        state: MediaControlsState,
        force: Boolean = false,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val session = state.active
        val key = state.toMediaSurfaceKey()
        if (session == null || !session.isPlaying || key == null) {
            synchronized(this) {
                lastPostedKey = null
                hasPosted = false
            }
            try {
                manager.cancel(NOTIFICATION_ID)
            } catch (e: SecurityException) {
                Log.status(TAG, "Failed to cancel media controls notification", e)
            }
            return
        }
        val shouldPost =
            synchronized(this) {
                if (!force && hasPosted && lastPostedKey == key) {
                    false
                } else {
                    lastPostedKey = key
                    hasPosted = true
                    true
                }
            }
        if (!shouldPost) return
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
            synchronized(this) {
                hasPosted = false
            }
            Log.status(TAG, "Failed to post media controls notification", e)
        }
    }

    /** Clears deduplication state when the bridge stops so a fresh start always republishes. */
    fun reset() {
        synchronized(this) {
            lastPostedKey = null
            hasPosted = false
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
                Intent(context, MediaControlsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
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
        val smallIcon =
            if (session.isPlaying) R.drawable.ic_media_ongoing_static else R.drawable.ic_media_complication
        val builder =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(smallIcon)
                .setContentTitle(title)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setLocalOnly(true)
                .setGroup(CHANNEL_ID)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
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
        if (session.isPlaying) {
            val status =
                Status
                    .Builder()
                    .addTemplate(STATUS_TEMPLATE)
                    .addPart(STATUS_PART_TITLE, Status.TextPart(title))
                    .build()
            val ongoingTitle =
                session.appLabel
                    .ifBlank { context.getString(R.string.media_controls) }
            OngoingActivity
                .Builder(context, NOTIFICATION_ID, builder)
                .setStaticIcon(R.drawable.ic_media_ongoing_static)
                .setAnimatedIcon(R.drawable.ic_media_ongoing_animated)
                .setTouchIntent(open)
                .setStatus(status)
                .setTitle(ongoingTitle)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .build()
                .apply(context)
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
