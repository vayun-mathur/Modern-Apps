package com.vayunmathur.launcher.platform

import android.app.Application
import android.graphics.drawable.Drawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Per-process banner/icon cache: package-change rebuilds re-query the package list but must
 * not re-rasterise art the grid already holds. Drawables are immutable snapshots, so sharing
 * them across rebuilds is safe.
 *
 * Entries are only valid for the package install they were loaded from: an update install
 * replaces the APK under the same package name, usually at the same versionCode (every app
 * shares `version.txt`, and ad-hoc TV installs are raw `adb install -r` at that code), so a
 * package-name key alone would serve the previous build's art for the rest of this
 * process's life — and the launcher process, as the HOME app, routinely outlives the
 * installs it displays. Each lookup therefore re-reads the installed (versionCode,
 * lastUpdateTime) stamp and reloads on a mismatch — lastUpdateTime moves on every
 * reinstall, including same-versionCode ones — and [TvHomeViewModel] additionally drops
 * the changed package on every package broadcast, so a missed or reordered broadcast
 * cannot pin stale art either.
 */
class TvArtCache(private val app: Application) {
    private data class CachedEntry(val version: Pair<Long, Long>, val drawable: Drawable?)

    private val lock = Any()
    private val banners = mutableMapOf<String, CachedEntry>()
    private val icons = mutableMapOf<String, CachedEntry>()

    suspend fun banner(pkg: String): Drawable? = withContext(Dispatchers.IO) {
        getOrLoad(banners, pkg) { TvApps.banner(app.packageManager, pkg) }
    }

    suspend fun icon(pkg: String): Drawable? = withContext(Dispatchers.IO) {
        getOrLoad(icons, pkg) { TvApps.appIcon(app.packageManager, pkg) }
    }

    private fun getOrLoad(
        cache: MutableMap<String, CachedEntry>,
        pkg: String,
        loader: () -> Drawable?,
    ): Drawable? {
        val version = versionOf(pkg)
        synchronized(lock) {
            val hit = cache[pkg]
            if (hit != null && hit.version == version) return hit.drawable
            cache.remove(pkg)
        }
        val loaded = loader()
        val postVersion = versionOf(pkg)
        synchronized(lock) {
            cache[pkg] = CachedEntry(postVersion, loaded)
        }
        return loaded
    }

    /** (versionCode, lastUpdateTime) of the installed package; (-1, -1) when uninstalled. */
    private fun versionOf(pkg: String): Pair<Long, Long> = runCatching {
        val info = app.packageManager.getPackageInfo(pkg, 0)
        info.longVersionCode to info.lastUpdateTime
    }.getOrDefault(-1L to -1L)

    fun drop(pkg: String) {
        synchronized(lock) {
            banners.remove(pkg)
            icons.remove(pkg)
        }
    }

    /** Returns any cached banner/icon without hitting PackageManager, or null on a miss. */
    internal fun peekEntry(pkg: String): TvCachedArt? = synchronized(lock) {
        val b = banners[pkg]
        val i = icons[pkg]
        if (b == null && i == null) return@synchronized null
        val ver = b?.version ?: i?.version ?: (0L to 0L)
        TvCachedArt(
            banner = b?.drawable,
            icon = i?.drawable,
            versionCode = ver.first.coerceAtLeast(0L),
            lastUpdateTime = ver.second.coerceAtLeast(0L),
            complete = b != null && i != null,
        )
    }
}

/** Non-blocking in-memory art snapshot returned by [TvArtCache.peekEntry]. */
internal data class TvCachedArt(
    val banner: Drawable?,
    val icon: Drawable?,
    val versionCode: Long,
    val lastUpdateTime: Long,
    val complete: Boolean,
)

