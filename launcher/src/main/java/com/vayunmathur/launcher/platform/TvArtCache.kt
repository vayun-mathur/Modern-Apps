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
    private val banners = mutableMapOf<String, Drawable?>()
    private val icons = mutableMapOf<String, Drawable?>()
    private val versions = mutableMapOf<String, Pair<Long, Long>>()

    suspend fun banner(pkg: String): Drawable? = withContext(Dispatchers.IO) {
        cached(banners, pkg) ?: loadBanner(pkg)
    }

    suspend fun icon(pkg: String): Drawable? = withContext(Dispatchers.IO) {
        cached(icons, pkg) ?: loadIcon(pkg)
    }

    /** The cached entry, or null on a miss — including a hit cached under an older version. */
    private fun cached(cache: MutableMap<String, Drawable?>, pkg: String): Drawable? {
        val version = versionOf(pkg)
        val cachedVersion = synchronized(versions) { versions[pkg] }
        return synchronized(cache) {
            if (cachedVersion == version && cache.containsKey(pkg)) {
                cache[pkg]
            } else {
                cache.remove(pkg)
                null
            }
        }
    }

    private fun loadBanner(pkg: String): Drawable? {
        val banner = TvApps.banner(app.packageManager, pkg)
        synchronized(banners) { banners[pkg] = banner }
        synchronized(versions) { versions[pkg] = versionOf(pkg) }
        return banner
    }

    private fun loadIcon(pkg: String): Drawable? {
        val icon = TvApps.appIcon(app.packageManager, pkg)
        synchronized(icons) { icons[pkg] = icon }
        synchronized(versions) { versions[pkg] = versionOf(pkg) }
        return icon
    }

    /** (versionCode, lastUpdateTime) of the installed package; (-1, -1) when uninstalled. */
    private fun versionOf(pkg: String): Pair<Long, Long> = runCatching {
        val info = app.packageManager.getPackageInfo(pkg, 0)
        info.longVersionCode to info.lastUpdateTime
    }.getOrDefault(-1L to -1L)

    fun drop(pkg: String) {
        synchronized(banners) { banners.remove(pkg) }
        synchronized(icons) { icons.remove(pkg) }
        synchronized(versions) { versions.remove(pkg) }
    }
}

