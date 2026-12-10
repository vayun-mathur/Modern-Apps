package com.vayunmathur.watch.service

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceOp
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceOpKind
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import com.vayunmathur.library.wearlink.watchfaces.WearWatchFacesProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/**
 * Phone half of face selection: receives the watch's published face
 * catalogue (appId `watchfaces`) and sends select requests back.
 *
 * This bridge cannot set the watch's face — no public Wear OS API
 * lets a third-party app do that. A select request asks the watch to
 * open its system picker at the requested face, where the user
 * confirms the switch on the watch; the catalogue's selected entry is
 * only the watch's hint-matched current face and stays unidentified
 * when the watch has no hint.
 */
object WatchFacesBridge {
    private const val TAG = "WatchFacesBridge"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(WatchFacesState())
    val state: StateFlow<WatchFacesState> = _state.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    @Volatile private var node: WearLinkClientNode? = null

    @Volatile private var observingLink = false

    private val listener =
        object : WearLinkListener {
            override fun onData(
                path: String,
                body: ByteArray,
            ) {
                if (path != WearWatchFacesProtocol.STATE_PATH) return
                runCatching {
                    _state.value = WearWatchFacesProtocol.json.decodeFromString<WatchFacesState>(body.decodeToString())
                }
            }
        }

    fun start(context: Context) {
        val client =
            synchronized(this) {
                node ?: WearLinkClientNode(context.applicationContext, WearWatchFacesProtocol.APP_ID, listener)
                    .also { node = it }
            }
        client.start()
        observeLink(client)
    }

    private fun observeLink(client: WearLinkClientNode) {
        synchronized(this) {
            if (observingLink) return
            observingLink = true
        }
        scope.launch {
            client.state.collect { linkState ->
                _isConnected.value = linkState is WearLinkState.Connected
            }
        }
    }

    /** Ask the watch to open its system picker at [component] for the user to confirm there. */
    fun selectFace(component: String): Boolean = sendOp(WatchFaceOp(WatchFaceOpKind.SELECT_FACE, component))

    /** Ask the watch to add the Push face named [slug] to its face carousel. */
    fun pushFace(slug: String): Boolean = sendOp(WatchFaceOp(WatchFaceOpKind.PUSH_FACE, pushSlug = slug))

    /** Ask the watch to open its plain system face picker. */
    fun openPicker(): Boolean = sendOp(WatchFaceOp(WatchFaceOpKind.OPEN_PICKER))

    private fun sendOp(op: WatchFaceOp): Boolean {
        val client = node ?: return false
        if (!client.isConnected) return false
        scope.launch {
            try {
                client.sendMessage(
                    WearWatchFacesProtocol.OP_PATH,
                    WearWatchFacesProtocol.json.encodeToString(op).encodeToByteArray(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "watchface op ${op.kind} send failed: ${e.message}")
            }
        }
        return true
    }
}
