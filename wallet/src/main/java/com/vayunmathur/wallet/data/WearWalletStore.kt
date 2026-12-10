package com.vayunmathur.wallet.data

import android.content.Context
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.wallet.WalletWearProtocol
import com.vayunmathur.library.wearlink.wallet.WalletWearSnapshot
import com.vayunmathur.library.wearlink.wallet.WearPass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.io.File

/**
 * The watch's local truth: the last phone pass snapshot, persisted
 * atomically as JSON in app-private storage so passes and barcodes
 * render fully offline (phone absent, process cold-started).
 */
class WearWalletStore internal constructor(
    filesDir: File,
) {
    companion object {
        @Volatile private var instance: WearWalletStore? = null

        /** The process-wide store (bridge and UI must agree on one). */
        fun get(context: Context): WearWalletStore =
            instance ?: synchronized(this) {
                instance ?: WearWalletStore(context.applicationContext.filesDir).also { instance = it }
            }
    }

    private val snapshotFile = File(filesDir, "wear-wallet-snapshot.json")
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var lastSnapshot: WalletWearSnapshot = loadSnapshot()
    private val _passes = MutableStateFlow(lastSnapshot.passes)
    val passes: StateFlow<List<WearPass>> = _passes.asStateFlow()

    /** Snapshot generation the local view is based on. */
    val appliedGeneratedAtMillis: Long get() = lastSnapshot.generatedAtMillis

    /** Applies a phone snapshot; rejects older generations. Returns true when accepted. */
    fun setSnapshot(snapshot: WalletWearSnapshot): Boolean {
        if (snapshot.generatedAtMillis < lastSnapshot.generatedAtMillis) return false
        lastSnapshot = snapshot
        _passes.value = snapshot.passes
        persistScope.launch {
            AtomicJsonFile.writeTextAtomic(snapshotFile, WalletWearProtocol.json.encodeToString(snapshot))
        }
        return true
    }

    private fun loadSnapshot(): WalletWearSnapshot =
        runCatching {
            WalletWearProtocol.json.decodeFromString<WalletWearSnapshot>(snapshotFile.readText())
        }.getOrDefault(WalletWearSnapshot())
}
