package com.vayunmathur.appstore.data.play

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.appstore.data.AppProvider
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.searchCandidate
import com.vayunmathur.appstore.domain.SearchRanking
import com.vayunmathur.appstore.platform.FormFactor
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.authDataStore by preferencesDataStore(
    name = "play_auth",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)
private val PLAY_AUTH_JSON_KEY = stringPreferencesKey("play_auth_json")
private val PLAY_AUTH_DISPENSED_AT_KEY = longPreferencesKey("play_auth_dispensed_at")

/**
 * How long a dispensed anonymous account is trusted before it is replaced.
 */
private const val PLAY_AUTH_MAX_AGE_MS = 12L * 60 * 60 * 1000

/** Authentication state for the anonymous Play session. */
sealed interface PlayAuthState {
    /** Play authentication has not started yet. */
    data object Idle : PlayAuthState

    /** Play authentication is currently in progress. */
    data object Authenticating : PlayAuthState

    /** Play authentication succeeded with the acquired auth data. */
    data class Authenticated(
        val authData: PlayAuthData,
    ) : PlayAuthState

    /** Play authentication failed with a user-visible message. */
    data class Error(
        val message: String,
    ) : PlayAuthState
}

/**
 * Coordinates anonymous Play sessions, persistence, age-based cycling, retry-once-on-failure,
 * and TV-compatibility filtering behind a single entry point.
 */
open class PlayRepository(
    private val context: Context,
    private val anonAuthRepo: AnonymousAuthRepository = AnonymousAuthRepository.shared,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val useSharedSession: Boolean = anonAuthRepo === AnonymousAuthRepository.shared
    private val httpClient = PlayHttpClient()
    private val authClient = PlayAuthClient(httpClient)
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    private val isTv: Boolean by lazy { FormFactor.isTv(context) }

    private fun List<UnifiedApp>.filterTv(): List<UnifiedApp> = AppProvider.filterTvCompatible(isTv, this)

    private fun UnifiedApp.filterTv(): UnifiedApp? = AppProvider.filterTvCompatible(isTv, listOf(this)).firstOrNull()

    private val _authState = MutableStateFlow<PlayAuthState>(PlayAuthState.Idle)
    val authState: StateFlow<PlayAuthState> = _authState.asStateFlow()

    @Volatile
    internal var cachedAuthData: PlayAuthData? = null

    /** When [cachedAuthData] was dispensed, for age-based cycling. */
    @Volatile
    internal var dispensedAt: Long = 0L

    private val authMutex = Mutex()

    /** Reloads a persisted account if it is young enough and still accepted by Play. */
    suspend fun restore() {
        authMutex.withLock {
            if (adoptFreshSessionLocked() != null) return@withLock
            try {
                val prefs = context.authDataStore.data.first()
                val jsonStr = prefs[PLAY_AUTH_JSON_KEY]?.takeIf { it.isNotBlank() } ?: return@withLock
                val storedAt = prefs[PLAY_AUTH_DISPENSED_AT_KEY] ?: 0L
                if (nowMillis() - storedAt > PLAY_AUTH_MAX_AGE_MS) {
                    invalidate()
                    return@withLock
                }
                val authData =
                    runCatching {
                        json.decodeFromString(PlayAuthData.serializer(), jsonStr)
                    }.getOrNull() ?: return@withLock
                if (isValid(authData)) {
                    cacheSessionLocked(authData, storedAt)
                } else {
                    invalidate()
                }
            } catch (expected: IOException) {
                Log.status(TAG, "restore auth failed", expected)
            } catch (expected: IllegalStateException) {
                Log.status(TAG, "restore auth failed", expected)
            }
        }
    }

    /**
     * Runs a Play call with whatever account is already cached, cycling it once if it fails.
     * Returns null when no account is cached or both attempts fail.
     */
    suspend fun <T> withApi(block: suspend (PlayStoreApi) -> T): T? {
        val cached = cachedAuthData ?: return null
        try {
            return block(PlayStoreApi(cached, httpClient)).also { clearPlayError() }
        } catch (e: CancellationException) {
            throw e
        } catch (expected: IOException) {
            Log.status(TAG, "Play call failed; cycling anonymous account", expected)
        } catch (expected: IllegalStateException) {
            Log.status(TAG, "Play call failed; cycling anonymous account", expected)
        } catch (expected: PlayException) {
            Log.status(TAG, "Play call failed (${expected.message}); cycling anonymous account", expected)
        }

        invalidateIfSame(cached)
        val fresh = ensureAuth().getOrNull() ?: return null
        return try {
            block(PlayStoreApi(fresh, httpClient)).also { clearPlayError() }
        } catch (e: CancellationException) {
            throw e
        } catch (expected: IOException) {
            Log.status(TAG, "Play call failed again after cycling", expected)
            null
        } catch (expected: IllegalStateException) {
            Log.status(TAG, "Play call failed again after cycling", expected)
            null
        } catch (expected: PlayException) {
            Log.status(TAG, "Play call failed again after cycling", expected)
            _authState.value = PlayAuthState.Error(playFailureMessage(expected))
            null
        }
    }

    /** Like [withApi], but dispenses an account first if none is cached. */
    suspend fun <T> withFreshApi(block: suspend (PlayStoreApi) -> T): T? {
        val cached = cachedAuthData
        val fresh = cached != null && nowMillis() - dispensedAt <= PLAY_AUTH_MAX_AGE_MS
        if (!fresh && ensureAuth().isFailure) return null
        return withApi(block)
    }

    /** Ensures a fresh anonymous [PlayAuthData] session is cached and persisted. */
    suspend fun ensureAuth(): Result<PlayAuthData> =
        authMutex.withLock {
            adoptFreshSessionLocked()?.let { return@withLock Result.success(it) }
            if (cachedAuthData != null) {
                invalidate()
            }

            _authState.value = PlayAuthState.Authenticating

            val deviceProps = DeviceInfoProvider.auroraProfile(context)
            val result =
                try {
                    anonAuthRepo.ensureAuthData(deviceProps)
                } catch (e: CancellationException) {
                    _authState.value = PlayAuthState.Idle
                    throw e
                } catch (expected: IOException) {
                    Result.failure(expected)
                } catch (expected: PlayException) {
                    Result.failure(expected)
                }
            val authData =
                result.getOrElse { err ->
                    _authState.value = PlayAuthState.Error(anonAuthRepo.errorMessage(err))
                    return@withLock Result.failure(err)
                }

            cacheSessionLocked(authData, nowMillis())
            persist(authData)
            Result.success(authData)
        }

    // --- Convenience wrappers -----------------------------------------------------

    /** Searches Play with multi-page expansion and broad first-token fallback. */
    suspend fun search(query: String): List<UnifiedApp> {
        val answered: (List<UnifiedApp>) -> Boolean = { results ->
            results.any { SearchRanking.score(it.searchCandidate(), query) != null }
        }
        val direct = withFreshApi { it.search(query, SEARCH_MAX_PAGES, answered) }.orEmpty()
        val tokens = SearchRanking.tokenize(query)
        if (tokens.size < 2 || answered(direct)) return direct.filterTv()
        val broader = withApi { it.search(tokens.first(), SEARCH_MAX_PAGES, answered) }.orEmpty()
        return (direct + broader).distinctBy { it.packageName }.filterTv()
    }

    /** Fetches details for one package using an existing session if present. */
    open suspend fun details(packageName: String): UnifiedApp? = withApi { it.getDetails(packageName) }?.filterTv()

    /** Fetches details for a batch of packages, dispensing a session if needed. */
    suspend fun details(packageNames: List<String>): List<UnifiedApp> =
        withFreshApi { it.getDetails(packageNames) }.orEmpty().filterTv()

    /** Like [details], but returns null when the Play lookup itself could not be answered. */
    suspend fun detailsOrNull(packageNames: List<String>): List<UnifiedApp>? {
        if (packageNames.isEmpty()) return emptyList()
        return withFreshApi { it.getDetails(packageNames) }?.filterTv()
    }

    /** Fetches the top free apps chart from Play. */
    suspend fun topChart(): List<UnifiedApp> = withFreshApi { it.topChart() }.orEmpty().filterTv()

    /** Fetches editorial home clusters from Play. */
    suspend fun homeClusters(): List<PlayCluster> =
        withFreshApi { it.homeClusters() }
            .orEmpty()
            .mapNotNull { cluster ->
                val apps = AppProvider.filterTvCompatible(isTv, cluster.apps)
                if (apps.isEmpty()) null else cluster.copy(apps = apps)
            }

    /** Purchases and fetches delivery files for an install; throws on failure. */
    open suspend fun purchase(
        packageName: String,
        versionCode: Long,
        offerType: Int,
        certHash: String?,
    ): List<PlayFile> {
        val authData = ensureAuth().getOrThrow()
        return PlayStoreApi(authData, httpClient)
            .purchase(packageName, versionCode, offerType, certHash)
    }

    // --- Internals ----------------------------------------------------------------

    private fun adoptFreshSessionLocked(): PlayAuthData? {
        val now = nowMillis()
        cachedAuthData?.let { cached ->
            if (now - dispensedAt <= PLAY_AUTH_MAX_AGE_MS) return cached
        }
        if (useSharedSession) {
            val shared = synchronized(sharedSessionLock) { sharedSession }
            if (shared != null && now - shared.second <= PLAY_AUTH_MAX_AGE_MS) {
                cachedAuthData = shared.first
                dispensedAt = shared.second
                _authState.value = PlayAuthState.Authenticated(shared.first)
                return shared.first
            }
        }
        return null
    }

    private fun cacheSessionLocked(
        authData: PlayAuthData,
        atMs: Long,
    ) {
        cachedAuthData = authData
        dispensedAt = atMs
        _authState.value = PlayAuthState.Authenticated(authData)
        if (useSharedSession) {
            synchronized(sharedSessionLock) {
                sharedSession = authData to atMs
            }
        }
    }

    private suspend fun isValid(authData: PlayAuthData): Boolean =
        withContext(Dispatchers.IO) {
            authClient.isValid(authData)
        }

    private suspend fun invalidateIfSame(expected: PlayAuthData) {
        authMutex.withLock {
            if (cachedAuthData === expected) {
                invalidate()
            }
        }
    }

    private suspend fun invalidate() {
        val previous = cachedAuthData
        cachedAuthData = null
        dispensedAt = 0L
        _authState.value = PlayAuthState.Idle
        if (useSharedSession && previous != null) {
            synchronized(sharedSessionLock) {
                if (sharedSession?.first === previous) sharedSession = null
            }
        }
        try {
            context.authDataStore.edit { prefs ->
                prefs.remove(PLAY_AUTH_JSON_KEY)
                prefs.remove(PLAY_AUTH_DISPENSED_AT_KEY)
            }
        } catch (expected: IOException) {
            Log.status(TAG, "invalidate auth failed", expected)
        }
    }

    private suspend fun persist(authData: PlayAuthData) {
        try {
            val jsonStr = json.encodeToString(PlayAuthData.serializer(), authData)
            context.authDataStore.edit { prefs ->
                prefs[PLAY_AUTH_JSON_KEY] = jsonStr
                prefs[PLAY_AUTH_DISPENSED_AT_KEY] = dispensedAt
            }
        } catch (expected: IOException) {
            Log.status(TAG, "persist auth failed", expected)
        }
    }

    private fun clearPlayError() {
        if (_authState.value is PlayAuthState.Error) {
            val cached = cachedAuthData
            _authState.value =
                if (cached != null) {
                    PlayAuthState.Authenticated(cached)
                } else {
                    PlayAuthState.Idle
                }
        }
    }

    /** Formats a user-facing reason for a Play FDFE failure. */
    internal fun failureMessage(e: PlayException): String = playFailureMessage(e)

    private fun playFailureMessage(e: PlayException): String =
        when (e.code) {
            TOO_MANY_REQUESTS -> "too many requests — try again shortly"
            SERVICE_UNAVAILABLE -> "temporarily unavailable — try again shortly"
            else -> e.message ?: "request failed"
        }

    private companion object {
        const val TAG = "PlayRepository"
        const val TOO_MANY_REQUESTS = 429
        const val SERVICE_UNAVAILABLE = 503
        const val SEARCH_MAX_PAGES = 3
        val sharedSessionLock = Any()
        var sharedSession: Pair<PlayAuthData, Long>? = null
    }
}
