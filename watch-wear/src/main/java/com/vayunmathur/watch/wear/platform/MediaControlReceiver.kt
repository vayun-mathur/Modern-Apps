package com.vayunmathur.watch.wear.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.watch.wear.service.MediaControlsBridge

/** Notification-action receiver: forwards play/pause and next to the phone bridge. */
class MediaControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MediaControlsBridge.start(context)
        when (intent.action) {
            ACTION_PLAY_PAUSE -> MediaControlsBridge.sendOp(MediaControlOp(MediaOpKind.PLAY_PAUSE))
            ACTION_NEXT -> MediaControlsBridge.sendOp(MediaControlOp(MediaOpKind.SKIP_NEXT))
            ACTION_PREVIOUS -> MediaControlsBridge.sendOp(MediaControlOp(MediaOpKind.SKIP_PREVIOUS))
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.vayunmathur.watch.wear.media.PLAY_PAUSE"
        const val ACTION_NEXT = "com.vayunmathur.watch.wear.media.NEXT"
        const val ACTION_PREVIOUS = "com.vayunmathur.watch.wear.media.PREVIOUS"
    }
}
