package com.vayunmathur.remote

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.TvKeyCode
import com.vayunmathur.remote.intents.LaunchIntentContract
import com.vayunmathur.remote.intents.LaunchIntentRequest
import com.vayunmathur.remote.platform.RemoteViewModel

/** Phone entry activity for `:remote`. */
class MainActivity : MaActivity() {
    private val viewModel: RemoteViewModel by viewModels()
    private var restoredFromState = false
    private var heldVolumeTvCode: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        restoredFromState = savedInstanceState != null
        super.onCreate(savedInstanceState)
    }

    override fun onCreateBeforeContent() {
        if (!restoredFromState) handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.setDiscoveryActive(true)
    }

    override fun onStop() {
        releaseHeldVolumeKey()
        viewModel.setDiscoveryActive(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val tvKey =
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> TvKeyCode.VOLUME_UP
                KeyEvent.KEYCODE_VOLUME_DOWN -> TvKeyCode.VOLUME_DOWN
                else -> null
            }
        if (tvKey != null && viewModel.canInterceptHardwareVolume()) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0) {
                        heldVolumeTvCode = tvKey
                        viewModel.sendKey(tvKey, RemoteProtocol.KeyDirection.START_LONG)
                    }
                    return true
                }
                KeyEvent.ACTION_UP -> {
                    if (heldVolumeTvCode == tvKey) heldVolumeTvCode = null
                    viewModel.sendKey(tvKey, RemoteProtocol.KeyDirection.END_LONG)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Composable
    override fun Content() {
        Navigation(viewModel)
    }

    private fun releaseHeldVolumeKey() {
        val code = heldVolumeTvCode ?: return
        heldVolumeTvCode = null
        viewModel.sendKey(code, RemoteProtocol.KeyDirection.END_LONG)
    }

    private fun handleIntent(intent: Intent?) {
        when (val req = LaunchIntentContract.parse(intent)) {
            LaunchIntentRequest.None -> Unit
            is LaunchIntentRequest.OpenDevice -> viewModel.requestOpenDevice(req.deviceId)
        }
    }
}
