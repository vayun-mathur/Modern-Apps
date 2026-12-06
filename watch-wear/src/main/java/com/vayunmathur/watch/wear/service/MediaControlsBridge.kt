package com.vayunmathur.watch.wear.service

import android.content.Context
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.WearMediaControlsProtocol
import com.vayunmathur.watch.wear.platform.MediaControlsNotifier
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
 * Watch half of media controls: receives phone session snapshots over
 * the conduit (appId `mediacontrols`), keeps the ongoing notification
 * live, and sends transport ops back to the phone bridge.
 */
object MediaControlsBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(MediaControlsState())
    val state: StateFlow<MediaControlsState> = _state.asStateFlow()

    @Volatile private var node: WearLinkClientNode? = null
    @Volatile private var appContext: Context? = null

    private val listener = object : WearLinkListener {
        override fun onData(path: String, body: ByteArray) {
            if (path != WearMediaControlsProtocol.STATE_PATH) return
            runCatching {
                val next = WearMediaControlsProtocol.json.decodeFromString<MediaControlsState>(body.decodeToString())
                _state.value = next
                appContext?.let { MediaControlsNotifier.update(it, next) }
            }
        }
    }

    fun start(context: Context) {
        appContext = context.applicationContext
        if (node == null) {
            node = WearLinkClientNode(context.applicationContext, WearMediaControlsProtocol.APP_ID, listener).also { it.start() }
        }
    }

    fun sendOp(op: MediaControlOp) {
        scope.launch {
            runCatching {
                node?.sendMessage(
                    WearMediaControlsProtocol.OP_PATH,
                    WearMediaControlsProtocol.json.encodeToString(op).encodeToByteArray(),
                )
            }
        }
    }
}
