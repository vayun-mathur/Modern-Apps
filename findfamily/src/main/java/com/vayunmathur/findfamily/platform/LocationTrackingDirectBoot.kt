package com.vayunmathur.findfamily.platform

import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.DirectBootStore
import com.vayunmathur.findfamily.data.InboundSpool
import com.vayunmathur.findfamily.data.OwnFixStamps
import com.vayunmathur.findfamily.domain.PublishCadencePolicy
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.network.dispatchLiveFrame
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Starts pre-unlock (Direct Boot) publishing using the device-protected mirror
 * until `ACTION_USER_UNLOCKED` hands over to the normal credential-encrypted path.
 */
internal fun LocationTrackingService.startDirectBootTracking() {
    if (directBootJob?.isActive == true) return
    if (!unlockReceiverRegistered) {
        ContextCompat.registerReceiver(
            this,
            unlockReceiver,
            IntentFilter(Intent.ACTION_USER_UNLOCKED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        unlockReceiverRegistered = true
    }
    directBootJob =
        serviceScope.launch {
            val ctx = this@startDirectBootTracking
            if (!DirectBootStore.isSeeded(ctx)) {
                Log.status(
                    LocationTrackingService.TAG_DIRECT_BOOT,
                    "no device-protected mirror yet; idle until first unlock",
                )
                return@launch
            }
            if (!DirectBootStore.isTrackingEnabled(ctx)) {
                Log.status(LocationTrackingService.TAG_DIRECT_BOOT, "tracking switched off; staying idle")
                return@launch
            }
            if (!Networking.initDirectBoot(DirectBootStore.store(ctx))) {
                Log.status(LocationTrackingService.TAG_DIRECT_BOOT, "identity unavailable from mirror; staying idle")
                return@launch
            }
            OwnFixStamps.seedFromStore(ctx)

            withContext(Dispatchers.Main) {
                engine.start()
                engine.startMovingNow()
            }
            Networking.startLive(
                serviceScope,
                onLocations = {},
                onUwb = {},
                onRawMsg = { frame -> spoolPreUnlockFrame(frame) },
            )

            val sharing = DirectBootStore.isGlobalSharingEnabled(ctx)
            val targets = if (sharing) DirectBootStore.roster(ctx) else emptyList()
            publishRoster = targets
            Log.status(
                LocationTrackingService.TAG_DIRECT_BOOT,
                "running pre-unlock, sharing=$sharing targets=${targets.size}",
            )
            while (isActive) {
                refreshFixCeiling()
                withContext(Dispatchers.Main) { engine.tick() }
                publisher.publishDirectBoot(targets, force = false)
                withTimeoutOrNull(PublishCadencePolicy.HEARTBEAT_INTERVAL_MS) {
                    wakeChannel.receive()
                }
            }
        }
}

/**
 * Keeps one inbound relay frame received before unlock in device-protected
 * storage; past [InboundSpool.SOFT_LIMIT_BYTES] closes the socket so the relay
 * retains the remainder until unlock.
 */
@Suppress("TooGenericExceptionCaught")
internal suspend fun LocationTrackingService.spoolPreUnlockFrame(frame: ByteArray) {
    try {
        val size = InboundSpool.append(this, frame)
        if (size > InboundSpool.SOFT_LIMIT_BYTES) {
            Log.status(
                LocationTrackingService.TAG_DIRECT_BOOT,
                "pre-unlock spool at $size bytes; closing socket so relay keeps the rest",
            )
            Networking.stopLive()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.status(LocationTrackingService.TAG_DIRECT_BOOT, "pre-unlock spool write failed", e)
    }
}

/**
 * Replays relay frames spooled before unlock through the normal inbound
 * pipeline, oldest first, then clears the spool.
 */
@Suppress("TooGenericExceptionCaught")
internal suspend fun LocationTrackingService.replayPreUnlockInbound() {
    try {
        val replayed =
            InboundSpool.drain(this) { frame ->
                dispatchLiveFrame(
                    frame,
                    onLocations = { inbound.processIncomingFixes(it) },
                    onUwb = { inbound.handleUwbEnvelopes(it) },
                )
            }
        if (replayed > 0) {
            Log.status(LocationTrackingService.TAG_DIRECT_BOOT, "replayed $replayed pre-unlock frame(s)")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.status(LocationTrackingService.TAG_DIRECT_BOOT, "pre-unlock replay failed; kept for next start", e)
    }
}

/** Forces one direct-boot publish pass to [targets]. */
internal suspend fun LocationTrackingService.publishDirectBoot(targets: List<DirectBootStore.Target>) {
    publisher.publishDirectBoot(targets, force = true)
}

/** Hands over from pre-unlock Direct Boot tracking to the normal unlocked path. */
@Suppress("TooGenericExceptionCaught")
internal fun LocationTrackingService.onUserUnlocked() {
    serviceScope.launch {
        Log.status(LocationTrackingService.TAG_DIRECT_BOOT, "user unlocked; handing over to normal path")
        directBootJob?.cancelAndJoin()
        directBootJob = null
        try {
            Networking.promoteToUnlocked(
                repository,
                DataStoreUtils.getInstance(this@onUserUnlocked),
                getString(R.string.me_label),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(LocationTrackingService.TAG_DIRECT_BOOT, "handover failed", e)
        }
        startTracking()
    }
}
