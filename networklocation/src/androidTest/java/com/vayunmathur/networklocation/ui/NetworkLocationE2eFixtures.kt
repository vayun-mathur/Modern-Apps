package com.vayunmathur.networklocation.ui

import android.content.Context
import android.os.SystemClock
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.vayunmathur.library.downloadservice.ModelDownloadWorker
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.networklocation.platform.OfflineDatabases
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Deterministic disk, WorkManager, and DataStore fixtures for `:networklocation`
 * instrumentation tests. Keeps every test isolated and offline-reliable without
 * ever fetching multi-GB production databases over the network.
 */
internal object NetworkLocationE2eFixtures {
    private const val GEOCODER_MAGIC = 0x4D414745
    private const val GEOCODER_VERSION_CURRENT = 5
    private const val GEOCODER_VERSION_LEGACY = 4

    private val DATABASE_FILES =
        listOf(
            OfflineDatabases.GEOCODER,
            OfflineDatabases.WIFI,
            OfflineDatabases.CELL,
        )

    private val SUPERSEDED_FILES =
        listOf(
            "geocoder.geodb",
            "geocoder-v3.geodb",
            "wifi.wpsdb",
            "cells.wpsdb",
            "wifi-v2.wpsdb",
            "cells-v2.wpsdb",
        )

    /** Cancels and prunes all WorkManager jobs, clears DB files, and resets DataStore metrics. */
    fun resetAppState(context: Context = NetworkLocationE2eHarness.targetContext()) {
        cancelAndPruneDownloads(context)
        clearDatabases(context)
        resetDownloadMetrics(context)
    }

    /** Stops any active/failed `ModelDownloadWorker` jobs and prunes finished records. */
    fun cancelAndPruneDownloads(context: Context = NetworkLocationE2eHarness.targetContext()) {
        val wm = WorkManager.getInstance(context)
        wm.cancelAllWork().result.get()
        val activeDeadline = SystemClock.uptimeMillis() + NetworkLocationE2eHarness.TIMEOUT_MS
        while (SystemClock.uptimeMillis() < activeDeadline) {
            val infos = wm.getWorkInfosByTag(ModelDownloadWorker::class.java.name).get()
            val anyActive =
                infos.any {
                    it.state == WorkInfo.State.ENQUEUED ||
                        it.state == WorkInfo.State.RUNNING ||
                        it.state == WorkInfo.State.BLOCKED
                }
            if (!anyActive) break
            SystemClock.sleep(NetworkLocationE2eHarness.POLL_INTERVAL_MS)
        }
        wm.pruneWork().result.get()
        val pruneDeadline = SystemClock.uptimeMillis() + NetworkLocationE2eHarness.TIMEOUT_MS
        while (SystemClock.uptimeMillis() < pruneDeadline) {
            val infos = wm.getWorkInfosByTag(ModelDownloadWorker::class.java.name).get()
            if (infos.none { !it.state.isFinished || it.state == WorkInfo.State.FAILED }) break
            wm.pruneWork().result.get()
            SystemClock.sleep(NetworkLocationE2eHarness.POLL_INTERVAL_MS)
        }
    }

    /** Removes all current, partial, and superseded offline database files from device-protected storage. */
    fun clearDatabases(context: Context = NetworkLocationE2eHarness.targetContext()) {
        val dir = OfflineDatabases.dir(context)
        for (name in DATABASE_FILES) {
            File(dir, name).delete()
            File(dir, "$name.part").delete()
            File(dir, "$name.part.chunks").delete()
            File(dir, "$name.migrating").delete()
        }
        for (stale in SUPERSEDED_FILES) {
            File(dir, stale).delete()
        }
    }

    /** Resets persisted download progress/speed/verification metrics in `DataStoreUtils`. */
    fun resetDownloadMetrics(context: Context = NetworkLocationE2eHarness.targetContext()) {
        val ds = DataStoreUtils.getInstance(context)
        runBlocking {
            val keysToRemove = mutableListOf<String>()
            for (name in DATABASE_FILES) {
                ds.setDouble("progress_$name", 0.0)
                ds.setDouble("speed_$name", 0.0)
                keysToRemove.add("progress_$name")
                keysToRemove.add("speed_$name")
                keysToRemove.add("verified_$name")
                keysToRemove.add("validator_$name")
            }
            ds.removeKeys(keysToRemove)
        }
    }

    /** Seeds deterministic progress and speed metrics for one database file in `DataStoreUtils`. */
    fun seedDownloadMetrics(
        fileName: String,
        progress: Double,
        speedMbps: Double,
        context: Context = NetworkLocationE2eHarness.targetContext(),
    ) {
        val ds = DataStoreUtils.getInstance(context)
        runBlocking {
            ds.setDouble("progress_$fileName", progress)
            ds.setDouble("speed_$fileName", speedMbps)
        }
    }

    /** Writes a valid v5 `geocoder.db` header (magic `"MAGE"` + version 5 + 0 records). */
    fun installValidGeocoderFixture(context: Context = NetworkLocationE2eHarness.targetContext()) {
        writeBigEndianInts(
            OfflineDatabases.file(context, OfflineDatabases.GEOCODER),
            intArrayOf(GEOCODER_MAGIC, GEOCODER_VERSION_CURRENT, 0),
        )
    }

    /** Writes a superseded v4 `geocoder.db` header that `OfflineDatabases.isPresent` must reject. */
    fun installLegacyGeocoderFixture(context: Context = NetworkLocationE2eHarness.targetContext()) {
        writeBigEndianInts(
            OfflineDatabases.file(context, OfflineDatabases.GEOCODER),
            intArrayOf(GEOCODER_MAGIC, GEOCODER_VERSION_LEGACY, 0),
        )
    }

    /** Writes non-`"MAGE"` bytes to `geocoder.db` that `OfflineDatabases.isPresent` must reject. */
    fun installCorruptGeocoderFixture(context: Context = NetworkLocationE2eHarness.targetContext()) {
        val file = OfflineDatabases.file(context, OfflineDatabases.GEOCODER)
        file.parentFile?.mkdirs()
        file.writeBytes("BAD_HEADER!!".toByteArray(Charsets.US_ASCII))
    }

    /** Writes a deterministic non-empty Wi-Fi beacon store fixture. */
    fun installWifiFixture(context: Context = NetworkLocationE2eHarness.targetContext()) {
        val file = OfflineDatabases.file(context, OfflineDatabases.WIFI)
        file.parentFile?.mkdirs()
        file.writeBytes(byteArrayOf(0x57, 0x50, 0x53, 0x33))
    }

    /** Writes a deterministic non-empty cell beacon store fixture. */
    fun installCellFixture(context: Context = NetworkLocationE2eHarness.targetContext()) {
        val file = OfflineDatabases.file(context, OfflineDatabases.CELL)
        file.parentFile?.mkdirs()
        file.writeBytes(byteArrayOf(0x43, 0x45, 0x4C, 0x33))
    }

    /** Installs all three valid deterministic database fixtures on device-protected storage. */
    fun installAllDatabases(context: Context = NetworkLocationE2eHarness.targetContext()) {
        installValidGeocoderFixture(context)
        installWifiFixture(context)
        installCellFixture(context)
    }

    /** Creates deterministic superseded database files that `OfflineDatabases.pruneStale` must delete. */
    fun installSupersededStaleFiles(context: Context = NetworkLocationE2eHarness.targetContext()): List<File> {
        val dir = OfflineDatabases.dir(context)
        dir.mkdirs()
        val names = listOf("wifi-v2.wpsdb", "cells-v2.wpsdb", "geocoder-v3.geodb")
        return names.map { name ->
            File(dir, name).apply { writeBytes(byteArrayOf(0x53, 0x54, 0x41, 0x4C)) }
        }
    }

    /**
     * Deterministically produces a real `WorkInfo.State.FAILED` entry tagged with
     * `ModelDownloadWorker` without touching the network: `ModelDownloadWorker.doWork()`
     * returns `Result.failure()` immediately when input specs are empty.
     */
    fun enqueueDeterministicFailedDownload(context: Context = NetworkLocationE2eHarness.targetContext()) {
        val wm = WorkManager.getInstance(context)
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>().build()
        wm.enqueue(request).result.get()
        val deadline = SystemClock.uptimeMillis() + NetworkLocationE2eHarness.TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            val state = wm.getWorkInfoById(request.id).get()?.state
            if (state == WorkInfo.State.FAILED) return
            SystemClock.sleep(NetworkLocationE2eHarness.POLL_INTERVAL_MS)
        }
        throw AssertionError("Deterministic empty-spec ModelDownloadWorker never reached FAILED state")
    }

    fun hasActiveDownloadWork(context: Context = NetworkLocationE2eHarness.targetContext()): Boolean {
        val infos =
            WorkManager
                .getInstance(context)
                .getWorkInfosByTag(ModelDownloadWorker::class.java.name)
                .get()
        return infos.any {
            it.state == WorkInfo.State.ENQUEUED ||
                it.state == WorkInfo.State.RUNNING ||
                it.state == WorkInfo.State.BLOCKED
        }
    }

    private fun writeBigEndianInts(
        file: File,
        values: IntArray,
    ) {
        file.parentFile?.mkdirs()
        val bytes = ByteArray(values.size * 4)
        values.forEachIndexed { index, value ->
            val offset = index * 4
            bytes[offset] = ((value ushr 24) and 0xFF).toByte()
            bytes[offset + 1] = ((value ushr 16) and 0xFF).toByte()
            bytes[offset + 2] = ((value ushr 8) and 0xFF).toByte()
            bytes[offset + 3] = (value and 0xFF).toByte()
        }
        file.writeBytes(bytes)
    }
}
