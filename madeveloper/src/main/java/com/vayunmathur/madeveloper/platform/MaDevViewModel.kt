package com.vayunmathur.madeveloper.platform

import android.app.Application
import com.vayunmathur.library.ui.friendlyError
import android.app.PendingIntent
import android.os.Build
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.WebSocketHandshakeException
import com.vayunmathur.madeveloper.data.DevRegistrar
import com.vayunmathur.madeveloper.data.GitHostRepository
import com.vayunmathur.madeveloper.data.DevSocketTransport
import com.vayunmathur.madeveloper.data.WebSocketDevTransport
import com.vayunmathur.madeveloper.domain.CatalogApp
import com.vayunmathur.madeveloper.domain.DevMessage
import com.vayunmathur.madeveloper.domain.DevRegistration
import com.vayunmathur.madeveloper.domain.DevProtocol
import com.vayunmathur.madeveloper.domain.GitFile
import com.vayunmathur.madeveloper.domain.GitIssue
import com.vayunmathur.madeveloper.domain.GitPr
import com.vayunmathur.madeveloper.domain.GitRepo
import com.vayunmathur.madeveloper.domain.InstallPhase
import com.vayunmathur.madeveloper.domain.InstalledAppInfo
import com.vayunmathur.madeveloper.domain.PendingInstall
import com.vayunmathur.madeveloper.domain.RepoBrowser
import com.vayunmathur.madeveloper.domain.RepoBrowserState
import com.vayunmathur.madeveloper.domain.RepoDetail
import com.vayunmathur.madeveloper.domain.TestsStatus
import com.vayunmathur.madeveloper.domain.TreeEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** UI state for the git, catalog and push areas. */
data class MaDevUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val repos: List<GitRepo> = emptyList(),
    val tests: TestsStatus? = null,
    val issues: List<GitIssue> = emptyList(),
    val prs: List<GitPr> = emptyList(),
    val catalog: List<CatalogApp> = emptyList(),
    val repoDetails: Map<String, RepoDetail> = emptyMap(),
    val browsers: Map<String, RepoBrowserState> = emptyMap(),
    val repoError: String? = null,
    val connected: Boolean = false,
    val pairingCode: String = "",
    val paired: Boolean = false,
    /** Registered but the server has not approved this device yet (socket refused 403). */
    val awaitingApproval: Boolean = false,
    val pending: List<PendingInstall> = emptyList(),
    /** True when the git/catalog data on screen is last-good, not a live fetch. */
    val stale: Boolean = false,
    /** When the stale data was fetched, if known. */
    val staleAtMillis: Long? = null,
)

/** Holds Developer state: git pages, catalog, push socket and installs. */
class MaDevViewModel(app: Application) : AndroidViewModel(app) {
    // Test seams (internal, production defaults): the host repository, how
    // the push socket is opened, and how a pushed APK's bytes are fetched.
    // They exist so the state machine below can run off-device; the app
    // itself always takes the defaults.
    internal var repo: GitHostRepository = GitHostRepository(
        lastGood = com.vayunmathur.madeveloper.data.FileLastGoodStore(
            File(app.filesDir, "git_host_last_good")
        ),
    )

    /** Fetch time of the newest live data shown, for labelling kept/stale data. */
    private var lastLiveFetchMillis: Long? = null
    internal var transportFactory: suspend (String, String?) -> DevSocketTransport =
        { url, token -> WebSocketDevTransport.connect(url, token) }
    internal var deviceRegistrar: suspend (String) -> DevRegistration =
        { deviceName -> DevRegistrar().register(deviceName) }
    internal var apkFetcher: suspend (String) -> Pair<Int, ByteArray> =
        { url -> NetworkClient.performRequestBytes(url) }
    /**
     * Maps a failed pushed install to the text stored in [PendingInstall.error].
     *
     * This class raises its own known conditions with `error(...)`
     * ("Download failed: HTTP <status>", "APK hash does not match the
     * pushed sha256"): those are authored and actionable (the hash one is
     * security-relevant), so keep them verbatim. Every other throwable is
     * a genuine caught exception - never surface its raw text, map it
     * through [friendlyError] instead. (Same contract as securemail's
     * toStateError.)
     */
    private fun Throwable.toStateError(): String =
        (this as? IllegalStateException)?.message?.takeIf { it.isNotBlank() }
            ?: getApplication<Application>().friendlyError(this)

    private val pairing = PairingStore(app)
    private var transport: DevSocketTransport? = null
    private var pushJob: Job? = null
    private val downloadJobs = mutableMapOf<String, Job>()
    private var reconnectAttempt = 0

    /** Newest commits-request generation per repo; see [loadCommits]. */
    private var commitsGenerations: Map<String, Int> = emptyMap()
    private var homeLoadStarted = false

    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once initial cached or live home data has settled. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    // Paired stays false until the socket actually connects: holding a token
    // only proves registration, not that the owner approved this device.
    var state by mutableStateOf(MaDevUiState(pairingCode = pairing.pairingCode() ?: ""))
        private set

    /** Loads home data (hydrating local cache first when available) and starts the push socket. */
    fun loadHome() {
        if (state.repos.isNotEmpty()) {
            _hasLoaded.value = true
            return
        }
        if (homeLoadStarted) return
        homeLoadStarted = true
        connectPush()
        state = state.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                val cached = runCatching { repo.cachedHome() }.getOrNull()
                if (cached != null) {
                    state = state.copy(
                        repos = cached.repos.ifEmpty { state.repos },
                        tests = cached.tests ?: state.tests,
                        issues = cached.issues.ifEmpty { state.issues },
                        prs = cached.prs.ifEmpty { state.prs },
                    )
                    if (cached.repos.isNotEmpty()) _hasLoaded.value = true
                }
                fetchHome()
            } finally {
                _hasLoaded.value = true
            }
        }
    }

    /** Reloads repositories, CI, issues and pull requests. */
    fun refresh() {
        state = state.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                fetchHome()
            } finally {
                _hasLoaded.value = true
            }
        }
    }

    private suspend fun fetchHome() {
        // Each fetch settles independently: one failing endpoint must not
        // blank the others, and a failure with last-good (disk, or data
        // already on screen) serves that instead of emptying the app.
        coroutineScope {
            val repos = async { runCatching { repo.reposResult() } }
            val tests = async { runCatching { repo.testsResult() } }
            val issues = async { runCatching { repo.issuesResult() } }
            val prs = async { runCatching { repo.prsResult() } }
            val reposR = repos.await()
            val testsR = tests.await()
            val issuesR = issues.await()
            val prsR = prs.await()
            val results = listOf(reposR, testsR, issuesR, prsR)
            val anyStale = results.any { it.getOrNull()?.stale == true } ||
                (reposR.isFailure && state.repos.isNotEmpty()) ||
                (testsR.isFailure && state.tests != null) ||
                (issuesR.isFailure && state.issues.isNotEmpty()) ||
                (prsR.isFailure && state.prs.isNotEmpty())
            val staleAt = results.mapNotNull { it.getOrNull() }
                .filter { it.stale }.mapNotNull { it.fetchedAtMillis }.maxOrNull()
                ?: if (anyStale) lastLiveFetchMillis else null
            results.mapNotNull { it.getOrNull() }.filter { !it.stale }
                .mapNotNull { it.fetchedAtMillis }.maxOrNull()
                ?.let { lastLiveFetchMillis = it }
            state = state.copy(
                loading = false,
                repos = reposR.getOrNull()?.value ?: state.repos,
                tests = testsR.getOrNull()?.value ?: state.tests,
                issues = issuesR.getOrNull()?.value ?: state.issues,
                prs = prsR.getOrNull()?.value ?: state.prs,
                stale = anyStale,
                staleAtMillis = if (anyStale) staleAt else null,
                // An error only when there is nothing (live, stale or
                // already on screen) to show for the headline fetch.
                error = if (reposR.isFailure && state.repos.isEmpty()) {
                    getApplication<Application>().friendlyError(
                        reposR.exceptionOrNull() as? java.io.IOException
                            ?: java.io.IOException(reposR.exceptionOrNull()?.message)
                    )
                } else {
                    null
                },
            )
        }
    }

    /** Loads the read-only build catalog. */
    fun loadCatalog(force: Boolean = false) {
        if (!force && state.catalog.isNotEmpty()) return
        state = state.copy(loading = true, error = null)
        viewModelScope.launch {
            runCatching { repo.catalogResult() }
                .onSuccess { result ->
                    if (!result.stale) result.fetchedAtMillis?.let { lastLiveFetchMillis = it }
                    state = state.copy(
                        loading = false,
                        catalog = result.value,
                        stale = if (result.stale) true else state.stale,
                        staleAtMillis = if (result.stale) result.fetchedAtMillis else state.staleAtMillis,
                    )
                }
                .onFailure { e ->
                    state = if (state.catalog.isEmpty()) {
                        state.copy(loading = false, error = getApplication<Application>().friendlyError(e))
                    } else {
                        state.copy(
                            loading = false,
                            stale = true,
                            staleAtMillis = state.staleAtMillis ?: lastLiveFetchMillis,
                        )
                    }
                }
        }
    }

    /** Loads repo detail (branches + recent commits) and opens its browser. */
    fun loadRepo(name: String) {
        if (state.browsers.containsKey(name)) return
        viewModelScope.launch {
            try {
                val detail = repo.repo(name)
                state = state.copy(
                    repoDetails = state.repoDetails + (name to detail),
                    browsers = state.browsers + (name to RepoBrowser.open(detail)),
                    repoError = null,
                )
            } catch (e: java.io.IOException) {
                state = state.copy(repoError = getApplication<Application>().friendlyError(e))
            }
        }
    }

    /** The browser state for [name], if its detail has loaded. */
    fun browser(name: String): RepoBrowserState? = state.browsers[name]

    /** Switches [name] to [branch]; resets tree path and commits, then reloads. */
    fun selectBranch(name: String, branch: String) {
        val current = state.browsers[name] ?: return
        updateBrowser(RepoBrowser.selectBranch(current, branch))
        loadCommits(name, loadMore = false)
    }

    /** Navigates the tree browser for [name] to [path]. */
    fun navigateTree(name: String, path: String) {
        val current = state.browsers[name] ?: return
        updateBrowser(RepoBrowser.navigateTo(current, path))
    }

    /**
     * Loads the first commits page, or appends the next when [loadMore].
     *
     * The page is fetched for the branch (and cursor) captured here; several
     * requests for one repo can be in flight at once (a branch switch starts
     * a fresh load while a slow earlier page — or a load-more — is still
     * out). Each request takes the next per-repo generation, and a result is
     * applied only while it is still the newest request for that repo and
     * the browser is still on the branch it was fetched for: a late page for
     * a previous branch must never land in the current branch's list, and a
     * superseded failure must not flag the repo the user has moved to.
     */
    fun loadCommits(name: String, loadMore: Boolean) {
        val browser = state.browsers[name] ?: return
        if (loadMore && browser.commitsExhausted) return
        val requestedBranch = browser.branch
        val generation = (commitsGenerations[name] ?: 0) + 1
        commitsGenerations = commitsGenerations + (name to generation)
        viewModelScope.launch {
            try {
                val page = repo.commits(
                    name, requestedBranch, GitHostRepository.COMMITS_PAGE_SIZE,
                    if (loadMore) browser.nextCommitCursor else null,
                )
                val current = state.browsers[name] ?: return@launch
                if (commitsGenerations[name] != generation || current.branch != requestedBranch) {
                    return@launch
                }
                updateBrowser(
                    if (loadMore) {
                        RepoBrowser.commitsAppended(current, page, GitHostRepository.COMMITS_PAGE_SIZE)
                    } else {
                        RepoBrowser.commitsLoaded(current, page, GitHostRepository.COMMITS_PAGE_SIZE)
                    },
                )
            } catch (e: java.io.IOException) {
                if (commitsGenerations[name] == generation &&
                    state.browsers[name]?.branch == requestedBranch
                ) {
                    state = state.copy(repoError = getApplication<Application>().friendlyError(e))
                }
            }
        }
    }

    private fun updateBrowser(browser: RepoBrowserState) {
        state = state.copy(browsers = state.browsers + (browser.repoName to browser))
    }

    /** Tree entries for [repoName] on [branch] at [path]. */
    suspend fun tree(repoName: String, branch: String, path: String): List<TreeEntry> =
        repo.tree(repoName, branch, path)

    /** File at [path] in [repoName] on [branch]. */
    suspend fun file(repoName: String, branch: String, path: String): GitFile =
        repo.file(repoName, branch, path)

    /** Finds a repo by display name. */
    fun repoByName(name: String): GitRepo? = state.repos.firstOrNull { it.name == name }

    // ---- Push socket ----

    /** Registers on first need, then connects the push socket, reconnecting with backoff. */
    fun connectPush() {
        if (pushJob?.isActive == true) return
        pushJob = viewModelScope.launch {
            while (true) {
                var socket: DevSocketTransport? = null
                try {
                    ensureRegistered()
                    socket = transportFactory(GitHostRepository.DEV_WS_URL, pairing.token())
                    transport = socket
                    reconnectAttempt = 0
                    state = state.copy(connected = true, paired = true, awaitingApproval = false)
                    socket.messages.collect { message -> onServerMessage(message, socket) }
                } catch (e: java.io.IOException) {
                    Log.status(TAG, "dev push connect failed (attempt $reconnectAttempt): ${e.message}", e)
                    state = state.copy(
                        awaitingApproval = (e as? WebSocketHandshakeException)?.statusCode == HTTP_FORBIDDEN,
                    )
                } finally {
                    runCatching { socket?.close() }
                    if (transport === socket) transport = null
                    state = state.copy(connected = false)
                }
                delay(DevProtocol.backoffMs(reconnectAttempt++))
            }
        }
    }

    override fun onCleared() {
        pushJob?.cancel()
        downloadJobs.values.forEach { it.cancel() }
        downloadJobs.clear()
        super.onCleared()
    }

    /**
     * Registers this device once and persists the server-issued credentials.
     * A legacy locally generated code is stored without a token, so "no token"
     * covers both first launch and that migration: register fresh either way.
     */
    private suspend fun ensureRegistered() {
        if (!pairing.token().isNullOrBlank()) {
            if (state.pairingCode.isBlank()) {
                state = state.copy(pairingCode = pairing.pairingCode() ?: "")
            }
            return
        }
        val registration = deviceRegistrar(deviceName())
        pairing.saveRegistration(registration.deviceId, registration.pushToken, registration.pairingCode)
        state = state.copy(pairingCode = registration.pairingCode, paired = false)
    }

    /** The user-visible device name sent to `/dev/register`. */
    private fun deviceName(): String {
        val model = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
            .joinToString(" ").trim()
        return model.ifBlank { "Android device" }.take(MAX_DEVICE_NAME)
    }

    private suspend fun onServerMessage(message: DevMessage, socket: DevSocketTransport) {
        when (message) {
            DevMessage.Ping -> socket.send("{\"type\":\"pong\"}")
            DevMessage.ListApps -> socket.send(DevProtocol.listAppsReply(installedApps()))
            is DevMessage.Install -> onPushInstall(
                PendingInstall(message.pkg, message.versionCode, message.apkUrl, message.sha256, message.sizeBytes),
            )
            is DevMessage.Unknown -> Unit
        }
    }

    private fun installedApps(): List<InstalledAppInfo> {
        val context = getApplication<Application>()
        return context.packageManager.getInstalledPackages(0)
            .filter { it.packageName.startsWith("com.vayunmathur.") }
            .map { InstalledAppInfo(it.packageName, it.longVersionCode) }
    }

    // ---- Pushed installs ----

    private fun onPushInstall(install: PendingInstall) {
        if (!VALID_PACKAGE_NAME.matches(install.pkg)) {
            Log.error(TAG, "Refusing push with invalid package name: ${install.pkg}")
            return
        }
        state = state.copy(pending = state.pending.filterNot { it.pkg == install.pkg } + install)
        InstallNotifications.showPending(getApplication(), install)
        downloadAndVerify(install)
    }

    private fun downloadAndVerify(install: PendingInstall) {
        downloadJobs.remove(install.pkg)?.cancel()
        downloadJobs[install.pkg] = viewModelScope.launch {
            updatePending(DevProtocol.transition(install, InstallPhase.DOWNLOADING, 0f))
            try {
                val bytes = withContext(Dispatchers.IO) {
                    val (status, data) = apkFetcher(install.apkUrl)
                    if (status !in 200..299) error("Download failed: HTTP $status")
                    data
                }
                val verifying = currentPending(install.pkg) ?: install
                updatePending(DevProtocol.transition(verifying, InstallPhase.VERIFYING, 1f))
                if (!DevProtocol.verifySha256(bytes, install.sha256)) {
                    error("APK hash mismatch")
                }
                withContext(Dispatchers.IO) {
                    val cacheDir = getApplication<Application>().cacheDir
                    val target = stagedApkFile(cacheDir, install.pkg)
                        ?: error("Invalid package name")
                    val tmp = File(cacheDir, "push-${install.pkg}.apk.tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(target)) {
                        target.writeBytes(bytes)
                        tmp.delete()
                    }
                }
                val ready = DevProtocol.transition(currentPending(install.pkg) ?: install, InstallPhase.READY, 1f)
                updatePending(ready.copy())
                InstallNotifications.showReady(getApplication(), ready)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                state = state.copy(pending = state.pending.map { item ->
                    if (item.pkg == install.pkg) item.copy(phase = InstallPhase.FAILED, error = e.toStateError()) else item
                })
            }
        }
    }

    /** User-confirmed install: opens the PackageInstaller session for a ready push. */
    fun installPending(pkg: String) {
        val pending = currentPending(pkg) ?: return
        if (pending.phase != InstallPhase.READY) return
        val file = stagedApkFile(getApplication<Application>().cacheDir, pkg) ?: return
        if (!file.exists()) return
        updatePending(DevProtocol.transition(pending, InstallPhase.INSTALLING, 1f))
        runCatching { commitInstall(pkg, file) }.onFailure {
            state = state.copy(pending = state.pending.map { item ->
                if (item.pkg == pkg) item.copy(phase = InstallPhase.READY, error = getApplication<Application>().friendlyError(it)) else item
            })
        }
    }

    private fun stagedApkFile(cacheDir: File, pkg: String): File? {
        if (!VALID_PACKAGE_NAME.matches(pkg)) return null
        val candidate = File(cacheDir, "push-$pkg.apk")
        val canonicalCache = cacheDir.canonicalFile
        val canonicalTarget = candidate.canonicalFile
        return if (canonicalTarget.parentFile == canonicalCache) candidate else null
    }

    private fun commitInstall(pkg: String, file: File) {
        val context = getApplication<Application>()
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(file.length())
            setAppPackageName(pkg)
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            session.openWrite(file.name, 0, file.length()).use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallStatusReceiver::class.java).setAction(InstallStatusReceiver.ACTION)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pendingIntent.intentSender)
        } catch (e: Throwable) {
            runCatching { session.abandon() }
            throw e
        } finally {
            session.close()
        }
    }

    private fun currentPending(pkg: String): PendingInstall? = state.pending.firstOrNull { it.pkg == pkg }

    private fun updatePending(install: PendingInstall) {
        state = state.copy(pending = state.pending.map { if (it.pkg == install.pkg) install else it })
    }

    /** SHA-256 helper kept for the download path's diagnostics. */
    internal fun shaOf(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Whether the system will show an install prompt for this app. */
    fun canInstall(): Boolean = getApplication<Application>().packageManager.canRequestPackageInstalls()

    private companion object {
        const val TAG = "MaDevViewModel"
        const val HTTP_FORBIDDEN = 403
        const val MAX_DEVICE_NAME = 120
        val VALID_PACKAGE_NAME = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
    }
}
