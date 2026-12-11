package com.vayunmathur.appstore.data

import java.io.File

/**
 * Where downloaded APKs live, and how they die (#871).
 *
 * Every install path stages its bytes in [cacheDir] before committing them to
 * a PackageInstaller session: direct downloads as `<package>.apk` (+
 * `<package>.splitN.apk` siblings) in the root, Play splits under
 * `PlayDownloads/<package>/<versionCode>/` with `.tmp` resume files beside
 * each finished split. The session owns its own copy of the bytes once
 * `writeFiles` returns, so nothing here is needed after the install attempt
 * ends — success, failure, user-cancel or crash alike.
 *
 * What actually accumulated gigabytes: `SessionInstaller` only deleted files
 * on verification *rejection*. A committed install left its APKs behind, a
 * failed/cancelled one left them behind, and every Play update left a whole
 * version dir behind (the resume cache keys per version, so it never reused
 * them). Hence three cleanups, all funnelled through here so the naming and
 * the sweep stay in one place:
 * - [deleteStagedApks]: after every direct/APK install attempt, in a
 *   `finally` — unneeded whatever the outcome.
 * - [deletePlayDownloads]: after every Play install attempt, same deal.
 * - [sweepStale]: on startup (both entries + the update worker, which can
 *   cold-start the process alone), for whatever a crash orphaned. Age-gated
 *   so it can never race an install this process just started.
 *
 * Everything here takes the directories as arguments and touches nothing
 * else, so it unit-tests on the JVM with temp dirs.
 */
object DownloadCache {

    /**
     * Stale-file age for [sweepStale]. An install takes minutes; anything this
     * old is debris from a dead process, not an in-flight download.
     */
    const val STALE_AFTER_MS = 24 * 60 * 60 * 1000L

    /** Ensures a package name cannot escape its staging directory via path traversal. */
    private fun requireSafeSegment(packageName: String): String {
        require(
            packageName.isNotBlank() &&
                !packageName.contains('/') &&
                !packageName.contains('\\') &&
                !packageName.contains("..") &&
                !packageName.contains('\u0000')
        ) { "unsafe package name: $packageName" }
        return packageName
    }

    /** Direct-download staging name for [packageName]'s base APK. */
    fun apkName(packageName: String): String = "${requireSafeSegment(packageName)}.apk"

    /** Direct-download staging name for [packageName]'s Nth split sibling. */
    fun splitApkName(packageName: String, index: Int): String =
        "${requireSafeSegment(packageName)}.split$index.apk"

    /** The Play resume-cache tree: `PlayDownloads/<package>/<versionCode>/`. */
    fun playDir(cacheDir: File, packageName: String, versionCode: Long): File =
        File(cacheDir, "PlayDownloads/${requireSafeSegment(packageName)}/$versionCode")

    /**
     * Delete [packageName]'s staged root APKs (base + split siblings). Safe to
     * call when none exist, or twice: verification rejection already deletes.
     */
    fun deleteStagedApks(cacheDir: File, packageName: String) {
        val safe = runCatching { requireSafeSegment(packageName) }.getOrNull() ?: return
        cacheDir.listFiles { file ->
            file.isFile && (file.name == "$safe.apk" ||
                file.name.startsWith("$safe.split"))
        }?.forEach { runCatching { it.delete() } }
    }

    /**
     * Delete [packageName]'s whole Play download tree (all versions, finished
     * splits and `.tmp` resume files). Called after the install attempt ends;
     * the resume cache only ever resumes within one attempt, so keeping old
     * version dirs can never pay off.
     */
    fun deletePlayDownloads(cacheDir: File, packageName: String) {
        val safe = runCatching { requireSafeSegment(packageName) }.getOrNull() ?: return
        val dir = File(cacheDir, "PlayDownloads/$safe")
        if (dir.exists()) runCatching { dir.deleteRecursively() }
    }

    /**
     * Delete crash leftovers older than [staleAfterMs] (default [STALE_AFTER_MS]):
     * root `*.apk` files, `*.tmp` resume files under `PlayDownloads/`, version
     * dirs under `PlayDownloads/<pkg>/` with nothing fresh in them,
     * `fdroid-index/` work dirs (normally deleted in a `finally`, orphaned by
     * a crash mid-sync), and staged APKs under `wear/` (see below). Returns
     * the number of files/dirs removed.
     *
     * Small verification downloads (`fdroid-verified.json`,
     * `izzy-verified-*.json`) are deliberately left alone: they are kilobytes,
     * overwritten in place each run, and bounded by construction.
     */
    fun sweepStale(
        cacheDir: File,
        nowMs: Long = System.currentTimeMillis(),
        staleAfterMs: Long = STALE_AFTER_MS,
    ): Int {
        val cutoff = nowMs - staleAfterMs
        return sweepStaleApks(cacheDir, cutoff) +
            sweepPlayDownloads(File(cacheDir, "PlayDownloads"), cutoff) +
            sweepWearStaging(File(cacheDir, "wear"), cutoff) +
            sweepIndexWorkDir(File(cacheDir, "fdroid-index"), cutoff)
    }

    private fun sweepStaleApks(dir: File, cutoff: Long): Int =
        dir.listFiles { file ->
            file.isFile && file.name.endsWith(".apk") && file.lastModified() < cutoff
        }?.count { runCatching { it.delete() }.getOrDefault(false) } ?: 0

    private fun sweepPlayDownloads(playRoot: File, cutoff: Long): Int {
        var removed = 0
        playRoot.listFiles { file -> file.isDirectory }?.forEach { pkgDir ->
            removed += sweepPlayPackageDir(pkgDir, cutoff)
            if (pkgDir.listFiles()?.isEmpty() == true &&
                runCatching { pkgDir.delete() }.getOrDefault(false)
            ) {
                removed++
            }
        }
        return removed
    }

    private fun sweepPlayPackageDir(pkgDir: File, cutoff: Long): Int =
        pkgDir.listFiles { file -> file.isDirectory }?.count { versionDir ->
            val fresh = versionDir.walkTopDown().any { it.lastModified() >= cutoff }
            !fresh && runCatching { versionDir.deleteRecursively() }.getOrDefault(false)
        } ?: 0

    private fun sweepWearStaging(wearRoot: File, cutoff: Long): Int {
        var removed = sweepStaleApks(wearRoot, cutoff)
        if (wearRoot.isDirectory && wearRoot.listFiles()?.isEmpty() == true &&
            runCatching { wearRoot.delete() }.getOrDefault(false)
        ) {
            removed++
        }
        return removed
    }

    private fun sweepIndexWorkDir(indexRoot: File, cutoff: Long): Int =
        if (indexRoot.isDirectory && indexRoot.lastModified() < cutoff &&
            runCatching { indexRoot.deleteRecursively() }.getOrDefault(false)
        ) {
            1
        } else {
            0
        }
}
