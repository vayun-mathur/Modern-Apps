package com.vayunmathur.wallet.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.wallet.WalletWearProtocol
import com.vayunmathur.library.wearlink.wallet.WalletWearSnapshot
import com.vayunmathur.library.wearlink.wallet.WearPass
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.io.File

/**
 * The watch's local truth: the last phone pass snapshot, persisted
 * atomically as JSON in app-private storage so passes and barcodes
 * render fully offline (phone absent, process cold-started).
 */
class WearWalletStore internal constructor(
    filesDir: File,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Process-wide [WearWalletStore] singleton accessor. */
    companion object {
        private const val TAG = "WearWalletStore"

        @Volatile private var instance: WearWalletStore? = null

        /** The process-wide store (bridge and UI must agree on one). */
        fun get(context: Context): WearWalletStore =
            instance ?: synchronized(this) {
                instance ?: WearWalletStore(context.applicationContext.filesDir).also { instance = it }
            }
    }

    private val snapshotFile = File(filesDir, "wear-wallet-snapshot.json")
    private val lock = Any()
    private val persistMutex = Mutex()
    private val persistScope =
        CoroutineScope(
            SupervisorJob() + ioDispatcher +
                CoroutineExceptionHandler { _, throwable ->
                    safeLog("persist coroutine failed: ${throwable.message}")
                },
        )

    private var lastSnapshot: WalletWearSnapshot = loadSnapshot()
    private var snapshotDirty = false
    private val _passes = MutableStateFlow(lastSnapshot.passes)
    val passes: StateFlow<List<WearPass>> = _passes.asStateFlow()

    /** Snapshot generation the local view is based on. */
    val appliedGeneratedAtMillis: Long
        get() = synchronized(lock) { lastSnapshot.generatedAtMillis }

    /** Applies a phone snapshot; rejects older generations. Returns true when accepted. */
    fun setSnapshot(snapshot: WalletWearSnapshot): Boolean {
        val accepted =
            synchronized(lock) {
                if (snapshot.generatedAtMillis < lastSnapshot.generatedAtMillis) {
                    false
                } else {
                    lastSnapshot = snapshot
                    _passes.value = snapshot.passes
                    snapshotDirty = true
                    true
                }
            }
        if (!accepted) return false
        persistScope.launch { flushDirtyToDisk() }
        return true
    }

    /** Flushes any queued disk writes synchronously; intended for unit tests. */
    internal suspend fun awaitPersisted() {
        flushDirtyToDisk()
    }

    /** Cancels background persistence coroutines; intended for disposable/test instances. */
    internal fun close() {
        persistScope.cancel()
    }

    private suspend fun flushDirtyToDisk() {
        persistMutex.withLock {
            while (true) {
                val snapshotToWrite =
                    synchronized(lock) {
                        if (snapshotDirty) {
                            snapshotDirty = false
                            lastSnapshot
                        } else {
                            null
                        }
                    }
                if (snapshotToWrite == null) break
                val encoded = WalletWearProtocol.json.encodeToString(snapshotToWrite)
                if (!AtomicJsonFile.writeTextAtomic(snapshotFile, encoded)) {
                    safeLog("persist snapshot failed")
                }
            }
        }
    }

    private fun loadSnapshot(): WalletWearSnapshot {
        if (!snapshotFile.exists()) return WalletWearSnapshot()
        return runCatching {
            WalletWearProtocol.json.decodeFromString<WalletWearSnapshot>(snapshotFile.readText())
        }.onFailure {
            safeLog("corrupt snapshot file, resetting to empty: ${it.message}")
        }.getOrDefault(WalletWearSnapshot())
    }

    private fun safeLog(message: String) {
        runCatching { Log.status(TAG, message) }
    }
}
