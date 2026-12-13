package com.vayunmathur.screentime.data

import android.content.Context
import android.content.pm.PackageManager
import com.vayunmathur.library.log.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private const val TAG = "LaunchableAppsCache"
private const val CACHE_FILE_NAME = "screentime-launchable-apps.json"
private const val CACHE_VERSION = 1

/** One cached launchable `(packageName, label)` pair. */
@Serializable
data class CachedLaunchableApp(
    val packageName: String,
    val label: String,
)

/** Persisted snapshot of launchable app labels and package-change metadata. */
@Serializable
data class CachedLaunchableAppsSnapshot(
    val version: Int = CACHE_VERSION,
    val localeTag: String = "",
    val changedPackagesSeq: Int = 0,
    val apps: List<CachedLaunchableApp> = emptyList(),
)

/**
 * Non-throwing atomic JSON disk cache in `cacheDir` for launchable app labels.
 *
 * Startup hydrates from this cache off-main so `Route.Loading` never blocks on
 * a full `PackageManager` scan on repeat launches while live discovery refreshes
 * asynchronously in the background. Corrupt or incompatible files are deleted
 * on read so the caller falls back cleanly to a live scan.
 */
internal object LaunchableAppsCache {
    private val ioLock = Any()
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    internal fun cacheFile(context: Context): File = File(context.applicationContext.cacheDir, CACHE_FILE_NAME)

    fun currentChangedPackagesSeq(pm: PackageManager): Int =
        runCatching { pm.getChangedPackages(0)?.sequenceNumber ?: 0 }.getOrDefault(0)

    fun read(context: Context): CachedLaunchableAppsSnapshot? =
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
                    snapshot
                }
            }.onFailure { error ->
                Log.status(TAG, "recovering from corrupt launchable-apps cache: ${error.message}")
                runCatching { file.delete() }
            }.getOrNull()
        }

    fun write(
        context: Context,
        apps: List<Pair<String, String>>,
        localeTag: String = "",
        changedPackagesSeq: Int = 0,
    ) {
        synchronized(ioLock) {
            runCatching {
                val file = cacheFile(context)
                file.parentFile?.mkdirs()
                val snapshot =
                    CachedLaunchableAppsSnapshot(
                        version = CACHE_VERSION,
                        localeTag = localeTag,
                        changedPackagesSeq = changedPackagesSeq,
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
