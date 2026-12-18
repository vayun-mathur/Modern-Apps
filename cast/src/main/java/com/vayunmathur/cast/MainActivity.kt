package com.vayunmathur.cast

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.cast.platform.CastViewModel
import com.vayunmathur.cast.platform.CastViewModelFactory
import com.vayunmathur.cast.platform.FormFactor
import com.vayunmathur.cast.platform.MirrorActivity
import com.vayunmathur.cast.platform.ReceiverController
import com.vayunmathur.cast.platform.ReceiverPhase
import com.vayunmathur.cast.service.ReceiverService
import com.vayunmathur.cast.ui.CastTvTheme
import com.vayunmathur.cast.ui.TvNavigation
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.MaActivity
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/**
 * Sole launcher entry of the Cast app: runs the phone sender on phones/tablets
 * and the TV receiver on Android TV / Google TV via [FormFactor.isTv].
 */
class MainActivity : MaActivity() {
    override val edgeToEdge: Boolean get() = !isTv

    private var isTv: Boolean = false

    private val viewModel: CastViewModel by viewModels { CastViewModelFactory(application) }

    override fun onCreateBeforeContent() {
        isTv = FormFactor.isTv(this)
        if (!isTv) return
        ReceiverService.start(this)
        // The picture gets its own full-screen Activity, launched the moment frames start arriving.
        // distinctUntilChangedBy so a stream that reports its size again does not relaunch it.
        lifecycleScope.launch {
            ReceiverController.state
                .distinctUntilChangedBy { it.phase is ReceiverPhase.Mirroring }
                .collect { state ->
                    if (state.phase is ReceiverPhase.Mirroring && !isFinishing && !isDestroyed) {
                        launchMirrorActivity()
                    }
                }
        }
    }

    private fun launchMirrorActivity() {
        try {
            startActivity(Intent(this, MirrorActivity::class.java))
        } catch (e: ActivityNotFoundException) {
            Log.status(TAG, "could not launch MirrorActivity", e)
        } catch (e: SecurityException) {
            Log.status(TAG, "mirror activity start refused", e)
        } catch (e: IllegalStateException) {
            Log.status(TAG, "mirror activity start refused in current state", e)
        }
    }

    @Composable
    override fun AppTheme(content: @Composable () -> Unit) {
        if (isTv) {
            CastTvTheme(content = content)
        } else {
            super.AppTheme(content)
        }
    }

    @Composable
    override fun Content() {
        if (isTv) {
            val state by ReceiverController.state.collectAsState()
            TvNavigation(state)
        } else {
            Navigation(viewModel)
        }
    }

    private companion object {
        const val TAG = "MainActivity"
    }
}
