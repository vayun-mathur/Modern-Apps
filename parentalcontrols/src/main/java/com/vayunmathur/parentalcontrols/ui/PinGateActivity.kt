package com.vayunmathur.parentalcontrols.ui

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.data.ParentPin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "PinGateActivity"

/**
 * The parent-PIN challenge, reached before any imposed-enforcement surface.
 *
 * Started for a result: the caller passes what unlocking means via the result code -
 * [RESULT_VERIFIED] when the entered PIN checks out, [RESULT_CANCELED] otherwise. The PIN
 * itself never leaves this activity, and [WindowManager.LayoutParams.FLAG_SECURE] prevents
 * screenshots or Recents thumbnails from capturing the PIN prompt.
 */
class PinGateActivity : ComponentActivity() {
    private var error by mutableStateOf<String?>(null)
    private var lockedOut by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val pin = ParentPin.get(this)
        lifecycleScope.launch {
            lockedOut = withContext(Dispatchers.IO) { pin.isLockedOut() }
        }
        enableEdgeToEdge()
        setContent {
            DynamicTheme {
                PinGateScreen(
                    error = error,
                    lockedOut = lockedOut,
                    actions =
                        PinGateActions(
                            onVerify = { entry -> verify(pin, entry) },
                            onCancel = { finish() },
                        ),
                )
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun verify(
        pin: ParentPin,
        entry: String,
    ): Boolean {
        lifecycleScope.launch {
            val result =
                try {
                    withContext(Dispatchers.IO) {
                        val matched = pin.verify(entry)
                        matched to (!matched && pin.isLockedOut())
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.error(TAG, "PIN verification failed unexpectedly", e)
                    false to false
                }
            val (ok, nowLockedOut) = result
            if (ok) {
                setResult(RESULT_VERIFIED)
                finish()
            } else {
                lockedOut = nowLockedOut
                error = getString(if (nowLockedOut) R.string.pin_locked_out else R.string.pin_wrong)
            }
        }
        // The real answer arrives asynchronously; returning false keeps the entry until then.
        return false
    }

    /** Result codes returned by the PIN-gate activity. */
    companion object {
        const val RESULT_VERIFIED = RESULT_FIRST_USER + 1
    }
}
