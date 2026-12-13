package com.vayunmathur.parentalcontrols.data

import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private const val TAG = "LaunchableAppsCache"
private const val CACHE_FILE_NAME = "parentalcontrols-launchable-apps.json"
private const val CACHE_VERSION = 1

/** One cached supervisable `(packageName, label)` entry. */
@Serializable
data class CachedLaunchableApp(
    val packageName: String,
    val label: String,
)

/** Persisted snapshot of supervisable launchable apps. */
@Serializable
data class CachedLaunchableAppsSnapshot(
    val version: Int = CACHE_VERSION,
    val apps: List<CachedLaunchableApp> = emptyList(),
)

/**
 * Non-throwing atomic JSON disk cache in `cacheDir` for the supervisable
 * launchable app list.
 *
 * Startup hydrates `installed` from this cache off-main so `Route.Loading`
 * resolves immediately on repeat launches while live `PackageManager` scanning
 * refreshes in the background. Corrupt or incompatible files are deleted on
 * read so the caller falls back cleanly to a live query.
 */
internal object LaunchableAppsCache {
    private val ioLock = Any()
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    internal fun cacheFile(context: Context): File = File(context.applicationContext.cacheDir, CACHE_FILE_NAME)

    fun read(context: Context): List<Pair<String, String>>? =
        synchronized(ioLock) {
            val file = cacheFile(context)
            if (!file.exists()) return@synchronized null
            runCatching {
                val snapshot = json.decodeFromString<CachedLaunchableAppsSnapshot>(file.readText())
                if (snapshot.version != CACHE_VERSION) {
                    Log.status(TAG, "dropping incompatible launchable-apps cache version=${snapshot.version}")
                    file.delete()
                    null
                } else {
                    snapshot.apps.map { it.packageName to it.label }
                }
            }.onFailure { error ->
                Log.status(TAG, "recovering from corrupt launchable-apps cache: ${error.message}")
                runCatching { file.delete() }
            }.getOrNull()
        }

    fun write(
        context: Context,
        apps: List<Pair<String, String>>,
    ) {
        synchronized(ioLock) {
            runCatching {
                val file = cacheFile(context)
                file.parentFile?.mkdirs()
                val snapshot =
                    CachedLaunchableAppsSnapshot(
                        version = CACHE_VERSION,
                        apps = apps.map { (pkg, label) -> CachedLaunchableApp(pkg, label) },
                    )
                val encoded = json.encodeToString(snapshot)
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(encoded)
                if (!tmp.renameTo(file)) {
                    file.writeText(encoded)
                    tmp.delete()
                }
            }.onFailure { error ->
                Log.status(TAG, "failed writing launchable-apps cache: ${error.message}")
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
                Log.status(TAG, "failed clearing launchable-apps cache: ${error.message}")
            }
        }
    }
}
