package com.vayunmathur.health.platform

import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import com.vayunmathur.health.data.WatchPassiveStore
import com.vayunmathur.health.sync.WatchPassiveSync
import com.vayunmathur.library.log.Log

/**
 * Health Services passive callback: folds each batched data-point delivery
 * into the watch store and publishes the rolling summary to the phone over
 * the Watch conduit. Runs only while the user's toggle is on (registration
 * is the gate — see [WatchPassiveSensing]).
 */
class WatchPassiveListenerService : PassiveListenerService() {

    override fun onNewDataPointsReceived(dataPoints: DataPointContainer) {
        val store = WatchPassiveStore(this)
        dataPoints.getData(DataType.HEART_RATE_BPM).forEach { point ->
            store.addHeartRate(point.timeDurationFromBoot.toMillis(), point.value)
        }
        dataPoints.getData(DataType.STEPS_DAILY).lastOrNull()?.let { store.setStepsDaily(it.value) }
        WatchPassiveSync.publish(this, store.summary(System.currentTimeMillis()))
        Log.status(TAG, "passive update: hr=${store.summary(0).heartRateSamples} steps=${store.stepsDaily}")
    }

    private companion object {
        const val TAG = "WatchPassiveListener"
    }
}
