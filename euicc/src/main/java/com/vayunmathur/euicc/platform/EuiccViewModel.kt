package com.vayunmathur.euicc.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.euicc.EuiccNative
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.data.EuiccInfo
import com.vayunmathur.euicc.data.EuiccSnapshot
import com.vayunmathur.euicc.data.EuiccSnapshotCache
import com.vayunmathur.euicc.data.Notification
import com.vayunmathur.euicc.data.Profile
import com.vayunmathur.euicc.service.DownloadService
import com.vayunmathur.euicc.telephony.EuiccChannelManager
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Aggregate UI state for the LPA screen. */
data class EuiccScreenState(
    val loading: Boolean = true,
    val error: String? = null,
    /** Transient success/info notice (e.g. after a download). */
    val message: String? = null,
    val eid: String? = null,
    val info: EuiccInfo? = null,
    val profiles: List<Profile> = emptyList(),
    val notifications: List<Notification> = emptyList(),
)

/** Native download outcome (`{success, message, iccid}`). */
@kotlinx.serialization.Serializable
private data class DownloadResult(
    val success: Boolean = false,
    val message: String = "",
    val iccid: String = "",
)

/** Native authenticate-session outcome (see `EuiccNative.nativeAuthenticate`). */
@kotlinx.serialization.Serializable
private data class AuthSession(
    val error: String? = null,
    val transactionId: String? = null,
    val carrier: String? = null,
    val profileName: String? = null,
    val iccid: String? = null,
    val ccRequired: Boolean = false,
)

/**
 * Nickname seeded at install from the carrier preview: profile name first,
 * carrier second, pending carrier as the fallback outside the preview states.
 * Must be read from the pre-install [state] — once the flow moves to
 * [DownloadState.Installing] the preview fields are gone.
 */
internal fun installNickname(state: DownloadState, pendingCarrier: String?): String =
    when (state) {
        is DownloadState.Confirm ->
            state.profileName?.ifBlank { null } ?: state.carrier
        is DownloadState.AwaitingConfirmationCode -> state.carrier
        else -> pendingCarrier
    }.orEmpty()

private const val TAG = "EuiccViewModel"
private const val KEY_ACTIVE_ACTIVATION_CODE = "active_activation_code"
private const val KEY_TERMINAL_PHASE = "download_terminal_phase"
private const val KEY_TERMINAL_CARRIER = "download_terminal_carrier"
private const val KEY_TERMINAL_MESSAGE = "download_terminal_message"
private const val PHASE_COMPLETE = "complete"
private const val PHASE_FAILED = "failed"

/** Switch focus to the confirmation-code screen after a `8.2.7` refusal. */
private fun isConfirmationCodeRefusal(message: String?): Boolean =
    message != null && (
        "Confirmation Code is refused" in message ||
            "maximum number of retries for the Confirmation Code" in message ||
            "Confirmation Code is missing" in message
        )

/**
 * Drives the LPA screens: mirrors eUICC profiles and notifications into [state] and runs the
 * split-phase SM-DP+ download (authenticate, confirm, install) tracked separately in [download].
 */
class EuiccViewModel internal constructor(
    app: Application,
    private val savedStateHandle: SavedStateHandle?,
    private val liveLoader: (suspend () -> EuiccSnapshot)?,
) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, null, null)

    constructor(app: Application, savedStateHandle: SavedStateHandle?) : this(app, savedStateHandle, null)

    private val channelManager = EuiccChannelManager(app)
    private val json = Json { ignoreUnknownKeys = true }

    var state by mutableStateOf(EuiccScreenState())
        private set

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * True once either the cached eUICC snapshot hydrates (stale-while-revalidate)
     * or the initial live eUICC profile query settles (even when empty or
     * unavailable), so first launch holds on [com.vayunmathur.euicc.Route.Loading]
     * instead of flashing an empty state while repeat launches resolve immediately.
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    /**
     * The activation flow's own state, kept separate from [state] because the two have
     * different lifetimes: [state] mirrors the eUICC and is replaced on every reload,
     * while a download survives across those reloads until the user leaves the screen.
     */
    var download by mutableStateOf(restoreDownloadState(savedStateHandle))
        private set

    /**
     * Authenticated-but-unfinished SM-DP+ session (opaque transaction handle
     * from `nativeAuthenticate`), plus the inputs that produced it. Kept so
     * Confirm → finish, confirmation-code resume, and cancel can all address
     * the same server session.
     */
    private var pendingTransaction: String? = null

    /** Activation code the current [download] state belongs to (set at start). */
    private var activeActivationCode: String? = savedStateHandle?.get(KEY_ACTIVE_ACTIVATION_CODE)
    private var pendingActivation: String? = null
    private var pendingImei: String? = null
    private var pendingConfirmationCode: String? = null

    /** Carrier preview from AuthenticateClient, for Complete after install. */
    private var pendingCarrier: String? = null

    /** Monotonic token so a cancelled/superseded authenticate cannot resurrect itself. */
    private var downloadGeneration: Long = 0L

    /** Latest reload job so overlapping reloads do not clobber newer state. */
    private var reloadJob: Job? = null

    init {
        // SM-DP+ servers authenticate TLS under the GSMA CI PKI as well as public
        // CAs, so downloads need the ESIM bundle (system roots + GSMA CI root).
        // Both entry activities create this ViewModel before any download runs.
        NetworkClient.init(app, TrustBundle.ESIM)
        startInitialLoad()
    }

    /**
     * Runs the download for [activationCode] in split phases, mirroring the
     * lpac-jni `downloadProfile` state split:
     * authenticate → [DownloadState.Confirm] → optional
     * [DownloadState.AwaitingConfirmationCode] → [DownloadState.Installing]
     * (with progress) → [DownloadState.Complete]/[DownloadState.Failed].
     *
     * Nothing is written to the eUICC's profile store before the user confirms;
     * cancelling from Confirm (or a confirm timeout) frees the server session
     * via `nativeCancelDownload` instead of orphaning it.
     *
     * @param imei device IMEI for ctxParams1 (user-editable, optional).
     * @param confirmationCode already-known confirmation code, or null.
     */
    fun startDownload(activationCode: String, imei: String? = null, confirmationCode: String? = null) {
        // Explicit start/retry: terminal states re-enter even for the same
        // code (Failed's Try again), a live preview for the same code is
        // kept, one for another code is cancelled first, and a busy state
        // is never raced.
        when (download) {
            is DownloadState.Preparing, is DownloadState.Installing -> return
            is DownloadState.Confirm, is DownloadState.AwaitingConfirmationCode -> {
                if (activeActivationCode?.trim() == activationCode.trim()) return
                cancelDownload()
            }
            else -> Unit
        }
        beginDownload(activationCode, imei, confirmationCode)
    }

    /**
     * Route-entry start: like [startDownload], except a terminal state for
     * this same code resumes instead of re-downloading — recreating the
     * download screen (rotation, process restore) must show the result it
     * already reached, while a state left by a different code must never be
     * presented as this code's. See [downloadStartDecision].
     */
    fun enterDownload(activationCode: String, imei: String? = null, confirmationCode: String? = null) {
        when (downloadStartDecision(download, activeActivationCode, activationCode)) {
            DownloadStartDecision.RESUME, DownloadStartDecision.BLOCKED -> return
            DownloadStartDecision.RESTART_AFTER_CANCEL -> cancelDownload()
            DownloadStartDecision.START -> Unit
        }
        beginDownload(activationCode, imei, confirmationCode)
    }

    /** Authenticates [activationCode] and lands on its preview/code state. */
    private fun beginDownload(activationCode: String, imei: String?, confirmationCode: String?) {
        val gen = ++downloadGeneration
        val trimmedCode = activationCode.trim()
        activeActivationCode = trimmedCode
        savedStateHandle?.set(KEY_ACTIVE_ACTIVATION_CODE, trimmedCode)
        // A fresh authenticate starts a new server session: inputs submitted
        // to a previous session — above all its confirmation code — must not
        // carry over. Terminal states retain them (leaving Complete/Failed by
        // Back, rather than Done/Cancel, never calls cancel/clear), and
        // confirmDownload would otherwise pass the stale code as an explicit
        // code, ahead of the one this session was authenticated with.
        pendingTransaction = null
        pendingConfirmationCode = null
        pendingCarrier = null
        updateDownloadState(DownloadState.Preparing)
        viewModelScope.launch {
            val session = withContext(Dispatchers.IO) {
                runCatchingNonCancellable {
                    channelManager.withIsdrChannel {
                        EuiccNative.nativeAuthenticate(
                            activationCode,
                            confirmationCode.orEmpty(),
                            tacHex = "",
                            imei = imei.orEmpty(),
                        )
                    }
                }
            }
            val auth = session.fold(
                onSuccess = { raw ->
                    runCatching { json.decodeFromString<AuthSession>(raw) }
                        .onFailure { Log.error(TAG, "failed to parse authenticate session", it) }
                        .getOrNull()
                },
                onFailure = {
                    Log.error(TAG, "download authenticate failed: ${it.message}", it)
                    null
                },
            )
            if (gen != downloadGeneration) {
                auth?.transactionId?.let(::cancelSupersededSession)
                return@launch
            }
            if (auth == null || auth.transactionId == null) {
                val message = auth?.error
                Log.error(TAG, "download failed: ${message.ifNullOrBlank()}")
                updateDownloadState(DownloadState.Failed(message?.ifBlank { null }))
                reload()
                return@launch
            }
            // Stash the handle for confirm / finish / cancel.
            pendingTransaction = auth.transactionId
            pendingActivation = activationCode
            pendingImei = imei
            pendingCarrier = auth.carrier
            val nextState = if (auth.ccRequired && confirmationCode.isNullOrEmpty()) {
                DownloadState.AwaitingConfirmationCode(auth.carrier)
            } else {
                DownloadState.Confirm(auth.carrier, auth.profileName)
            }
            updateDownloadState(nextState)
        }
    }

    private fun cancelSupersededSession(staleTx: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatchingNonCancellable {
                channelManager.withIsdrChannel {
                    EuiccNative.nativeCancelDownload(staleTx, 0)
                }
            }.onFailure { Log.error(TAG, "failed to cancel superseded download session", it) }
        }
    }

    /** The user accepted the carrier preview: run PrepareDownload → BPP → install. */
    fun confirmDownload(confirmationCode: String? = null) {
        val transactionId = pendingTransaction ?: return
        val code = confirmationCode ?: pendingConfirmationCode
        if (download !is DownloadState.Confirm && download !is DownloadState.AwaitingConfirmationCode) return
        // Capture the preview nickname before leaving the Confirm state:
        // reading `download` after the Installing transition always yields
        // the Installing branch and loses the profile name.
        val nickname = installNickname(download, pendingCarrier)
        updateDownloadState(DownloadState.Installing(0f))
        viewModelScope.launch {
            val callback = object : EuiccNative.DownloadProgressCallback {
                override fun onProgress(done: Int, total: Int): Boolean {
                    // Progress 0.5 → 0.95 across the segment stream; the
                    // authenticate half already accounts for the first 0.5.
                    val fraction = if (total <= 0) 0f else (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    download = DownloadState.Installing(0.5f + 0.45f * fraction)
                    return true
                }
            }
            // Foreground guard for the eUICC write: keeps process importance up
            // (and the CPU awake) until the install settles either way.
            // The nickname seeds from the carrier preview (profile name first,
            // carrier second); native applies it via SetNickname while the
            // channel is still open.
            val app = getApplication<Application>()
            DownloadService.start(app)
            val outcome = try {
                withContext(Dispatchers.IO) {
                    runCatchingNonCancellable {
                        channelManager.withIsdrChannel {
                            EuiccNative.nativeFinishDownload(transactionId, code.orEmpty(), nickname, callback)
                        }
                    }
                }
            } finally {
                DownloadService.stop(app)
            }
            pendingTransaction = null
            val finalState = outcome.fold(
                onSuccess = { raw ->
                    val result = runCatching { json.decodeFromString<DownloadResult>(raw) }
                        .onFailure { Log.error(TAG, "failed to parse download result", it) }
                        .getOrNull()
                    when {
                        result == null -> {
                            // Error strings only — no activation data or crypto material.
                            Log.error(TAG, "download failed: unreadable native result")
                            DownloadState.Failed(null)
                        }
                        result.success -> DownloadState.Complete(pendingCarrier)
                        isConfirmationCodeRefusal(result.message) -> {
                            // A wrong code is retryable without re-authenticating
                            // only when the session survives; ours is consumed,
                            // so re-authenticate and land back on the code screen.
                            Log.error(TAG, "download failed: ${result.message}")
                            relaunchForConfirmationCode(result.message)
                        }
                        else -> {
                            Log.error(TAG, "download failed: ${result.message.ifBlank { "<empty>" }}")
                            DownloadState.Failed(result.message.ifBlank { null })
                        }
                    }
                },
                onFailure = {
                    Log.error(TAG, "download failed: ${it.message}", it)
                    DownloadState.Failed(it.message)
                },
            )
            updateDownloadState(finalState)
            // The eUICC changed either way: a success installed a profile, and a failure may
            // still have left a notification behind.
            reload()
        }
    }

    /** The user submitted a confirmation code: resume the install with it. */
    fun submitConfirmationCode(code: String) {
        pendingConfirmationCode = code
        confirmDownload(code)
    }

    /**
     * Cancels an in-flight download: frees the server session (when one is
     * authenticated but unfinished) and returns to idle. Safe to call from any
     * state; a no-op without a pending transaction.
     */
    fun cancelDownload(reason: Int = 0) {
        downloadGeneration++
        val transactionId = pendingTransaction
        pendingTransaction = null
        activeActivationCode = null
        pendingConfirmationCode = null
        savedStateHandle?.set(KEY_ACTIVE_ACTIVATION_CODE, null)
        if (transactionId != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatchingNonCancellable {
                    channelManager.withIsdrChannel {
                        EuiccNative.nativeCancelDownload(transactionId, reason)
                    }
                }.onFailure { Log.error(TAG, "failed to cancel download session", it) }
            }
        }
        updateDownloadState(DownloadState.Idle)
    }

    /** Clears the activation flow, so leaving and re-entering it starts clean. */
    fun clearDownload() {
        downloadGeneration++
        // Leaving mid-authentication orphans the server session unless freed.
        if (pendingTransaction != null) cancelDownload()
        activeActivationCode = null
        savedStateHandle?.set(KEY_ACTIVE_ACTIVATION_CODE, null)
        pendingActivation = null
        pendingImei = null
        pendingConfirmationCode = null
        pendingCarrier = null
        updateDownloadState(DownloadState.Idle)
    }

    /**
     * Re-authenticates after a confirmation-code refusal and lands back on the
     * code screen with the server's wording. The refused session is consumed,
     * so a fresh AuthenticateClient round trip is required before retrying —
     * retrying finish on the dead handle would only report "session expired".
     */
    private suspend fun relaunchForConfirmationCode(serverMessage: String): DownloadState {
        val activation = pendingActivation
        pendingTransaction = null
        if (activation == null) return DownloadState.Failed(serverMessage)
        val raw = withContext(Dispatchers.IO) {
            runCatchingNonCancellable {
                channelManager.withIsdrChannel {
                    EuiccNative.nativeAuthenticate(
                        activation,
                        confirmationCode = "",
                        tacHex = "",
                        imei = pendingImei.orEmpty(),
                    )
                }
            }.onFailure { Log.error(TAG, "confirmation-code re-authentication failed", it) }
                .getOrNull()
        }
        val auth = raw?.let {
            runCatching { json.decodeFromString<AuthSession>(it) }
                .onFailure { err -> Log.error(TAG, "failed to parse re-auth session", err) }
                .getOrNull()
        }
        if (auth?.transactionId == null) {
            return DownloadState.Failed(auth?.error ?: serverMessage)
        }
        pendingTransaction = auth.transactionId
        pendingConfirmationCode = null
        pendingCarrier = auth.carrier ?: pendingCarrier
        return DownloadState.AwaitingConfirmationCode(pendingCarrier, error = true)
    }

    private fun updateDownloadState(next: DownloadState) {
        download = next
        val handle = savedStateHandle ?: return
        when (next) {
            is DownloadState.Complete -> {
                handle[KEY_TERMINAL_PHASE] = PHASE_COMPLETE
                handle[KEY_TERMINAL_CARRIER] = next.carrier
                handle[KEY_TERMINAL_MESSAGE] = null
            }
            is DownloadState.Failed -> {
                handle[KEY_TERMINAL_PHASE] = PHASE_FAILED
                handle[KEY_TERMINAL_CARRIER] = null
                handle[KEY_TERMINAL_MESSAGE] = next.message
            }
            else -> {
                handle[KEY_TERMINAL_PHASE] = null
                handle[KEY_TERMINAL_CARRIER] = null
                handle[KEY_TERMINAL_MESSAGE] = null
            }
        }
    }

    private fun String?.ifNullOrBlank(): String = if (this.isNullOrBlank()) "<empty>" else this

    /**
     * Hydrates the last-known cached eUICC snapshot off-main to exit `Route.Loading`
     * immediately on repeat launches, then refreshes live from the eUICC hardware
     * in the background. First launch with no cache waits for the live query.
     */
    private fun startInitialLoad() {
        val carryMessage = state.message
        state = state.copy(loading = true, error = null)
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            var cancelled = false
            try {
                val app = getApplication<Application>()
                val cached = withContext(Dispatchers.IO) { EuiccSnapshotCache.read(app) }
                if (cached != null) {
                    state = state.copy(
                        loading = true,
                        error = null,
                        message = carryMessage,
                        eid = cached.eid,
                        info = cached.info,
                        profiles = cached.profiles,
                        notifications = cached.notifications,
                    )
                    _hasLoaded.value = true
                }
                applyLiveReload(carryMessage)
            } catch (ce: CancellationException) {
                cancelled = true
                throw ce
            } finally {
                if (!cancelled) _hasLoaded.value = true
            }
        }
    }

    /** Reads EID, eUICC info, profiles, and notifications in one channel session. */
    fun reload() {
        val carryMessage = state.message
        state = state.copy(loading = true, error = null)
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            var cancelled = false
            try {
                applyLiveReload(carryMessage)
            } catch (ce: CancellationException) {
                cancelled = true
                throw ce
            } finally {
                if (!cancelled) _hasLoaded.value = true
            }
        }
    }

    private suspend fun applyLiveReload(carryMessage: String?) {
        val app = getApplication<Application>()
        val outcome = withContext(Dispatchers.IO) {
            runCatchingNonCancellable {
                val snapshot = liveLoader?.invoke() ?: readLiveSnapshot()
                EuiccSnapshotCache.write(app, snapshot)
                snapshot
            }
        }
        state = outcome.fold(
            onSuccess = { snapshot ->
                EuiccScreenState(
                    loading = false,
                    message = carryMessage,
                    eid = snapshot.eid,
                    info = snapshot.info,
                    profiles = snapshot.profiles,
                    notifications = snapshot.notifications,
                )
            },
            onFailure = {
                Log.error(TAG, "eUICC reload failed: ${it.message}", it)
                state.copy(
                    loading = false,
                    error = it.message ?: app.getString(R.string.euicc_unavailable),
                )
            },
        )
    }

    private suspend fun readLiveSnapshot(): EuiccSnapshot =
        channelManager.withIsdrChannel {
            EuiccSnapshot(
                eid = EuiccNative.nativeGetEid(),
                info = EuiccNative.nativeGetEuiccInfo()?.let { json.decodeFromString<EuiccInfo>(it) },
                profiles = EuiccNative.nativeGetProfiles()
                    ?.let { json.decodeFromString<List<Profile>>(it) } ?: emptyList(),
                notifications = EuiccNative.nativeListNotifications()
                    ?.let { json.decodeFromString<List<Notification>>(it) } ?: emptyList(),
            )
        }

    fun enable(iccid: String) = action { EuiccNative.nativeEnableProfile(iccid) }
    fun disable(iccid: String) = action { EuiccNative.nativeDisableProfile(iccid) }
    fun delete(iccid: String) = action { EuiccNative.nativeDeleteProfile(iccid) }
    fun rename(iccid: String, nickname: String) = action { EuiccNative.nativeSetNickname(iccid, nickname) }
    fun removeNotification(seq: Int) = action(
        onSuccessMessage = getApplication<Application>().getString(R.string.notification_removed),
    ) { EuiccNative.nativeRemoveNotification(seq) }

    /** Runs a single ES10 mutation in its own channel session, then reloads. */
    private fun action(onSuccessMessage: String? = null, op: () -> Int) {
        state = state.copy(loading = true, error = null)
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatchingNonCancellable { channelManager.withIsdrChannel { op() } }
            }
            val app = getApplication<Application>()
            val error = outcome.fold(
                onSuccess = { code ->
                    if (code == 0) {
                        null
                    } else {
                        Log.error(TAG, "ES10 operation returned error code $code")
                        app.getString(R.string.operation_failed_code, code)
                    }
                },
                onFailure = {
                    Log.error(TAG, "ES10 operation failed: ${it.message}", it)
                    it.message ?: app.getString(R.string.operation_failed)
                },
            )
            if (error == null) {
                onSuccessMessage?.let { AppMessages.show(it) }
                reload()
            } else {
                state = state.copy(loading = false, error = error)
            }
        }
    }
}

private inline fun <T> runCatchingNonCancellable(block: () -> T): Result<T> =
    runCatching(block).onFailure { if (it is CancellationException) throw it }

private fun restoreDownloadState(savedStateHandle: SavedStateHandle?): DownloadState =
    when (savedStateHandle?.get<String>(KEY_TERMINAL_PHASE)) {
        PHASE_COMPLETE -> DownloadState.Complete(savedStateHandle[KEY_TERMINAL_CARRIER])
        PHASE_FAILED -> DownloadState.Failed(savedStateHandle[KEY_TERMINAL_MESSAGE])
        else -> DownloadState.Idle
    }
