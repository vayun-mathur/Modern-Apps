package com.vayunmathur.emergency.platform

import android.app.Application
import android.content.res.Resources
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.emergency.notifications.SosActionReceiver
import com.vayunmathur.emergency.service.SosCountdownService
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "SosCoordinator"

/**
 * Owns the SOS countdown screen's state and its handoff to the background.
 *
 * Mirrors `EmergencyActionFragment`'s half of the flow: the screen itself counts down (see
 * `ui/SosScreen`), and this coordinator resolves the number, gates on the gesture toggle,
 * and - when the screen is dismissed mid-countdown - continues via [SosCountdownService]
 * instead of dropping the call. Cancelling stops everything through [SosActionReceiver].
 */
class SosCoordinator(
    app: Application,
    openedWithMillis: Long,
) : AndroidViewModel(app),
    SosActions {
    private val mutable = MutableStateFlow(SosUiState())
    val state: StateFlow<SosUiState> = mutable.asStateFlow()
    private var nextSessionId = 0
    private var reloadJob: Job? = null

    init {
        reload(openedWithMillis)
    }

    /**
     * Loads (or reloads, on a singleInstance `onNewIntent`) the SOS countdown state for a fresh
     * launch. Cancels any prior in-flight load so stale IO results cannot overwrite newer intents.
     */
    fun reload(remainingMillis: Long) {
        val session = ++nextSessionId
        reloadJob?.cancel()
        reloadJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val app = getApplication<Application>()
                    val enabled = GestureProvider.isGestureEnabledStatic(app)
                    val number =
                        EmergencyNumberLookup(app)
                            .policeNumber(GestureProvider.numberOverrideStatic(app))
                    // -1 means "not specified" (use the default); 0 is a real value - a
                    // deadline that already passed must fire at once, not restart at the
                    // full default countdown.
                    val total =
                        if (remainingMillis >= 0) {
                            remainingMillis
                        } else {
                            app.resources
                                .getInteger(
                                    com.vayunmathur.emergency.R.integer.sos_count_down_millis,
                                ).toLong()
                        }
                    mutable.value =
                        SosUiState(
                            number = number,
                            totalMillis = total,
                            gestureEnabled = enabled,
                            loaded = true,
                            sessionId = session,
                        )
                } catch (e: SecurityException) {
                    Log.error(TAG, "failed to load SOS countdown state", e)
                    mutable.value = SosUiState(loaded = true, sessionId = session)
                } catch (e: IllegalStateException) {
                    Log.error(TAG, "failed to load SOS countdown state", e)
                    mutable.value = SosUiState(loaded = true, sessionId = session)
                } catch (e: Resources.NotFoundException) {
                    Log.error(TAG, "failed to load SOS countdown state", e)
                    mutable.value = SosUiState(loaded = true, sessionId = session)
                }
            }
    }

    override fun continueInBackground(remainingMillis: Long) {
        if (remainingMillis > 0) SosCountdownService.start(getApplication(), remainingMillis)
    }

    override fun cancel() {
        SosActionReceiver.stopCountdown(getApplication())
    }
}
