package com.vayunmathur.camera.sync

import android.content.Context
import com.vayunmathur.camera.data.WearCameraStore
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.camera.WearCameraOp
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import com.vayunmathur.library.wearlink.camera.WearOpKind
import com.vayunmathur.library.wearlink.camera.decodeWearCameraState
import com.vayunmathur.library.wearlink.camera.encodeWearCameraOp
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Watch side of the Watch conduit client for Camera: mirrored state +
 * thumbnail data items and preview-frame messages land in
 * [WearCameraStore]; every watch control is one op message executed on
 * the phone. Transport is `WearLinkClientNode` (Messenger to the Watch
 * app's conduit service); this app owns no RFCOMM link and the watch
 * camera remote never opens a local camera. With the Watch app absent
 * the node reports `NotInstalled`/`Unavailable` and the store stays at
 * its honest no-phone state. Delivery is bound to this process being
 * alive; there is no Play-services listener service.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            Log.error(TAG, "Unhandled error in WearLinkBridge coroutine", e)
        },
    )

    @Volatile
    private var node: WearLinkClientNode? = null

    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        return node ?: synchronized(this) {
            node ?: create(appContext).also { node = it }
        }
    }

    private fun create(context: Context): WearLinkClientNode {
        val store = WearCameraStore.get()
        val listener = object : WearLinkListener {
            override fun onData(path: String, body: ByteArray) {
                when (path) {
                    WearCameraProtocol.STATE_PATH -> {
                        val state = decodeWearCameraState(body)
                        if (state == null) {
                            Log.status(TAG, "ignoring malformed camera state")
                            return
                        }
                        store.applyState(state)
                    }
                    WearCameraProtocol.THUMBNAIL_PATH -> store.applyThumbnail(body)
                }
            }

            override fun onMessage(path: String, body: ByteArray) {
                if (path == WearCameraProtocol.PREVIEW_FRAME_PATH) store.applyPreviewFrame(body)
            }
        }
        // Conduit appId = first path segment of the camera paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        val created = WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearCameraProtocol.STATE_PATH),
            listener,
        )
        scope.launch {
            created.state.collect { linkState ->
                store.setLinkConnected(linkState is WearLinkState.Connected)
            }
        }
        created.start()
        return created
    }

    /** Sends one control op; false when no session is live (never queued as "done"). */
    suspend fun sendOp(context: Context, op: WearCameraOp): Boolean =
        get(context).sendMessage(WearCameraProtocol.OP_PATH, encodeWearCameraOp(op))

    fun sendOpAsync(context: Context, op: WearCameraOp) {
        scope.launch { sendOp(context, op) }
    }

    /** Sends the open-on-phone handoff: ask the phone to open its Camera app. */
    fun openOnPhone(context: Context) =
        sendOpAsync(context, com.vayunmathur.camera.domain.wearOpenOnPhoneOp())

    /** Asks the phone to start streaming the live viewfinder to this watch. */
    fun startPreview(context: Context) =
        sendOpAsync(context, WearCameraOp(WearOpKind.PREVIEW_START))

    /** Stops the viewfinder stream (screen left / link going away). */
    fun stopPreview(context: Context) =
        sendOpAsync(context, WearCameraOp(WearOpKind.PREVIEW_STOP))
}
