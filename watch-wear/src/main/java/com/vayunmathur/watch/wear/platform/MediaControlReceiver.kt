package com.vayunmathur.watch.wear.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.watch.wear.service.MediaControlsBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Notification-action receiver: forwards play/pause and next to the phone bridge. */
class MediaControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val op = when (intent.action) {
            ACTION_PLAY_PAUSE -> MediaControlOp(MediaOpKind.PLAY_PAUSE)
            ACTION_NEXT -> MediaControlOp(MediaOpKind.SKIP_NEXT)
            ACTION_PREVIOUS -> MediaControlOp(MediaOpKind.SKIP_PREVIOUS)
            else -> return
        }
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        receiverScope.launch {
            try {
                withTimeoutOrNull(SEND_TIMEOUT_MS) {
                    MediaControlsBridge.start(appContext)
                    MediaControlsBridge.sendOpAndFlush(op)
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.vayunmathur.watch.wear.media.PLAY_PAUSE"
        const val ACTION_NEXT = "com.vayunmathur.watch.wear.media.NEXT"
        const val ACTION_PREVIOUS = "com.vayunmathur.watch.wear.media.PREVIOUS"
        private const val SEND_TIMEOUT_MS = 5_000L
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
