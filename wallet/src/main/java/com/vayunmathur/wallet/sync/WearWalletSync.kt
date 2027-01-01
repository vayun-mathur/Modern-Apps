package com.vayunmathur.wallet.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.wallet.WalletWearProtocol
import com.vayunmathur.library.wearlink.wallet.WalletWearSnapshot
import com.vayunmathur.library.wearlink.wallet.WearPass
import com.vayunmathur.library.wearlink.wallet.WearPassField
import com.vayunmathur.library.wearlink.wallet.buildWalletSnapshot
import com.vayunmathur.wallet.MainActivity
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.data.WalletRepository
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.isoToEpochMs
import com.vayunmathur.wallet.domain.orderPassesWithPins
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicBoolean

/** Phone-side wear status; absence of a watch is a normal state, never an error. */
data class WearWalletSyncState(
    val companionPresent: Boolean = false,
    val lastPublishedAtMillis: Long? = null,
    val lastPublishedPassCount: Int = 0,
)

/**
 * Phone side of the wear sync over the Watch conduit client
 * (`WearLinkClientNode`, appId `wallet`): the bounded pass snapshot is a
 * data item, sync requests and open-on-phone are messages. This app holds
 * no Bluetooth permission; with the Watch app absent the node reports
 * NotInstalled/Unavailable and the sync stays idle. Snapshots republish
 * on conduit Connected and on pass changes (debounced). Silent: no phone
 * UI ever mentions the watch.
 */
class WearWalletSync private constructor(
    context: Context,
) {
    /** Process-wide [WearWalletSync] singleton and publish timeouts. */
    companion object {
        private const val TAG = "WearWalletSync"
        private const val PUBLISH_DEBOUNCE_MS = 1_000L
        const val DEFAULT_BOUND_PUBLISH_TIMEOUT_MS = 7_000L

        @Volatile private var instance: WearWalletSync? = null

        fun get(context: Context): WearWalletSync =
            instance ?: synchronized(this) {
                instance ?: WearWalletSync(context.applicationContext).also { instance = it }
            }
    }

    private val appContext = context.applicationContext
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repository get() = WalletRepository.get(appContext)

    private val _state = MutableStateFlow(WearWalletSyncState())
    val state: StateFlow<WearWalletSyncState> = _state.asStateFlow()

    private val syncMutex = Mutex()
    private val collectorsStarted = AtomicBoolean(false)
    private var pendingPublish: Job? = null
    private var lastGeneratedAtMillis: Long = 0L

    private val listener =
        object : WearLinkListener {
            override fun onData(
                path: String,
                body: ByteArray,
            ) = Unit

            override fun onMessage(
                path: String,
                body: ByteArray,
            ) {
                if (path.endsWith("/open-on-phone")) {
                    OpenOnPhoneLauncher.launch(appContext, MainActivity::class.java, body.decodeToString())
                    return
                }
                if (path == WalletWearProtocol.REQUEST_SYNC_PATH) {
                    scope.launch { safePublishSnapshot("sync request") }
                }
            }
        }

    private val node =
        WearLinkClientNode(
            appContext,
            ConduitProtocol.routeKey(WalletWearProtocol.SNAPSHOT_PATH),
            listener,
        )

    @Synchronized
    fun start() {
        if (collectorsStarted.compareAndSet(false, true)) {
            scope.launch {
                node.state.collect { linkState ->
                    val present = linkState is WearLinkState.Connected
                    val wasPresent = _state.value.companionPresent
                    _state.update { it.copy(companionPresent = present) }
                    if (present && !wasPresent) safePublishSnapshot("conduit connected")
                }
            }
            scope.launch { repository.observePasses().collect { onPassesChanged() } }
        }
        node.start()
    }

    suspend fun awaitBoundAndPublish(timeoutMs: Long = DEFAULT_BOUND_PUBLISH_TIMEOUT_MS): Boolean {
        start()
        if (!node.awaitBound(timeoutMs)) {
            Log.status(TAG, "conduit bind timed out after ${timeoutMs}ms; skipping scheduled publish")
            return false
        }
        return publishSnapshot()
    }

    private fun onPassesChanged() {
        if (!_state.value.companionPresent) return
        synchronized(this) {
            pendingPublish?.cancel()
            pendingPublish =
                scope.launch {
                    delay(PUBLISH_DEBOUNCE_MS)
                    safePublishSnapshot("passes changed")
                }
        }
    }

    private suspend fun safePublishSnapshot(reason: String) {
        runCatching {
            publishSnapshot()
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.status(TAG, "failed publishing pass snapshot ($reason)", e)
        }
    }

    suspend fun publishSnapshot(): Boolean =
        syncMutex.withLock {
            val generatedAt = maxOf(System.currentTimeMillis(), lastGeneratedAtMillis + 1L)
            lastGeneratedAtMillis = generatedAt
            val now = System.currentTimeMillis()
            // Strictly passes only — IdentityDocument rows never leave the phone.
            val snapshot =
                buildWatchWalletSnapshot(
                    passes = repository.getPasses(),
                    decodeFields = repository::decodeFields,
                    generatedAtMillis = generatedAt,
                    nowMs = now,
                )
            val sent =
                node.putData(
                    WalletWearProtocol.SNAPSHOT_PATH,
                    WalletWearProtocol.json.encodeToString(snapshot).encodeToByteArray(),
                )
            if (sent) {
                _state.update {
                    it.copy(
                        lastPublishedAtMillis = snapshot.generatedAtMillis,
                        lastPublishedPassCount = snapshot.passes.size,
                    )
                }
            }
            sent
        }
}

/**
 * Builds the bounded watch snapshot strictly from non-identity [Pass] records.
 * [com.vayunmathur.wallet.data.IdentityDocument] records are never accepted or synced to Wear,
 * and sensitive gift-card PINs (`Pass.cardPin`) are never included in watch fields.
 */
internal fun buildWatchWalletSnapshot(
    passes: List<Pass>,
    decodeFields: (String) -> List<PassField>,
    generatedAtMillis: Long,
    nowMs: Long,
): WalletWearSnapshot {
    val safePasses =
        passes.filterNot { pass ->
            pass.source.startsWith("IDENTITY", ignoreCase = true) ||
                pass.passTypeIdentifier.startsWith("local.wallet.identity", ignoreCase = true)
        }
    val ordered =
        orderPassesWithPins(
            safePasses,
            { it.isPinned },
            { it.relevantDate },
            { it.expirationDate },
            nowMs,
        )
    return buildWalletSnapshot(ordered.map { it.toWearPass(decodeFields) }, generatedAtMillis)
}

private fun Pass.toWearPass(decodeFields: (String) -> List<PassField>): WearPass {
    val primary = decodeFields(primaryFieldsJson)
    val secondary = decodeFields(secondaryFieldsJson)
    val other = decodeFields(auxiliaryFieldsJson) + decodeFields(backFieldsJson)
    return WearPass(
        id = id,
        kind = kind,
        organizationName = organizationName,
        description = description,
        logoText = logoText,
        primaryFields = primary.map { WearPassField(it.label, it.value) },
        secondaryFields = secondary.map { WearPassField(it.label, it.value) },
        otherFields = other.map { WearPassField(it.label, it.value) },
        relevantDate = relevantDate,
        expirationDate = expirationDate,
        expirationAtMillis = isoToEpochMs(expirationDate),
        backgroundColor = backgroundColor,
        foregroundColor = foregroundColor,
        barcodeFormat = barcodeFormat,
        barcodeMessage = barcodeMessage,
    )
}
