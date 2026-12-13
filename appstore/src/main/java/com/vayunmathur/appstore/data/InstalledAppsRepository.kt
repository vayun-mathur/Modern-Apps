package com.vayunmathur.appstore.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What is on the device, and which of the store's sources offers it.
 *
 * Published in two waves on purpose. The package list itself is one cheap PackageManager
 * sweep and goes out immediately; launcher icons cost a binder call and a bitmap decode
 * each, so when an [iconScope] is supplied they decode asynchronously on [iconDispatcher]
 * after [refresh] returns, leaving startup (`Route.Loading`) unblocked.
 */
class InstalledAppsRepository(
    private val context: Context,
    private val iconScope: CoroutineScope? = null,
    private val iconDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val iconLoader: (PackageManager, String) -> Drawable = { pm, pkg ->
        pm.getApplicationIcon(pkg)
    },
) {

    private val _apps = MutableStateFlow<List<InstalledInfo>>(emptyList())
    val apps: StateFlow<List<InstalledInfo>> = _apps.asStateFlow()

    private val _updatable = MutableStateFlow<List<InstalledInfo>>(emptyList())

    /**
     * [apps] minus the packages this device won't let the store install
     * ([RestrictedPackages]) or has already refused as incompatible
     * ([TvIncompatiblePackages]).
     *
     * They stay in [apps] — they are installed, and the library should say so — but every
     * update check reads this instead, so the store never offers an update it cannot apply.
     */
    val updatable: StateFlow<List<InstalledInfo>> = _updatable.asStateFlow()

    private val _icons = MutableStateFlow<Map<String, Drawable>>(emptyMap())
    val icons: StateFlow<Map<String, Drawable>> = _icons.asStateFlow()

    private val iconLock = Any()
    private var iconJob: Job? = null

    /**
     * Re-read the device. Safe to call from `onResume`.
     *
     * Publishes [apps] and [updatable] before returning. When [loadIcons] is true and
     * [iconScope] was provided, launcher icons hydrate asynchronously in the background
     * (cancelling any in-flight icon sweep); without a scope they decode inline.
     */
    suspend fun refresh(loadIcons: Boolean = true) = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val userApps = try {
            installedApplications(pm)
                .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList<ApplicationInfo>()
        }

        val apps = userApps.mapNotNull { ai -> pm.readInstalledInfo(ai) }
            .sortedBy { it.name.lowercase() }
        _apps.value = apps

        val restricted = RestrictedPackages.forDevice(context) +
            TvIncompatiblePackages.forDevice(context)
        // Archived apps are restored, not updated: an ordinary update
        // session would install fresh instead of restoring their data.
        _updatable.value = apps.filterNot { it.packageName in restricted || it.isArchived }

        if (!loadIcons) return@withContext
        val packages = userApps.map { it.packageName }
        if (iconScope != null) {
            synchronized(iconLock) {
                iconJob?.cancel()
                iconJob = iconScope.launch(iconDispatcher) {
                    val decoded = decodeIcons(pm, packages) { isActive }
                    ensureActive()
                    _icons.value = decoded
                }
            }
        } else {
            _icons.value = decodeIcons(pm, packages)
        }
    }

    private fun decodeIcons(
        pm: PackageManager,
        packages: List<String>,
        shouldContinue: () -> Boolean = { true },
    ): Map<String, Drawable> {
        val out = LinkedHashMap<String, Drawable>(packages.size)
        for (pkg in packages) {
            if (!shouldContinue()) break
            try {
                out[pkg] = iconLoader(pm, pkg)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Skip packages whose icon cannot be loaded.
            }
        }
        return out
    }

    /**
     * Every installed application, including archived ones on API 35+.
     *
     * Archived packages only appear when `MATCH_ARCHIVED_PACKAGES` is
     * requested (a `long` flag, hence the `ApplicationInfoFlags` overload,
     * API 33+); below API 35, or if that read fails, the sweep falls back
     * to the plain installed list exactly as before.
     */
    private fun installedApplications(pm: PackageManager): List<ApplicationInfo> {
        if (com.vayunmathur.appstore.platform.AppArchiving.isSupported()) {
            runCatching {
                pm.getInstalledApplications(
                    PackageManager.ApplicationInfoFlags.of(
                        PackageManager.MATCH_ALL.toLong() or PackageManager.MATCH_ARCHIVED_PACKAGES
                    )
                )
            }.getOrNull()?.let { return it }
        }
        @Suppress("DEPRECATION")
        return pm.getInstalledApplications(PackageManager.MATCH_ALL)
    }

    private fun PackageManager.readInstalledInfo(ai: ApplicationInfo): InstalledInfo? {
        // The OS fills this in for every install — including ones that predate the
        // Update-all ownership check — so no local history table needs backfilling (#885).
        // Null (adb installs, some system packages) never equals our package name,
        // which is exactly the "not managed by us" signal the caller wants.
        val source = runCatching { getInstallSourceInfo(ai.packageName) }.getOrNull()
        val installerPackage = source?.installingPackageName
        val updateOwnerPackage = if (android.os.Build.VERSION.SDK_INT >=
            android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        ) {
            runCatching { source?.updateOwnerPackageName }.getOrNull()
        } else {
            null
        }
        return try {
            val pi = getPackageInfo(ai.packageName, 0)
            InstalledInfo(
                packageName = ai.packageName,
                name = getApplicationLabel(ai).toString(),
                versionName = pi.versionName,
                versionCode = pi.longVersionCode,
                lastUpdateTime = pi.lastUpdateTime,
                installerPackage = installerPackage,
                updateOwnerPackage = updateOwnerPackage,
                // An archived package has no APK and so no PackageInfo:
                // it lands in the archivedInfo fallback below instead.
                isArchived = false,
            )
        } catch (_: Exception) {
            archivedInfo(ai, installerPackage, updateOwnerPackage)
        }
    }

    /**
     * The [InstalledInfo] of an archived package, whose APK (and so its
     * `PackageInfo`) is gone: name and version come from the archived
     * record the system kept. Null when the package is not archived —
     * i.e. the `getPackageInfo` failure above was for another reason.
     */
    private fun PackageManager.archivedInfo(
        ai: ApplicationInfo,
        installerPackage: String?,
        updateOwnerPackage: String?,
    ): InstalledInfo? {
        if (!com.vayunmathur.appstore.platform.AppArchiving.isSupported()) return null
        val archived = runCatching { getArchivedPackage(ai.packageName) }.getOrNull() ?: return null
        return InstalledInfo(
            packageName = ai.packageName,
            name = runCatching { getApplicationLabel(ai).toString() }
                .getOrDefault(ai.packageName),
            versionName = null,
            versionCode = archived.longVersionCodeCompat(),
            lastUpdateTime = 0L,
            installerPackage = installerPackage,
            updateOwnerPackage = updateOwnerPackage,
            isArchived = true,
        )
    }

    /** Archived records split the version code across major/minor fields. */
    private fun android.content.pm.ArchivedPackageInfo.longVersionCodeCompat(): Long =
        (versionCodeMajor.toLong() shl VERSION_CODE_MAJOR_SHIFT) or
            (versionCode.toLong() and VERSION_CODE_MINOR_MASK)

    private companion object {
        const val VERSION_CODE_MAJOR_SHIFT = 32
        const val VERSION_CODE_MINOR_MASK = 0xFFFF_FFFFL
    }
}
