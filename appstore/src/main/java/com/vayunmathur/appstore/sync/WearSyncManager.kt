package com.vayunmathur.appstore.sync

import android.content.Context
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.VariantRepository
import com.vayunmathur.appstore.data.WatchCatalogFilter
import com.vayunmathur.appstore.data.WatchCatalogFilter.declaresWatchFeature
import com.vayunmathur.appstore.data.resolveTrustSocketFactory
import com.vayunmathur.appstore.data.installer.urlInstallRequirement
import com.vayunmathur.appstore.data.security.ApkCertificates
import com.vayunmathur.appstore.data.security.InstallRequirement
import com.vayunmathur.appstore.data.security.InstallVerifier
import com.vayunmathur.appstore.data.security.VerificationResult
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.wearlink.FileStreamSource
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.appstore.ApkHash
import com.vayunmathur.library.wearlink.appstore.ApkOffer
import com.vayunmathur.library.wearlink.appstore.InstallResult
import com.vayunmathur.library.wearlink.appstore.PhoneWearEvent
import com.vayunmathur.library.wearlink.appstore.PhoneWearMachine
import com.vayunmathur.library.wearlink.appstore.PhoneWearState
import com.vayunmathur.library.wearlink.appstore.WatchState
import com.vayunmathur.library.wearlink.appstore.WearCatalog
import com.vayunmathur.library.wearlink.appstore.WearCatalogApp
import com.vayunmathur.library.wearlink.appstore.WearSyncProtocol
import com.vayunmathur.library.wearlink.appstore.watchSendEligibility
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

/**
 * Phone side of the wear sync over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns):
 * presence is the peer-link Connected state the conduit reports,
 * catalog/watch-state are data items, offers/results are messages and
 * APK bytes are a conduit stream.
 *
 * "Watch app absent / conduit unavailable / no watch / watch without the
 * wear store" is a normal state ([watchConnected] = false), never a crash:
 * with the Watch app absent the node reports `NotInstalled`/`Unavailable`
 * and sends simply return false. The catalog republishes on conduit
 * Connected, on unfiltered catalog updates, and on scheduled
 * [ConduitSyncTriggerReceiver] wakes.
 */
class WearSyncManager internal constructor(
    context: Context,
    private val scope: CoroutineScope,
    private val ownSigningCertificates: () -> Set<String> = {
        ApkCertificates.selfSigners(context.applicationContext)
    },
    private val downloader: (String, File) -> Unit = { url, dest ->
        downloadUrl(context.applicationContext, url, dest)
    },
    private val verifyApk: (File, InstallRequirement) -> VerificationResult = { file, req ->
        InstallVerifier.verify(context.applicationContext, listOf(file), req)
    },
    /** Test seam: replaces the variant-repo lookup in [resolveWatchVariant]. */
    private val watchVariantLookup: (suspend (UnifiedApp) -> UnifiedApp?)? = null,
    /** Test seam: replaces the variant-repo index lookup in [resolveWatchVariantState]. */
    private val watchVariantIndexLookup: (suspend () -> Map<String, UnifiedApp>?)? = null,
    /** Test seam: pre-seeded watch-variant package set for unit tests. */
    initialWatchVariantPackages: Set<String>? = null,
    /** Test seam: inject a custom [VariantRepository] for unit tests. */
    private val variantRepository: VariantRepository = VariantRepository(context.applicationContext),
) {
    private val appContext = context.applicationContext

    /** Holds singleton access, timeout constants, and the default APK downloader. */
    companion object {
        private const val TAG = "WearSyncManager"
        private const val CONNECT_TIMEOUT_MS = 30_000
        private const val READ_TIMEOUT_MS = 120_000
        private const val HTTP_OK_MIN = 200
        private const val HTTP_OK_MAX = 299
        internal const val WATCH_REPO_UNAVAILABLE_REASON = "could not reach the watch app repository"

        @Volatile
        private var instance: WearSyncManager? = null

        /** Process-wide phone wear sync shared by ViewModel and ConduitSyncTriggerReceiver. */
        fun get(context: Context): WearSyncManager = instance ?: synchronized(this) {
            instance ?: WearSyncManager(
                context = context.applicationContext,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            ).also { instance = it }
        }

        private fun downloadUrl(context: Context, url: String, target: File) {
            val connection = URL(url).openConnection()
            if (connection is HttpsURLConnection) {
                resolveTrustSocketFactory(context, TrustBundle.FIRST_PARTY)?.let {
                    connection.sslSocketFactory = it
                }
            }
            val conn = (connection as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
            }
            try {
                val code = conn.responseCode
                if (code !in HTTP_OK_MIN..HTTP_OK_MAX) throw IOException("the server returned HTTP $code")
                conn.inputStream.use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    private val listener = object : WearLinkListener {
        override fun onMessage(path: String, body: ByteArray) {
            if (path.endsWith("/open-on-phone")) {
                OpenOnPhoneLauncher.launch(
                    appContext,
                    com.vayunmathur.appstore.MainActivity::class.java,
                    body.decodeToString(),
                )
                return
            }
            if (path == WearSyncProtocol.REQUEST_SYNC_PATH) {
                val cached = lastCatalogApps
                if (cached.isNotEmpty()) syncCatalog(cached)
                return
            }
            if (path != WearSyncProtocol.INSTALL_RESULT_PATH) return
            val result = runCatching {
                WearSyncProtocol.json.decodeFromString<InstallResult>(body.decodeToString())
            }.getOrNull() ?: return
            applyEvent(
                result.packageName,
                PhoneWearEvent.ResultReceived(result),
                message = result.message.takeIf { it.isNotBlank() },
            )
        }

        override fun onData(path: String, body: ByteArray) {
            if (path != WearSyncProtocol.WATCH_STATE_PATH) return
            val watchState = runCatching {
                WearSyncProtocol.json.decodeFromString<WatchState>(body.decodeToString())
            }.getOrNull() ?: return
            reconcile(watchState)
        }
    }

    // Conduit appId = first path segment of the appstore paths (the
    // ConduitProtocol route key), not the RFCOMM handshake capability.
    private val node = WearLinkClientNode(
        appContext,
        ConduitProtocol.routeKey(WearSyncProtocol.CATALOG_PATH),
        listener,
    )

    private val lifecycleLock = Any()
    private var activeOwners = 0
    private var started = false
    private var stateJob: Job? = null

    private val _watchConnected = MutableStateFlow(false)

    /** True only when the conduit reports the peer link Connected. */
    val watchConnected: StateFlow<Boolean> = _watchConnected.asStateFlow()

    /** Last non-empty catalog offered, republished when the conduit link connects. */
    @Volatile
    private var lastCatalogApps: List<UnifiedApp> = emptyList()

    private val _states = MutableStateFlow<Map<String, PhoneWearState>>(emptyMap())
    val states: StateFlow<Map<String, PhoneWearState>> = _states.asStateFlow()

    private val _messages = MutableStateFlow<Map<String, String>>(emptyMap())
    val messages: StateFlow<Map<String, String>> = _messages.asStateFlow()

    private val _watchVariantPackages = MutableStateFlow<Set<String>?>(
        initialWatchVariantPackages ?: variantRepository.cachedVariantPackages(VariantRepository.Kind.WATCH),
    )

    /** Packages verified to have a watch build in [com.vayunmathur.appstore.data.DefaultRepos.WATCH_VARIANTS]. */
    val watchVariantPackages: StateFlow<Set<String>?> = _watchVariantPackages.asStateFlow()

    private val catalogVersions = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Acquire a lifecycle lease on the shared conduit client, starting it on 0 -> 1. */
    fun acquire() {
        synchronized(lifecycleLock) {
            activeOwners++
            if (!started) startLocked()
        }
    }

    /** Release a lifecycle lease, stopping and unbinding the conduit client on 1 -> 0. */
    fun release() {
        synchronized(lifecycleLock) {
            if (activeOwners > 0) activeOwners--
            if (activeOwners == 0 && started) stopLocked()
        }
    }

    fun start() {
        synchronized(lifecycleLock) {
            if (!started) startLocked()
        }
    }

    fun stop() {
        synchronized(lifecycleLock) {
            activeOwners = 0
            if (started) stopLocked()
        }
    }

    private fun startLocked() {
        started = true
        stateJob = scope.launch {
            node.state.collect { state ->
                val connected = state is WearLinkState.Connected
                val wasConnected = _watchConnected.value
                _watchConnected.value = connected
                if (connected && !wasConnected) {
                    // Refresh the watch-variant index and republish on Connected so
                    // the watch never sits on a stale catalog from before the link dropped.
                    refreshWatchVariants()
                    val cached = lastCatalogApps
                    if (cached.isNotEmpty()) syncCatalog(cached)
                }
                if (!connected) {
                    _states.update { current ->
                        current.mapValues { (_, s) ->
                            PhoneWearMachine.reduce(s, PhoneWearEvent.WatchGone)
                        }
                    }
                }
            }
        }
        node.start()
    }

    private fun stopLocked() {
        started = false
        stateJob?.cancel()
        stateJob = null
        node.stop()
        _watchConnected.value = false
    }

    /** Refresh the signed watch-variant index and republish if the known set changed. */
    fun refreshWatchVariants(forceRefresh: Boolean = false) {
        if (!node.isConnected && watchVariantIndexLookup == null) return
        scope.launch(Dispatchers.IO) {
            val before = _watchVariantPackages.value
            val (_, after) = resolveWatchVariantState(forceRefresh)
            if (after != null && after != before) {
                val cached = lastCatalogApps
                if (cached.isNotEmpty()) publishCatalog(cached)
            }
        }
    }

    /** Publish the watch-eligible catalog snapshot so the watch can list it standalone. */
    fun syncCatalog(apps: List<UnifiedApp>) {
        if (apps.isEmpty()) return
        lastCatalogApps = apps
        // Avoid fetching the watch-variant index on phones with no watch connected;
        // startLocked() republishes lastCatalogApps as soon as the link connects.
        if (!node.isConnected && watchVariantIndexLookup == null) return
        scope.launch(Dispatchers.IO) {
            publishCatalog(apps)
        }
    }

    /**
     * Suspend until the conduit reaches a settled state (connected or unavailable)
     * and publish [apps] if connected. Used by [ConduitSyncTriggerReceiver] under
     * a bounded timeout so cold wakes wait for service binding before finishing.
     */
    suspend fun syncCatalogNow(apps: List<UnifiedApp>): Boolean {
        if (apps.isEmpty()) return false
        lastCatalogApps = apps
        val payload = withContext(Dispatchers.IO) { prepareCatalogPayload(apps) } ?: return false
        val linkState = if (node.isConnected) {
            node.state.value
        } else {
            node.state.first { state ->
                state is WearLinkState.Connected ||
                    state is WearLinkState.NotInstalled ||
                    state is WearLinkState.Unavailable ||
                    state is WearLinkState.PermissionMissing ||
                    state is WearLinkState.BluetoothOff ||
                    state is WearLinkState.NoBondedPeer
            }
        }
        if (linkState !is WearLinkState.Connected) return false
        return withContext(Dispatchers.IO) {
            node.putData(WearSyncProtocol.CATALOG_PATH, payload)
        }
    }

    /**
     * Filter [apps] down to genuine watch-variant apps and encode the [WearCatalog]
     * payload, or return null when the watch-variant index is not yet known so the
     * caller defers publishing instead of leaking phone-only apps.
     */
    internal suspend fun prepareCatalogPayload(apps: List<UnifiedApp>): ByteArray? {
        val (variants, packages) = resolveWatchVariantState(forceRefresh = false)
        val filtered = WatchCatalogFilter.filterCatalog(apps, variants, packages) ?: return null
        noteCatalogVersions(filtered)
        return encodeWearCatalog(filtered)
    }

    private suspend fun publishCatalog(apps: List<UnifiedApp>): Boolean {
        val payload = prepareCatalogPayload(apps)
        if (payload == null) {
            Log.status(TAG, "watch variant index unavailable; deferring catalog publish")
            return false
        }
        val sent = node.putData(WearSyncProtocol.CATALOG_PATH, payload)
        if (!sent) Log.status(TAG, "catalog publish not delivered (no live WearLink session)")
        return sent
    }

    private suspend fun resolveWatchVariantState(
        forceRefresh: Boolean,
    ): Pair<Map<String, UnifiedApp>?, Set<String>?> {
        watchVariantIndexLookup?.let { lookup ->
            val index = lookup()
            val packages = index?.keys ?: _watchVariantPackages.value
            if (packages != null) _watchVariantPackages.value = packages
            return index to packages
        }
        val index = variantRepository.variantIndex(VariantRepository.Kind.WATCH, forceRefresh)
        val packages = index?.keys
            ?: variantRepository.cachedVariantPackages(VariantRepository.Kind.WATCH)
            ?: _watchVariantPackages.value
        if (packages != null) _watchVariantPackages.value = packages
        return index to packages
    }

    /** True only when [app] genuinely has a watch build. */
    fun hasWatchVariant(
        app: UnifiedApp,
        knownWatchVariants: Set<String>? = _watchVariantPackages.value,
    ): Boolean = WatchCatalogFilter.hasWatchVariant(app, knownWatchVariants)

    fun eligibility(
        app: UnifiedApp,
        knownWatchVariants: Set<String>? = _watchVariantPackages.value,
    ): String? = WatchCatalogFilter.eligibility(app, knownWatchVariants)

    /**
     * Download and verify [app]'s watch APK via [InstallVerifier] (into the wear
     * staging dir), hash it, announce the [ApkOffer], then stream the raw bytes.
     * The watch re-verifies on disk; this side reports SENDING -> ON_WATCH/FAILED honestly.
     */
    fun sendToWatch(app: UnifiedApp) {
        noteCatalogVersion(app.packageName, app.versionCode)
        if (!node.isConnected) {
            applyEvent(
                app.packageName,
                PhoneWearEvent.WatchGone,
                "no watch with the Wear OS App Store is connected",
            )
            return
        }
        eligibility(app)?.let {
            _messages.update { m -> m + (app.packageName to it) }
            return
        }
        applyEvent(app.packageName, PhoneWearEvent.SendStarted)
        scope.launch(Dispatchers.IO) {
            try {
                // Only send a genuine watch build: Modern Apps resolve from
                // fdroid-watch/repo (never falling back to an arm64 phone APK),
                // watch faces are already watch APKs, and third-party listings
                // must explicitly declare android.hardware.type.watch.
                val effectiveApp = resolveWatchVariant(app)
                    ?: throw IOException(WatchCatalogFilter.NO_WATCH_VARIANT_REASON)
                noteCatalogVersion(effectiveApp.packageName, effectiveApp.versionCode)
                val file = stageApk(effectiveApp)
                offerAndStream(effectiveApp, file)
                applyEvent(app.packageName, PhoneWearEvent.SendFinished(true))
                node.sendMessage(WearSyncProtocol.REQUEST_STATE_PATH, byteArrayOf())
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.error(TAG, "send ${app.packageName} failed", expected)
                applyEvent(
                    app.packageName,
                    PhoneWearEvent.SendFinished(false),
                    expected.message ?: "could not send to the watch",
                )
            }
        }
    }

    /**
     * The watch build of [app], or null when [app] has no watch build:
     * - [AppSource.WATCH_FACES]: the face APK itself.
     * - [AppSource.MODERN_APPS]: the matching row from `fdroid-watch/repo`
     *   (accepted even when its versionCode briefly lags the phone repo during
     *   a release rollout; throws [IOException] if the watch repo is
     *   unreachable and never falls back to the phone APK).
     * - Other sources: [app] itself only when it declares `android.hardware.type.watch`.
     */
    internal suspend fun resolveWatchVariant(app: UnifiedApp): UnifiedApp? = when (app.source) {
        AppSource.WATCH_FACES -> app
        AppSource.MODERN_APPS -> {
            watchVariantLookup?.let { lookup -> return lookup(app) }
            when (val result = variantRepository.lookup(app.packageName, VariantRepository.Kind.WATCH)) {
                is VariantRepository.LookupResult.Found ->
                    result.app.copy(name = result.app.name.ifBlank { app.name })
                VariantRepository.LookupResult.Absent -> null
                VariantRepository.LookupResult.Unavailable ->
                    throw IOException(WATCH_REPO_UNAVAILABLE_REASON)
            }
        }
        else -> app.takeIf { it.declaresWatchFeature() }
    }

    private suspend fun offerAndStream(app: UnifiedApp, file: File) {
        val offer = ApkOffer(
            packageName = app.packageName,
            name = app.name,
            versionCode = app.versionCode,
            sizeBytes = file.length(),
            sha256 = ApkHash.sha256Hex(file),
        )
        val offered = node.sendMessage(
            WearSyncProtocol.OFFER_PATH,
            WearSyncProtocol.json.encodeToString(offer).encodeToByteArray(),
        )
        if (!offered) throw IOException("watch is not connected")
        val streamed = node.sendStream(
            WearSyncProtocol.apkChannelPath(app.packageName),
            FileStreamSource(file, offer.sha256),
        )
        if (!streamed || !node.isConnected) {
            throw IOException("APK transfer failed")
        }
    }

    /** Ask the watch to surface its Install action. The wearer still taps + confirms. */
    fun requestInstall(packageName: String) {
        if (!node.isConnected) return
        applyEvent(packageName, PhoneWearEvent.InstallRequested)
        scope.launch(Dispatchers.IO) {
            node.sendMessage(
                WearSyncProtocol.REQUEST_INSTALL_PATH,
                packageName.encodeToByteArray(),
            )
        }
    }

    /**
     * Stage and verify [app]'s APK before offering or streaming it to the watch.
     *
     * Downloads into a `.tmp` file (deleted on any failure, size-checked, and
     * atomically renamed to `target`). Cached files are reused only when an
     * expected SHA-256 is published and matches. Every staged APK — fresh or
     * cached — is verified through [InstallVerifier] using the same source
     * requirement as phone installs.
     */
    internal suspend fun stageApk(app: UnifiedApp): File = withContext(Dispatchers.IO) {
        val apkUrl = app.apkUrl ?: throw IOException("this source published no downloadable APK")
        val dir = File(appContext.cacheDir, "wear").apply { mkdirs() }
        val target = File(dir, "${app.packageName}.apk")
        if (!isFreshCachedApk(app, target)) {
            downloadAndStageTmp(app, apkUrl, dir, target, downloader)
        }
        val requirement = urlInstallRequirement(
            app = app,
            ownSigningCertificates = ownSigningCertificates(),
            requireTvCompatible = false,
        )
        val verification = verifyApk(target, requirement)
        if (verification is VerificationResult.Rejected) {
            target.delete()
            throw SecurityException(verification.reason)
        }
        target
    }

    internal fun reconcile(watchState: WatchState) {
        val byPackage = watchState.apps.associateBy { it.packageName }
        _states.update { current ->
            buildMap {
                for ((pkg, state) in current) {
                    put(
                        pkg,
                        PhoneWearMachine.reduce(
                            state,
                            PhoneWearEvent.Reconciled(byPackage[pkg], catalogVersionOf(pkg)),
                        ),
                    )
                }
                for (entry in watchState.apps) {
                    if (entry.packageName !in this) {
                        put(
                            entry.packageName,
                            PhoneWearMachine.reduce(
                                PhoneWearState.NOT_DOWNLOADED,
                                PhoneWearEvent.Reconciled(entry, catalogVersionOf(entry.packageName)),
                            ),
                        )
                    }
                }
            }
        }
    }

    internal fun catalogVersionOf(packageName: String): Long =
        catalogVersions.value[packageName] ?: 0L

    internal fun lastSyncedCatalog(): List<UnifiedApp> = lastCatalogApps

    private fun noteCatalogVersion(packageName: String, versionCode: Long) {
        if (versionCode > 0L) {
            catalogVersions.update { it + (packageName to versionCode) }
        }
    }

    private fun applyEvent(
        packageName: String,
        event: PhoneWearEvent,
        message: String? = null,
    ) {
        _states.update { current ->
            val old = current[packageName] ?: PhoneWearState.NOT_DOWNLOADED
            current + (packageName to PhoneWearMachine.reduce(old, event))
        }
        if (message != null) {
            _messages.update { it + (packageName to message) }
        }
    }

    fun noteCatalogVersions(apps: List<UnifiedApp>) {
        if (apps.isEmpty()) return
        catalogVersions.update { current ->
            current + apps.associate { it.packageName to it.versionCode }
        }
    }
}

private fun encodeWearCatalog(apps: List<UnifiedApp>): ByteArray {
    val catalog = WearCatalog(
        apps.filter { watchSendEligibility(it.apkUrl, it.splitFiles.size, it.sizeBytes) == null }
            .map {
                WearCatalogApp(
                    packageName = it.packageName,
                    name = it.name,
                    versionName = it.versionName,
                    versionCode = it.versionCode,
                    sizeBytes = it.sizeBytes,
                )
            },
    )
    return WearSyncProtocol.json.encodeToString(catalog).encodeToByteArray()
}

private fun isFreshCachedApk(app: UnifiedApp, target: File): Boolean {
    val expectedHash = app.apkSha256 ?: return false
    if (!target.isFile || target.length() <= 0L) return false
    if (app.sizeBytes > 0L && target.length() != app.sizeBytes) return false
    return ApkHash.sha256Hex(target).equals(expectedHash, ignoreCase = true)
}

private fun downloadAndStageTmp(
    app: UnifiedApp,
    apkUrl: String,
    dir: File,
    target: File,
    downloader: (String, File) -> Unit,
) {
    val tmp = File(dir, "${app.packageName}.apk.tmp")
    try {
        tmp.delete()
        downloader(apkUrl, tmp)
        validateDownloadedTmp(app, tmp)
        if (!moveIntoPlace(tmp, target)) {
            throw IOException("could not stage downloaded APK")
        }
    } catch (expected: Exception) {
        tmp.delete()
        throw expected
    }
}

private fun validateDownloadedTmp(app: UnifiedApp, tmp: File) {
    val error = when {
        !tmp.isFile || tmp.length() <= 0L -> "downloaded APK is empty"
        app.sizeBytes > 0L && tmp.length() != app.sizeBytes ->
            "downloaded ${tmp.length()} bytes, expected ${app.sizeBytes}"
        tmp.length() > WearSyncProtocol.MAX_APK_BYTES ->
            "downloaded APK is too large for the watch"
        app.apkSha256 != null &&
            !ApkHash.sha256Hex(tmp).equals(app.apkSha256, ignoreCase = true) ->
            "downloaded APK does not match the catalog hash"
        else -> null
    }
    if (error != null) throw IOException(error)
}

private fun moveIntoPlace(tmp: File, target: File): Boolean {
    if (tmp.renameTo(target)) return true
    if (target.exists() && target.delete() && tmp.renameTo(target)) return true
    return false
}
