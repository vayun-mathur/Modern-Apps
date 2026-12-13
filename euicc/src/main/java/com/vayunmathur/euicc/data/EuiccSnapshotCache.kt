package com.vayunmathur.euicc.data

import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private const val TAG = "EuiccSnapshotCache"
private const val CACHE_FILE_NAME = "euicc-snapshot-cache.json"
private const val CACHE_VERSION = 1

/**
 * Last-known eUICC hardware snapshot persisted locally so repeat cold starts can
 * leave `Route.Loading` immediately (stale-while-revalidate) while a live APDU
 * query refreshes in the background.
 */
@Serializable
data class EuiccSnapshot(
    val version: Int = CACHE_VERSION,
    val eid: String? = null,
    val info: EuiccInfo? = null,
    val profiles: List<Profile> = emptyList(),
    val notifications: List<Notification> = emptyList(),
)

/**
 * Non-throwing atomic JSON disk cache in `cacheDir` for [EuiccSnapshot].
 *
 * Corrupt or incompatible cache files are deleted on read so the caller falls
 * back cleanly to a live hardware query and repopulates a valid snapshot.
 */
internal object EuiccSnapshotCache {
    private val ioLock = Any()
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    internal fun cacheFile(context: Context): File = File(context.applicationContext.cacheDir, CACHE_FILE_NAME)

    fun read(context: Context): EuiccSnapshot? =
        synchronized(ioLock) {
            val file = cacheFile(context)
            if (!file.exists()) return@synchronized null
            runCatching {
                val snapshot = json.decodeFromString<EuiccSnapshot>(file.readText())
                if (snapshot.version != CACHE_VERSION) {
                    Log.status(TAG, "dropping incompatible eUICC cache version=${snapshot.version}")
                    file.delete()
                    null
                } else {
                    snapshot
                }
            }.onFailure { error ->
                Log.status(TAG, "recovering from corrupt eUICC cache: ${error.message}")
                runCatching { file.delete() }
            }.getOrNull()
        }

    fun write(
        context: Context,
        snapshot: EuiccSnapshot,
    ) {
        synchronized(ioLock) {
            runCatching {
                val file = cacheFile(context)
                file.parentFile?.mkdirs()
                val encoded = json.encodeToString(snapshot.copy(version = CACHE_VERSION))
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(encoded)
                if (!tmp.renameTo(file)) {
                    file.writeText(encoded)
                    tmp.delete()
                }
            }.onFailure { error ->
                Log.status(TAG, "failed writing eUICC cache: ${error.message}")
            }
        }
    }

    fun clear(context: Context) {
        synchronized(ioLock) {
            runCatching {
                val file = cacheFile(context)
                file.delete()
                File(file.parentFile, "${file.name}.tmp").delete()
            }.onFailure { error ->
                Log.status(TAG, "failed clearing eUICC cache: ${error.message}")
            }
        }
    }
}
