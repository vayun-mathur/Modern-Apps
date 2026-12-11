package com.vayunmathur.watch.wear.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.watch.wear.intents.WatchWearEntryIntents
import com.vayunmathur.watch.wear.service.MediaControlsBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Notification-action receiver: forwards play/pause and next to the phone bridge. */
class MediaControlReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val op = WatchWearEntryIntents.parseMediaControlOp(intent) ?: return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val invocationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val job =
            invocationScope.launch {
                try {
                    withTimeoutOrNull(SEND_TIMEOUT_MS) {
                        MediaControlsBridge.start(appContext)
                        MediaControlsBridge.sendOpAndFlush(op)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SecurityException) {
                    Log.status(TAG, "Media control op ${op.kind} denied", e)
                } catch (e: IllegalStateException) {
                    Log.status(TAG, "Media control op ${op.kind} failed", e)
                } finally {
                    pendingResult?.finish()
                }
            }
        job.invokeOnCompletion { invocationScope.cancel() }
    }

    /** Notification broadcast action names handled by [MediaControlReceiver]. */
    companion object {
        private const val TAG = "MediaControlReceiver"
        const val ACTION_PLAY_PAUSE = "com.vayunmathur.watch.wear.media.PLAY_PAUSE"
        const val ACTION_NEXT = "com.vayunmathur.watch.wear.media.NEXT"
        const val ACTION_PREVIOUS = "com.vayunmathur.watch.wear.media.PREVIOUS"
        private const val SEND_TIMEOUT_MS = 5_000L
    }
}
