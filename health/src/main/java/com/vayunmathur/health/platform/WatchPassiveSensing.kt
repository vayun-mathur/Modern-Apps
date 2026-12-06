package com.vayunmathur.health.platform

import android.content.Context
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.PassiveListenerConfig
import com.vayunmathur.health.data.HealthPrefs
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Registration for watch passive sensing via Wear Health Services
 * (PassiveMonitoringClient). This is the proof surface for replacing
 * Fitbit's local sensing: heart rate + daily steps, platform-batched,
 * no account and no cloud. Gated by [HealthPrefs.watchPassiveSensingEnabled]
 * (default off) — nothing registers until the user turns it on.
 *
 * ECG and EDA are deliberately absent: on Pixel Watch they sit behind the
 * privileged `READ_PRIVATE_SENSORS` permission (see
 * analysis/fitbit-replacement-spec.md), unavailable to a third-party app.
 */
object WatchPassiveSensing {
    private const val TAG = "WatchPassiveSensing"

    val DATA_TYPES: Set<DataType<*, *>> = setOf(DataType.HEART_RATE_BPM, DataType.STEPS_DAILY)

    /** Register the passive listener if the toggle is on; unregister otherwise. */
    fun apply(context: Context) {
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                val client = HealthServices.getClient(appContext).passiveMonitoringClient
                if (HealthPrefs.watchPassiveSensingEnabled(appContext)) {
                    val config = PassiveListenerConfig.builder().setDataTypes(DATA_TYPES).build()
                    client.setPassiveListenerServiceAsync(WatchPassiveListenerService::class.java, config)
                    Log.status(TAG, "passive listener registered: $DATA_TYPES")
                } else {
                    client.clearPassiveListenerCallbackAsync()
                    Log.status(TAG, "passive listener cleared (toggle off)")
                }
            }.onFailure { Log.error(TAG, "passive registration failed", it) }
        }
    }
}
