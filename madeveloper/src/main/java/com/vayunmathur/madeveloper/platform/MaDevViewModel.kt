package com.vayunmathur.madeveloper.platform

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.WebSocketHandshakeException
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.madeveloper.data.DevRegistrar
import com.vayunmathur.madeveloper.data.DevSocketTransport
import com.vayunmathur.madeveloper.data.FileLastGoodStore
import com.vayunmathur.madeveloper.data.GitHostRepository
import com.vayunmathur.madeveloper.data.LastGoodResult
import com.vayunmathur.madeveloper.data.WebSocketDevTransport
import com.vayunmathur.madeveloper.domain.CatalogApp
import com.vayunmathur.madeveloper.domain.DevMessage
import com.vayunmathur.madeveloper.domain.DevProtocol
import com.vayunmathur.madeveloper.domain.DevRegistration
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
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
class MaDevViewModel(
    app: Application,
) : AndroidViewModel(app) {
    // Test seams (internal, production defaults): the host repository, how
    // the push socket is opened, and how a pushed APK's bytes are fetched.
    // They exist so the state machine below can run off-device; the app
    // itself always takes the defaults.
    internal var repo: GitHostRepository =
        GitHostRepository(
            lastGood = FileLastGoodStore(File(app.filesDir, "git_host_last_good")),
        )

    /** Fetch time of the newest live data shown, for labelling kept/stale data. */
    private var lastLiveFetchMillis: Long? = null
    internal var transportFactory: suspend (String, String?) -> DevSocketTransport =
        { url, token -> WebSocketDevTransport.connect(url, token) }
    internal var deviceRegistrar: suspend (String) -> DevRegistration =
        { deviceName -> DevRegistrar().register(deviceName) }
    internal var apkFetcher: suspend (String) -> Pair<Int, ByteArray> =
        { url -> NetworkClient.performRequestBytes(url) }

    private val pairing = PairingStore(app)
    private var transport: DevSocketTransport? = null
    private var pushJob: Job? = null
    private val downloadJobs = mutableMapOf<String, Job>()
    private var reconnectAttempt = 0

    /** Newest commits-request generation per repo; see [loadCommits]. */
    private var commitsGenerations: Map<String, Int> = emptyMap()
    private var homeFetchGeneration = 0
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
                val cached = runSuspendCatching { repo.cachedHome() }.getOrNull()
                if (cached != null) {
                    state =
                        state.copy(
                            repos = cached.repos.ifEmpty { state.repos },
                            tests = cached.tests ?: state.tests,
                            issues = cached.issues.ifEmpty { state.issues },
                            prs = cached.prs.ifEmpty { state.prs },
                        )
                    _hasLoaded.value = true
                }
                fetchHome(progressive = true)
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
                fetchHome(progressive = false)
            } finally {
                _hasLoaded.value = true
            }
        }
    }

    private suspend fun fetchHome(progressive: Boolean) {
        // Each fetch settles independently: one failing endpoint must not
        // blank the others, and a failure with last-good (disk, or data
        // already on screen) serves that instead of emptying the app.
        val generation = ++homeFetchGeneration
        val preFetch =
            HomeDataPresence(
                hasRepos = state.repos.isNotEmpty(),
                hasTests = state.tests != null,
                hasIssues = state.issues.isNotEmpty(),
                hasPrs = state.prs.isNotEmpty(),
            )
        val batch =
            fetchHomeBatch(repo) { result, apply ->
                if (!progressive || homeFetchGeneration != generation) return@fetchHomeBatch
                if (!result.stale) {
                    result.fetchedAtMillis?.let { fetchedAt ->
                        lastLiveFetchMillis = maxOf(lastLiveFetchMillis ?: Long.MIN_VALUE, fetchedAt)
                    }
                }
                state = apply(state)
                _hasLoaded.value = true
            }
        if (homeFetchGeneration != generation) return
        val (nextState, nextLiveMillis) =
            reduceHomeFetch(
                state = state,
                preFetch = preFetch,
                batch = batch,
                lastLiveFetchMillis = lastLiveFetchMillis,
                app = getApplication(),
            )
        lastLiveFetchMillis = nextLiveMillis
        state = nextState
    }

    /** Loads the read-only build catalog. */
    fun loadCatalog(force: Boolean = false) {
        if (!force && state.catalog.isNotEmpty()) return
        state = state.copy(loading = true, error = null)
        viewModelScope.launch {
            runSuspendCatching { repo.catalogResult() }
                .onSuccess { result ->
                    if (!result.stale) result.fetchedAtMillis?.let { lastLiveFetchMillis = it }
                    state =
                        state.copy(
                            loading = false,
                            catalog = result.value,
                            stale = if (result.stale) true else state.stale,
                            staleAtMillis = if (result.stale) result.fetchedAtMillis else state.staleAtMillis,
                        )
                }.onFailure { e ->
                    Log.status(TAG, "Catalog load failed: ${e.message}", e)
                    state =
                        if (state.catalog.isEmpty()) {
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
        state = state.copy(repoError = null)
        viewModelScope.launch {
            try {
                val detail = repo.repo(name)
                state =
                    state.copy(
                        repoDetails = state.repoDetails + (name to detail),
                        browsers = state.browsers + (name to RepoBrowser.open(detail)),
                        repoError = null,
                    )
            } catch (e: IOException) {
                Log.status(TAG, "Repo load failed for $name: ${e.message}", e)
                state = state.copy(repoError = getApplication<Application>().friendlyError(e))
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "Repo parse failed for $name: ${e.message}", e)
                state = state.copy(repoError = getApplication<Application>().friendlyError(e))
            }
        }
    }

    /** The browser state for [name], if its detail has loaded. */
    fun browser(name: String): RepoBrowserState? = state.browsers[name]

    /** Switches [name] to [branch]; resets tree path and commits, then reloads. */
    fun selectBranch(
        name: String,
        branch: String,
    ) {
        val current = state.browsers[name] ?: return
        val next = RepoBrowser.selectBranch(current, branch)
        state = state.copy(browsers = state.browsers + (next.repoName to next))
        loadCommits(name, loadMore = false)
    }

    /** Navigates the tree browser for [name] to [path]. */
    fun navigateTree(
        name: String,
        path: String,
    ) {
        val current = state.browsers[name] ?: return
        val next = RepoBrowser.navigateTo(current, path)
        state = state.copy(browsers = state.browsers + (next.repoName to next))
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
    fun loadCommits(
        name: String,
        loadMore: Boolean,
    ) {
        val browser = state.browsers[name] ?: return
        if (loadMore && browser.commitsExhausted) return
        val requestedBranch = browser.branch
        val generation = (commitsGenerations[name] ?: 0) + 1
        commitsGenerations = commitsGenerations + (name to generation)
        viewModelScope.launch {
            try {
                val page =
                    repo.commits(
                        name,
                        requestedBranch,
                        GitHostRepository.COMMITS_PAGE_SIZE,
                        if (loadMore) browser.nextCommitCursor else null,
                    )
                val current = state.browsers[name] ?: return@launch
                if (commitsGenerations[name] != generation || current.branch != requestedBranch) {
                    return@launch
                }
                val updated =
                    if (loadMore) {
                        RepoBrowser.commitsAppended(current, page, GitHostRepository.COMMITS_PAGE_SIZE)
                    } else {
                        RepoBrowser.commitsLoaded(current, page, GitHostRepository.COMMITS_PAGE_SIZE)
                    }
                state = state.copy(browsers = state.browsers + (updated.repoName to updated), repoError = null)
            } catch (e: IOException) {
                reportCommitError(name, generation, requestedBranch, e)
            } catch (e: IllegalArgumentException) {
                reportCommitError(name, generation, requestedBranch, e)
            }
        }
    }

    private fun reportCommitError(
        name: String,
        generation: Int,
        requestedBranch: String,
        error: Exception,
    ) {
        Log.status(TAG, "Commits load failed for $name/$requestedBranch: ${error.message}", error)
        if (commitsGenerations[name] == generation &&
            state.browsers[name]?.branch == requestedBranch
        ) {
            state = state.copy(repoError = getApplication<Application>().friendlyError(error))
        }
    }

    /** Tree entries for [repoName] on [branch] at [path]. */
    suspend fun tree(
        repoName: String,
        branch: String,
        path: String,
    ): List<TreeEntry> = repo.tree(repoName, branch, path)

    /** File at [path] in [repoName] on [branch]. */
    suspend fun file(
        repoName: String,
        branch: String,
        path: String,
    ): GitFile = repo.file(repoName, branch, path)

    /** Finds a repo by display name. */
    fun repoByName(name: String): GitRepo? = state.repos.firstOrNull { it.name == name }

    // ---- Push socket ----

    /** Registers on first need, then connects the push socket, reconnecting with backoff. */
    fun connectPush() {
        if (pushJob?.isActive == true) return
        pushJob =
            viewModelScope.launch {
                while (true) {
                    var socket: DevSocketTransport? = null
                    try {
                        ensureRegistered()
                        socket = transportFactory(GitHostRepository.DEV_WS_URL, pairing.token())
                        transport = socket
                        reconnectAttempt = 0
                        state = state.copy(connected = true, paired = true, awaitingApproval = false)
                        socket.messages.collect { message -> onServerMessage(message, socket) }
                    } catch (e: IOException) {
                        Log.status(TAG, "dev push connect failed (attempt $reconnectAttempt): ${e.message}", e)
                        state =
                            state.copy(
                                awaitingApproval = (e as? WebSocketHandshakeException)?.statusCode == HTTP_FORBIDDEN,
                            )
                    } finally {
                        withContext(NonCancellable) {
                            try {
                                socket?.close()
                            } catch (e: IOException) {
                                Log.status(TAG, "Error closing dev push socket", e)
                            }
                        }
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
        val registration = deviceRegistrar(buildDeviceName())
        pairing.saveRegistration(registration.deviceId, registration.pushToken, registration.pairingCode)
        state = state.copy(pairingCode = registration.pairingCode, paired = false)
    }

    private suspend fun onServerMessage(
        message: DevMessage,
        socket: DevSocketTransport,
    ) {
        when (message) {
            DevMessage.Ping -> socket.send("{\"type\":\"pong\"}")
            DevMessage.ListApps -> {
                val apps = withContext(Dispatchers.IO) { queryInstalledApps(getApplication()) }
                socket.send(DevProtocol.listAppsReply(apps))
            }
            is DevMessage.Install ->
                onPushInstall(
                    PendingInstall(
                        message.pkg,
                        message.versionCode,
                        message.apkUrl,
                        message.sha256,
                        message.sizeBytes,
                    ),
                )
            is DevMessage.Unknown -> Unit
        }
    }

    // ---- Pushed installs ----

    private fun onPushInstall(install: PendingInstall) {
        if (!VALID_PACKAGE_NAME.matches(install.pkg)) {
            Log.error(TAG, "Refusing push with invalid package name: ${install.pkg}")
            return
        }
        if (!install.apkUrl.startsWith("https://")) {
            Log.error(TAG, "Refusing push with non-HTTPS URL for ${install.pkg}")
            return
        }
        state = state.copy(pending = state.pending.filterNot { it.pkg == install.pkg } + install)
        InstallNotifications.showPending(getApplication(), install)
        downloadAndVerify(install)
    }

    private fun downloadAndVerify(install: PendingInstall) {
        downloadJobs.remove(install.pkg)?.cancel()
        lateinit var job: Job
        job =
            viewModelScope.launch {
                updatePending(DevProtocol.transition(install, InstallPhase.DOWNLOADING, 0f))
                try {
                    val bytes =
                        withContext(Dispatchers.IO) {
                            val (status, data) = apkFetcher(install.apkUrl)
                            if (status !in HTTP_OK_MIN..HTTP_OK_MAX) error("Download failed: HTTP $status")
                            data
                        }
                    val verifying = state.pending.firstOrNull { it.pkg == install.pkg } ?: install
                    updatePending(DevProtocol.transition(verifying, InstallPhase.VERIFYING, 1f))
                    val verified =
                        withContext(Dispatchers.Default) {
                            DevProtocol.verifySha256(bytes, install.sha256)
                        }
                    if (!verified) error("APK hash mismatch")
                    withContext(Dispatchers.IO) {
                        writeStagedApk(getApplication<Application>().cacheDir, install.pkg, bytes)
                    }
                    val current = state.pending.firstOrNull { it.pkg == install.pkg } ?: install
                    val ready = DevProtocol.transition(current, InstallPhase.READY, 1f)
                    updatePending(ready)
                    InstallNotifications.showReady(getApplication(), ready)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    failPendingInstall(install.pkg, e)
                } catch (e: IllegalStateException) {
                    failPendingInstall(install.pkg, e)
                } catch (e: SecurityException) {
                    failPendingInstall(install.pkg, e)
                } finally {
                    if (downloadJobs[install.pkg] === job) downloadJobs.remove(install.pkg)
                }
            }
        downloadJobs[install.pkg] = job
    }

    private fun failPendingInstall(
        pkg: String,
        error: Exception,
    ) {
        Log.error(TAG, "Pushed install preparation failed for $pkg", error)
        val message = error.toStateError(getApplication())
        state =
            state.copy(
                pending =
                    state.pending.map { item ->
                        if (item.pkg == pkg) item.copy(phase = InstallPhase.FAILED, error = message) else item
                    },
            )
    }

    /** User-confirmed install: opens the PackageInstaller session for a ready push. */
    fun installPending(pkg: String) {
        val pending = state.pending.firstOrNull { it.pkg == pkg } ?: return
        if (pending.phase != InstallPhase.READY) return
        updatePending(DevProtocol.transition(pending, InstallPhase.INSTALLING, 1f))
        viewModelScope.launch {
            val app = getApplication<Application>()
            try {
                withContext(Dispatchers.IO) {
                    val file =
                        stagedApkFile(app.cacheDir, pkg)
                            ?: error("Invalid package name")
                    if (!file.exists()) error("Staged APK is no longer available")
                    commitInstallSession(app, pkg, file)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                recoverInstallFailure(pkg, e)
            } catch (e: SecurityException) {
                recoverInstallFailure(pkg, e)
            } catch (e: IllegalStateException) {
                recoverInstallFailure(pkg, e)
            } catch (e: IllegalArgumentException) {
                recoverInstallFailure(pkg, e)
            }
        }
    }

    private fun recoverInstallFailure(
        pkg: String,
        error: Exception,
    ) {
        Log.error(TAG, "Failed to commit install session for $pkg", error)
        val message = error.toStateError(getApplication())
        state =
            state.copy(
                pending =
                    state.pending.map { item ->
                        if (item.pkg == pkg) item.copy(phase = InstallPhase.READY, error = message) else item
                    },
            )
        AppMessages.show(message)
    }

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
        const val HTTP_OK_MIN = 200
        const val HTTP_OK_MAX = 299
    }
}

private const val MAX_DEVICE_NAME = 120
private val VALID_PACKAGE_NAME = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

private data class HomeDataPresence(
    val hasRepos: Boolean,
    val hasTests: Boolean,
    val hasIssues: Boolean,
    val hasPrs: Boolean,
)

private data class HomeFetchBatch(
    val repos: Result<LastGoodResult<List<GitRepo>>>,
    val tests: Result<LastGoodResult<TestsStatus>>,
    val issues: Result<LastGoodResult<List<GitIssue>>>,
    val prs: Result<LastGoodResult<List<GitPr>>>,
)

private suspend fun <T> runSuspendCatching(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Result.failure(e)
    } catch (e: IllegalArgumentException) {
        Result.failure(e)
    }

private suspend fun fetchHomeBatch(
    repo: GitHostRepository,
    onSettled: (LastGoodResult<*>, (MaDevUiState) -> MaDevUiState) -> Unit,
): HomeFetchBatch =
    coroutineScope {
        val repos =
            async {
                runSuspendCatching { repo.reposResult() }.also { res ->
                    res.getOrNull()?.let { r -> onSettled(r) { it.copy(repos = r.value) } }
                }
            }
        val tests =
            async {
                runSuspendCatching { repo.testsResult() }.also { res ->
                    res.getOrNull()?.let { r -> onSettled(r) { it.copy(tests = r.value) } }
                }
            }
        val issues =
            async {
                runSuspendCatching { repo.issuesResult() }.also { res ->
                    res.getOrNull()?.let { r -> onSettled(r) { it.copy(issues = r.value) } }
                }
            }
        val prs =
            async {
                runSuspendCatching { repo.prsResult() }.also { res ->
                    res.getOrNull()?.let { r -> onSettled(r) { it.copy(prs = r.value) } }
                }
            }
        HomeFetchBatch(repos.await(), tests.await(), issues.await(), prs.await())
    }

private fun reduceHomeFetch(
    state: MaDevUiState,
    preFetch: HomeDataPresence,
    batch: HomeFetchBatch,
    lastLiveFetchMillis: Long?,
    app: Application,
): Pair<MaDevUiState, Long?> {
    val payloadResults = listOf(batch.repos, batch.tests, batch.issues, batch.prs).mapNotNull { it.getOrNull() }
    val anyStale = payloadResults.any { it.stale } || hasRetainedPreviousData(preFetch, batch)
    val staleAt =
        payloadResults.filter { it.stale }.mapNotNull { it.fetchedAtMillis }.maxOrNull()
            ?: if (anyStale) lastLiveFetchMillis else null
    val updatedLiveMillis =
        payloadResults
            .filter { !it.stale }
            .mapNotNull { it.fetchedAtMillis }
            .maxOrNull()
            ?: lastLiveFetchMillis
    val nextState =
        state.copy(
            loading = false,
            repos = batch.repos.getOrNull()?.value ?: state.repos,
            tests = batch.tests.getOrNull()?.value ?: state.tests,
            issues = batch.issues.getOrNull()?.value ?: state.issues,
            prs = batch.prs.getOrNull()?.value ?: state.prs,
            stale = anyStale,
            staleAtMillis = if (anyStale) staleAt else null,
            error = resolveHomeError(preFetch.hasRepos, batch.repos, app),
        )
    return nextState to updatedLiveMillis
}

private fun hasRetainedPreviousData(
    preFetch: HomeDataPresence,
    batch: HomeFetchBatch,
): Boolean =
    listOf(
        batch.repos.isFailure to preFetch.hasRepos,
        batch.tests.isFailure to preFetch.hasTests,
        batch.issues.isFailure to preFetch.hasIssues,
        batch.prs.isFailure to preFetch.hasPrs,
    ).any { (failed, hadData) -> failed && hadData }

private fun resolveHomeError(
    hadRepos: Boolean,
    reposResult: Result<LastGoodResult<List<GitRepo>>>,
    app: Application,
): String? {
    if (!reposResult.isFailure || hadRepos) return null
    val failure = reposResult.exceptionOrNull()
    return app.friendlyError(failure as? IOException ?: IOException(failure?.message))
}

/**
 * Maps a failed pushed install to the text stored in [PendingInstall.error].
 *
 * Known authored conditions ("Download failed: HTTP <status>", "APK hash mismatch")
 * are kept verbatim; every other throwable is mapped through [friendlyError].
 */
private fun Throwable.toStateError(app: Application): String =
    (this as? IllegalStateException)?.message?.takeIf { it.isNotBlank() }
        ?: app.friendlyError(this)

/** The user-visible device name sent to `/dev/register`. */
private fun buildDeviceName(): String {
    val model =
        listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
            .joinToString(" ")
            .trim()
    return model.ifBlank { "Android device" }.take(MAX_DEVICE_NAME)
}

private fun queryInstalledApps(context: Application): List<InstalledAppInfo> =
    context.packageManager
        .getInstalledPackages(0)
        .filter { it.packageName.startsWith("com.vayunmathur.") }
        .map { InstalledAppInfo(it.packageName, it.longVersionCode) }

private fun stagedApkFile(
    cacheDir: File,
    pkg: String,
): File? {
    if (!VALID_PACKAGE_NAME.matches(pkg)) return null
    val candidate = File(cacheDir, "push-$pkg.apk")
    val canonicalCache = cacheDir.canonicalFile
    val canonicalTarget = candidate.canonicalFile
    return if (canonicalTarget.parentFile == canonicalCache) candidate else null
}

private fun writeStagedApk(
    cacheDir: File,
    pkg: String,
    bytes: ByteArray,
) {
    val target = stagedApkFile(cacheDir, pkg) ?: error("Invalid package name")
    val tmp = File(cacheDir, "push-$pkg.apk.tmp")
    tmp.writeBytes(bytes)
    if (!tmp.renameTo(target)) {
        target.writeBytes(bytes)
        tmp.delete()
    }
}

private fun commitInstallSession(
    context: Application,
    pkg: String,
    file: File,
) {
    val installer = context.packageManager.packageInstaller
    val params =
        PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(file.length())
            setAppPackageName(pkg)
        }
    val sessionId = installer.createSession(params)
    val session = installer.openSession(sessionId)
    var committed = false
    try {
        session.openWrite(file.name, 0, file.length()).use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
            session.fsync(out)
        }
        val intent = Intent(context, InstallStatusReceiver::class.java).setAction(InstallStatusReceiver.ACTION)
        // PackageInstaller.Session.commit requires FLAG_MUTABLE so the system can attach
        // EXTRA_STATUS / EXTRA_INTENT; safe here because the intent is explicit to our
        // non-exported InstallStatusReceiver.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        val pendingIntent = PendingIntent.getBroadcast(context, sessionId, intent, flags)
        session.commit(pendingIntent.intentSender)
        committed = true
    } finally {
        if (!committed) {
            try {
                session.abandon()
            } catch (e: SecurityException) {
                Log.status("MaDevInstall", "Could not abandon install session $sessionId", e)
            }
        }
        session.close()
    }
}
