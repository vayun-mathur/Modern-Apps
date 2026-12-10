package com.vayunmathur.appstore.data

import android.content.Context
import com.vayunmathur.appstore.sync.WearLinkBridge
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.appstore.ApkOffer
import com.vayunmathur.library.wearlink.appstore.WatchAppEntry
import com.vayunmathur.library.wearlink.appstore.WatchAppEvent
import com.vayunmathur.library.wearlink.appstore.WatchAppMachine
import com.vayunmathur.library.wearlink.appstore.WatchAppPhase
import com.vayunmathur.library.wearlink.appstore.WatchState
import com.vayunmathur.library.wearlink.appstore.WearCatalog
import com.vayunmathur.library.wearlink.appstore.WearCatalogApp
import com.vayunmathur.library.wearlink.appstore.WearSyncProtocol
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString

/** One row the watch UI draws: catalog facts plus where the local copy stands. */
data class WearRow(
    val app: WearCatalogApp,
    val phase: WatchAppPhase,
    /** True when the phone asked for install; cleared once the user acts. */
    val installRequested: Boolean = false,
)

/**
 * The watch's local truth: the last catalog the phone published, the verified
 * APKs on disk (with their verified version codes), and each app's phase.
 *
 * Everything survives the phone going away — the catalog, phases, and verified
 * APK version metadata persist atomically as JSON in app-private storage and
 * the APKs as files — so the watch app works standalone with whatever it
 * already has. Phases move only through [WatchAppMachine]; this class just
 * persists and publishes the result.
 */
class WearStore internal constructor(
    private val filesDir: File,
    private val installedVersionProvider: (String) -> Long,
    private val onPublishWatchState: () -> Unit,
) {

    private constructor(context: Context) : this(
        filesDir = context.applicationContext.filesDir,
        installedVersionProvider = { packageName ->
            runCatching {
                context.applicationContext.packageManager
                    .getPackageInfo(packageName, 0).longVersionCode
            }.getOrDefault(0L)
        },
        onPublishWatchState = { WearLinkBridge.publishWatchState(context.applicationContext) },
    )

    /** Holds singleton access. */
    companion object {
        private const val TAG = "WearStore"

        @Volatile
        private var instance: WearStore? = null

        /** The process-wide store (service and UI must agree on one). */
        fun get(context: Context): WearStore = instance ?: synchronized(this) {
            instance ?: WearStore(context.applicationContext).also { instance = it }
        }
    }

    private val stateLock = Any()

    private val apkDir = File(filesDir, "wear-apks").apply { mkdirs() }
    private val catalogFile = File(filesDir, "wear-catalog.json")
    private val phasesFile = File(filesDir, "wear-phases.json")
    private val downloadedVersionsFile = File(filesDir, "wear-downloaded.json")

    private val _catalog = MutableStateFlow(loadCatalog())

    /** Last catalog snapshot from the phone; empty until the first sync. */
    val catalog: StateFlow<WearCatalog> = _catalog.asStateFlow()

    private val _phases = MutableStateFlow(loadPhases())

    /** Per-package install phase, persisted across process death. */
    val phases: StateFlow<Map<String, WatchAppPhase>> = _phases.asStateFlow()

    private val _requested = MutableStateFlow<Set<String>>(emptySet())

    /** Packages the phone asked the watch to surface Install for. */
    val requested: StateFlow<Set<String>> = _requested.asStateFlow()

    /** Verified APK version codes on disk, by package. Guarded by [stateLock]. */
    private val downloadedVersions: MutableMap<String, Long> = loadDownloadedVersions().toMutableMap()

    /** Offers announced but not yet fully streamed, by package. */
    private val pendingOffers = mutableMapOf<String, ApkOffer>()

    /** Rows for the UI: catalog order, plus on-disk apps the catalog forgot. */
    fun rows(
        catalog: WearCatalog = _catalog.value,
        phases: Map<String, WatchAppPhase> = _phases.value,
        requested: Set<String> = _requested.value,
    ): List<WearRow> {
        val known = catalog.apps.map { app ->
            WearRow(
                app = app,
                phase = phaseOf(app.packageName, catalog, phases),
                installRequested = app.packageName in requested,
            )
        }
        val onDiskOnly = downloadedPackages()
            .filter { pkg -> known.none { it.app.packageName == pkg } }
            .map { pkg ->
                WearRow(
                    app = WearCatalogApp(
                        packageName = pkg,
                        name = pkg.substringAfterLast('.'),
                        versionCode = downloadedVersionOf(pkg),
                    ),
                    phase = phaseOf(pkg, catalog, phases),
                    installRequested = pkg in requested,
                )
            }
        return known + onDiskOnly
    }

    /**
     * Current phase of [packageName], reconciled with what PackageManager says.
     *
     * Only overrides to [WatchAppPhase.INSTALLED] when the installed version is
     * at least the target version (catalog, downloaded APK, or in-flight offer)
     * and no newer verified APK is waiting to install or retry.
     */
    fun phaseOf(
        packageName: String,
        catalog: WearCatalog = _catalog.value,
        phases: Map<String, WatchAppPhase> = _phases.value,
    ): WatchAppPhase {
        val installed = installedVersion(packageName)
        val stored = phases[packageName] ?: WatchAppPhase.LISTED
        val catalogVersion = catalog.apps.firstOrNull { it.packageName == packageName }?.versionCode ?: 0L
        val downloadedVersion = downloadedVersionOf(packageName)
        val pendingOfferVersion = if (stored == WatchAppPhase.RECEIVING) {
            offerFor(packageName)?.versionCode ?: 0L
        } else {
            0L
        }
        val targetVersionCode = maxOf(catalogVersion, downloadedVersion, pendingOfferVersion)
        val hasNewerLocalApk = downloadedVersion > installed &&
            (
                stored == WatchAppPhase.READY_TO_INSTALL ||
                    stored == WatchAppPhase.INSTALLING ||
                    stored == WatchAppPhase.INSTALL_FAILED
                )
        if (installed > 0L && installed >= targetVersionCode && !hasNewerLocalApk) {
            return WatchAppPhase.INSTALLED
        }
        if (stored == WatchAppPhase.INSTALLED && targetVersionCode > installed) {
            return if (downloadedVersion > installed) {
                WatchAppPhase.READY_TO_INSTALL
            } else {
                WatchAppPhase.LISTED
            }
        }
        return stored
    }

    /** Version of [packageName] PackageManager reports installed, 0 when absent. */
    fun installedVersion(packageName: String): Long = runCatching {
        installedVersionProvider(packageName)
    }.getOrDefault(0L)

    /** File a verified APK for [packageName] lives at once received. */
    fun apkFile(packageName: String): File {
        require(
            packageName.isNotBlank() &&
                !packageName.contains('/') &&
                !packageName.contains('\\') &&
                !packageName.contains("..") &&
                !packageName.contains('\u0000')
        ) { "unsafe package name: $packageName" }
        return File(apkDir, "$packageName.apk")
    }

    /** Packages with a (verified) APK currently on disk. */
    fun downloadedPackages(): List<String> =
        apkDir.listFiles { f -> f.isFile && f.name.endsWith(".apk") }
            ?.map { it.name.removeSuffix(".apk") }
            ?.sorted()
            ?: emptyList()

    /** Replace the catalog snapshot (WearLink data item from the phone). */
    fun setCatalog(catalog: WearCatalog) {
        synchronized(stateLock) {
            _catalog.value = catalog
            runCatching {
                writeAtomically(catalogFile, WearSyncProtocol.json.encodeToString(catalog))
            }.onFailure { Log.status(TAG, "persist catalog failed: ${it.message}") }
        }
    }

    /** Remember [offer] until its channel finishes (or fails) arriving. */
    fun noteOffer(offer: ApkOffer) {
        synchronized(pendingOffers) { pendingOffers[offer.packageName] = offer }
    }

    /** The offer a channel for [packageName] must verify against, if any. */
    fun offerFor(packageName: String): ApkOffer? =
        synchronized(pendingOffers) { pendingOffers[packageName] }

    /** Forget [packageName]'s offer once its stream has been dealt with. */
    fun clearOffer(packageName: String) {
        synchronized(pendingOffers) { pendingOffers.remove(packageName) }
    }

    /**
     * Record a verified APK stored on disk for [packageName] at [versionCode]
     * and transition its phase through [WatchAppEvent.ReceiveFinished].
     */
    fun recordVerifiedDownload(packageName: String, versionCode: Long) {
        synchronized(stateLock) {
            if (versionCode > 0L) {
                downloadedVersions[packageName] = versionCode
                persistDownloadedVersionsLocked()
            }
            applyEventLocked(packageName, WatchAppEvent.ReceiveFinished(verified = true))
        }
    }

    /** Delete the verified APK for [packageName] and forget its on-disk version metadata. */
    fun clearDownloadedApk(packageName: String) {
        synchronized(stateLock) {
            runCatching { apkFile(packageName).delete() }
            if (downloadedVersions.remove(packageName) != null) {
                persistDownloadedVersionsLocked()
            }
        }
    }

    /** Feed [event] for [packageName] through the state machine and persist. */
    fun applyEvent(packageName: String, event: WatchAppEvent) {
        synchronized(stateLock) {
            applyEventLocked(packageName, event)
        }
    }

    private fun applyEventLocked(packageName: String, event: WatchAppEvent) {
        val current = _phases.value
        val old = current[packageName] ?: WatchAppPhase.LISTED
        val next = WatchAppMachine.reduce(old, event)
        if (next != old) {
            val updated = current + (packageName to next)
            _phases.value = updated
            persistPhasesLocked(updated)
        }
        if (event is WatchAppEvent.InstallTapped || event is WatchAppEvent.InstallFinished) {
            _requested.value = _requested.value - packageName
        }
    }

    /**
     * Reconcile any [WatchAppPhase.INSTALLING] entries that no longer have an
     * active PackageInstaller session (for example after a BAL-dropped prompt
     * or process death).
     */
    fun reconcileInstallingSessions(activeSessionPackages: Set<String>) {
        synchronized(stateLock) {
            val current = _phases.value
            val installing = current.filterValues { it == WatchAppPhase.INSTALLING }.keys
            for (pkg in installing) {
                if (pkg in activeSessionPackages) continue
                val installed = installedVersion(pkg)
                val downloaded = downloadedVersionOfLocked(pkg)
                val catalogVersion = _catalog.value.apps
                    .firstOrNull { it.packageName == pkg }?.versionCode ?: 0L
                val targetVersion = maxOf(catalogVersion, downloaded)
                if (installed > 0L && installed >= targetVersion) {
                    runCatching { apkFile(pkg).delete() }
                    if (downloadedVersions.remove(pkg) != null) {
                        persistDownloadedVersionsLocked()
                    }
                    applyEventLocked(pkg, WatchAppEvent.InstallFinished(installed = true))
                } else {
                    applyEventLocked(pkg, WatchAppEvent.InstallFinished(installed = false))
                }
            }
        }
    }

    /** The phone asked for install: surface it, never perform it. */
    fun noteInstallRequested(packageName: String) {
        synchronized(stateLock) {
            _requested.value = _requested.value + packageName
        }
    }

    /** This watch's truth, for the phone's per-app sync reconciliation. */
    fun watchState(): WatchState {
        val catalog = _catalog.value
        val phases = _phases.value
        val requested = _requested.value
        val packages = (catalog.apps.map { it.packageName } + downloadedPackages()).distinct()
        return WatchState(
            packages.map { pkg ->
                WatchAppEntry(
                    packageName = pkg,
                    downloadedVersionCode = downloadedVersionOf(pkg),
                    installedVersionCode = installedVersion(pkg),
                    installPending = phaseOf(pkg, catalog, phases) == WatchAppPhase.READY_TO_INSTALL ||
                        pkg in requested,
                )
            },
        )
    }

    /**
     * Publish [watchState] to the phone ([WearSyncProtocol.WATCH_STATE_PATH])
     * over WearLink; a no-op delivery-wise when no session is live.
     */
    fun publishWatchState() {
        onPublishWatchState()
    }

    /**
     * Actual verified versionCode of the APK currently on disk for [packageName],
     * or 0 when no APK exists. Never fabricates a catalog version code.
     */
    fun downloadedVersionOf(packageName: String): Long = synchronized(stateLock) {
        downloadedVersionOfLocked(packageName)
    }

    private fun downloadedVersionOfLocked(packageName: String): Long {
        val file = apkFile(packageName)
        if (!file.isFile || file.length() <= 0L) return 0L
        return downloadedVersions[packageName]?.takeIf { it > 0L } ?: 1L
    }

    private fun loadCatalog(): WearCatalog = runCatching {
        WearSyncProtocol.json.decodeFromString<WearCatalog>(catalogFile.readText())
    }.getOrDefault(WearCatalog())

    // Persisted as phase *names*: kotlinx JSON cannot use enum map keys.
    private fun loadPhases(): Map<String, WatchAppPhase> = runCatching {
        WearSyncProtocol.json.decodeFromString<Map<String, String>>(phasesFile.readText())
            .mapNotNull { (pkg, name) ->
                runCatching { WatchAppPhase.valueOf(name) }
                    .getOrNull()?.let { pkg to it }
            }
            .toMap()
    }.getOrDefault(emptyMap())

    private fun loadDownloadedVersions(): Map<String, Long> = runCatching {
        WearSyncProtocol.json.decodeFromString<Map<String, Long>>(downloadedVersionsFile.readText())
    }.getOrDefault(emptyMap())

    private fun persistPhasesLocked(phases: Map<String, WatchAppPhase>) {
        runCatching {
            writeAtomically(
                phasesFile,
                WearSyncProtocol.json.encodeToString(phases.mapValues { it.value.name }),
            )
        }.onFailure { Log.status(TAG, "persist phases failed: ${it.message}") }
    }

    private fun persistDownloadedVersionsLocked() {
        runCatching {
            writeAtomically(
                downloadedVersionsFile,
                WearSyncProtocol.json.encodeToString(downloadedVersions.toMap()),
            )
        }.onFailure { Log.status(TAG, "persist downloaded versions failed: ${it.message}") }
    }

    private fun writeAtomically(target: File, text: String) {
        val parent = target.parentFile ?: filesDir
        parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        try {
            tmp.writeText(text)
            if (!tmp.renameTo(target)) {
                target.writeText(text)
                tmp.delete()
            }
        } catch (expected: Exception) {
            tmp.delete()
            throw expected
        }
    }
}
