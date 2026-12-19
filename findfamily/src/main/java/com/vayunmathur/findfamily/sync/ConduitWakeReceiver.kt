package com.vayunmathur.findfamily.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.findfamily.MainActivity
import com.vayunmathur.findfamily.domain.RingPolicy
import com.vayunmathur.findfamily.platform.FormFactor
import com.vayunmathur.findfamily.platform.RingController
import com.vayunmathur.findfamily.ui.WearMainActivity
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitWakeContract
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.findfamily.WearDeviceKind
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbMessage
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearRingRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/** Pure decision helper for [ConduitWakeReceiver], unit-tested without Android. */
object ConduitWakeHandler {
    val APP_ID: String = ConduitProtocol.routeKey(WearFindFamilyProtocol.SNAPSHOT_PATH)

    fun isTargeted(
        action: String?,
        appId: String?,
    ): Boolean = ConduitWakeContract.shouldHandle(action, appId, APP_ID)

    fun ringTargetMatchesDevice(
        target: WearDeviceKind,
        isWatch: Boolean,
    ): Boolean =
        when (target) {
            WearDeviceKind.WATCH -> isWatch
            WearDeviceKind.PHONE -> !isWatch
        }
}

/**
 * Receives urgent conduit wake broadcasts ([ConduitWakeContract.ACTION])
 * guarded by the `CONDUIT` signature permission on BOTH phone and watch, so
 * ringing the paired device (`/findfamily/ring`) and starting UWB finding
 * (`/findfamily/device-uwb`) work even when this app's process was dead or
 * cached-frozen by Android.
 */
class ConduitWakeReceiver : BroadcastReceiver() {
    // Broad catch is deliberate: conduit wake decoding/binding crosses IPC and
    // must always finish goAsync() cleanly without crashing the receiver.
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (!ConduitWakeHandler.isTargeted(
                intent.action,
                intent.getStringExtra(ConduitWakeContract.EXTRA_APP_ID),
            )
        ) {
            return
        }
        val path = intent.getStringExtra(ConduitWakeContract.EXTRA_PATH) ?: return
        val body = intent.getByteArrayExtra(ConduitWakeContract.EXTRA_BODY) ?: ByteArray(0)
        val appContext = context.applicationContext
        val isWatch = FormFactor.isWatch(appContext)
        when (path) {
            WearFindFamilyProtocol.RING_PATH -> handleRingWake(appContext, isWatch, body)
            WearFindFamilyProtocol.DEVICE_UWB_PATH -> handleUwbWake(appContext, isWatch, body)
            WearFindFamilyProtocol.REQUEST_WATCH_LOCATION_PATH ->
                if (isWatch) handleWatchLocationWake(appContext)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun handleWatchLocationWake(appContext: Context) {
        runCatching { WatchLocationWorker.enqueue(appContext) }
            .onFailure { Log.status(TAG, "watch location worker enqueue on wake failed", it) }
        if (!WatchLocationPublisher.hasLocationPermission(appContext)) return
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val published = WatchLocationPublisher.publishNowSuspend(
                    appContext,
                    force = true,
                    activeFixTimeoutOverrideMs = WAKE_LOCATION_FIX_TIMEOUT_MS,
                    awaitBoundTimeoutMs = WAKE_LOCATION_AWAIT_BOUND_MS,
                    dedupeRecentForce = true,
                )
                if (!published) {
                    runCatching { WatchLocationWorker.enqueueImmediate(appContext) }
                        .onFailure { Log.status(TAG, "watch location immediate fallback enqueue failed", it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "conduit watch-location wake failed", e)
            } finally {
                pending?.finish()
                scope.cancel()
            }
        }
    }

    private fun handleRingWake(
        appContext: Context,
        isWatch: Boolean,
        body: ByteArray,
    ) {
        val request =
            runCatching {
                WearFindFamilyProtocol.json.decodeFromString<WearRingRequest>(body.decodeToString())
            }.getOrNull() ?: return
        if (!ConduitWakeHandler.ringTargetMatchesDevice(request.target, isWatch)) return
        if (!RingPolicy.isFresh(request.requestedAtMillis, System.currentTimeMillis())) return
        RingController.start(appContext, ringId = request.ringId)
        val activityClass = if (isWatch) WearMainActivity::class.java else MainActivity::class.java
        OpenOnPhoneLauncher.launch(appContext, activityClass, request.ringId)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun handleUwbWake(
        appContext: Context,
        isWatch: Boolean,
        body: ByteArray,
    ) {
        val message =
            runCatching {
                WearFindFamilyProtocol.json.decodeFromString<WearDeviceUwbMessage>(body.decodeToString())
            }.getOrNull() ?: return
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                if (isWatch) {
                    val client = WearLinkBridge.get(appContext)
                    if (!client.awaitBound(AWAIT_BOUND_TIMEOUT_MS)) return@launch
                    DeviceUwbCoordinator.handleMessage(appContext, message) { out ->
                        client.sendMessage(
                            WearFindFamilyProtocol.DEVICE_UWB_PATH,
                            WearFindFamilyProtocol.json.encodeToString(out).encodeToByteArray(),
                            requireAck = true,
                        )
                    }
                } else {
                    val sync = WearFindFamilySync.get(appContext)
                    sync.start()
                    sync.handleWakeUwbMessage(message, AWAIT_BOUND_TIMEOUT_MS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "conduit UWB wake failed", e)
            } finally {
                pending.finish()
                scope.cancel()
            }
        }
    }

    companion object {
        private const val TAG = "ConduitWakeReceiver"
        private const val AWAIT_BOUND_TIMEOUT_MS = 5_000L
        private const val WAKE_LOCATION_FIX_TIMEOUT_MS = 5_000L
        private const val WAKE_LOCATION_AWAIT_BOUND_MS = 3_000L
    }
}
