package com.vayunmathur.appstore.data.play

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.RetryAfter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.Locale
import java.util.Properties
import kotlin.random.Random

/**
 * Anonymous Play authentication via the Aurora dispenser over `:library:network`'s [NetworkClient].
 *
 * Two things govern whether this works at all:
 *
 * First the User-Agent: auroraoss.com is behind Cloudflare and only admits Aurora Store's own,
 * so [DISPENSER_USER_AGENT] must identify as Aurora. Anything else gets a 403 challenge page
 * before the API is ever reached.
 *
 * Second, the accounts are shared and the service throttles, which shows up as a 429 or a 5xx
 * that clears by itself shortly after. Concurrent callers coalesce onto a single in-flight
 * dispense call, retries stay conservative and honor `Retry-After`, and repeated 429/5xx
 * failures enter a shared exponential cooldown window so callers fail fast instead of
 * hammering the dispenser.
 */
open class AnonymousAuthRepository(
    /** Injectable wall clock so cooldown and `Retry-After` tests run deterministically. */
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    /** Injectable backoff sleeper so retry tests run without real sleeping. */
    private val delayMillis: suspend (Long) -> Unit = { delay(it) },
    /** Injectable jitter source for deterministic retry backoff in tests. */
    private val jitterMillis: (Long) -> Long = { max -> Random.nextLong(max.coerceAtLeast(1L)) },
    /**
     * Builds the Play session from dispensed credentials (the Google checkin + device config
     * upload + best-effort ToC). Injectable so tests can stub checkin deterministically;
     * production uses [PlayAuthClient].
     */
    private val authBuilder: suspend (
        email: String,
        token: String,
        deviceProps: Properties,
    ) -> PlayAuthData = { email, token, props ->
        PlayAuthClient(PlayHttpClient()).build(
            email = email,
            token = token,
            isAnonymous = true,
            properties = props,
            locale = Locale.getDefault(),
        )
    },
) {
    /** Holds dispenser URLs, retry/cooldown policy, and shared process-wide instance. */
    companion object {
        private const val TAG = "AnonAuthRepo"
        const val DEFAULT_DISPENSER_URL = "https://auroraoss.com/api/auth"
        val FALLBACK_DISPENSERS =
            listOf(
                "https://auroraoss.com/api/auth",
            )

        /**
         * Process-wide default dispenser client shared across ViewModels, background workers,
         * and receivers so concurrent callers coalesce and share the same 429/5xx cooldown.
         */
        val shared: AnonymousAuthRepository = AnonymousAuthRepository()

        /**
         * User-Agent sent to the dispenser in Aurora's `applicationId-versionName-versionCode`
         * form so Cloudflare allows the request through to the API.
         */
        private const val AURORA_APPLICATION_ID = "com.aurora.store"
        private const val AURORA_VERSION_NAME = "4.8.4"
        private const val AURORA_VERSION_CODE = 76
        const val DISPENSER_USER_AGENT =
            "$AURORA_APPLICATION_ID-$AURORA_VERSION_NAME-$AURORA_VERSION_CODE"

        private val json = Json { ignoreUnknownKeys = true }

        /** Attempts per dispenser before entering cooldown or moving on. */
        private const val MAX_ATTEMPTS = 3

        /** First backoff step for general transient failures; doubles each attempt. */
        private const val BASE_BACKOFF_MS = 1_000L

        /** Higher initial backoff when the dispenser explicitly rate-limits (HTTP 429). */
        private const val RATE_LIMIT_BACKOFF_MS = 2_500L

        /** Clean bounds for parsed `Retry-After` delays (RFC 9110 §10.2.3). */
        internal const val MIN_RETRY_AFTER_MS = 2_000L
        internal const val MAX_RETRY_AFTER_MS = 120_000L

        /** Stop retrying within a single call when the server asks for longer than this. */
        internal const val EARLY_STOP_RETRY_AFTER_MS = 10_000L

        /** Shared cooldown schedule on consecutive 429/5xx failures: 15s -> 30s -> 60s -> 120s. */
        internal const val INITIAL_COOLDOWN_MS = 15_000L
        internal const val MAX_COOLDOWN_MS = 120_000L
        private const val MAX_COOLDOWN_SHIFT = 3

        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val READ_TIMEOUT_MS = 15_000L
        private const val HTTP_OK_MIN = 200
        private const val HTTP_OK_MAX = 299
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_RATE_LIMITED = 429
        private const val HTTP_UNAVAILABLE = 503
        private const val HTTP_SERVER_ERROR_MIN = 500

        private fun isTransient(error: Throwable): Boolean =
            when (error) {
                is AuthError.RateLimited, is AuthError.VpnRequired, is AuthError.Maintenance -> true
                is AuthError.Network -> true
                is AuthError.Unknown -> error.code >= HTTP_SERVER_ERROR_MIN
                else -> false
            }

        private fun shouldTriggerCooldown(error: Throwable?): Boolean =
            when (error) {
                is AuthError.RateLimited, is AuthError.Maintenance -> true
                is AuthError.Unknown -> error.code >= HTTP_SERVER_ERROR_MIN
                else -> false
            }

        /** Formats a user-facing reason for a dispenser authentication failure. */
        fun errorMessage(error: Throwable): String =
            when (error) {
                is AuthError.RateLimited -> "Play dispenser is rate limiting – try again shortly"
                is AuthError.VpnRequired -> "Play dispenser refused this network – try again, or disable VPN"
                is AuthError.BadRequest -> "Bad request to dispenser"
                is AuthError.NotFound -> "Dispenser unreachable"
                is AuthError.Maintenance -> "Dispenser maintenance, try later"
                is AuthError.Unknown -> "Dispenser error ${error.code}"
                is AuthError.Network ->
                    if (error.message.isNullOrBlank()) "Network error" else "Network error: ${error.message}"
                else -> error.message ?: "Auth failed"
            }
    }

    private val stateMutex = Mutex()
    private var inFlight: CompletableDeferred<Result<PlayAuthData>>? = null
    private var cooldownUntilMs: Long = 0L
    private var consecutiveCooldownFailures: Int = 0
    private var lastCooldownError: Throwable? = null

    /** Resets single-flight and cooldown state; for unit tests only. */
    internal suspend fun resetForTest() {
        stateMutex.withLock {
            inFlight = null
            cooldownUntilMs = 0L
            consecutiveCooldownFailures = 0
            lastCooldownError = null
        }
    }

    private data class FetchOutcome(
        val result: Result<AuthResponse>,
        val retryAfterMs: Long? = null,
    )

    private data class DispenseOutcome(
        val result: Result<PlayAuthData>,
        val retryAfterMs: Long? = null,
    )

    /** An anonymous-auth dispenser response carrying the account email and token. */
    @Serializable
    data class AuthResponse(
        val email: String,
        @SerialName("authToken") val auth: String,
    )

    /** Failure modes returned by anonymous Play authentication dispensers. */
    sealed class AuthError : Exception() {
        /** Authentication failed because the dispenser rate-limited the request. */
        object RateLimited : AuthError()

        /** Authentication failed because the dispenser rejected the request. */
        object BadRequest : AuthError()

        /** Authentication requires routing through a VPN endpoint. */
        object VpnRequired : AuthError()

        /** Authentication failed because the dispenser endpoint was not found. */
        object NotFound : AuthError()

        /** Authentication is unavailable while the dispenser is under maintenance. */
        object Maintenance : AuthError()

        /** Authentication failed with an unexpected status code and response body. */
        data class Unknown(
            val code: Int,
            val body: String?,
        ) : AuthError()

        /** Authentication failed because the dispenser could not be reached. */
        data class Network(
            override val message: String?,
        ) : AuthError()
    }

    /**
     * Fetches raw anonymous credentials from [dispenserUrl] over [NetworkClient.execute].
     */
    suspend fun fetchAnonCredentials(
        deviceProps: Properties,
        dispenserUrl: String = DEFAULT_DISPENSER_URL,
    ): Result<AuthResponse> = fetchAnonCredentialsWithMetadata(deviceProps, dispenserUrl).result

    private suspend fun fetchAnonCredentialsWithMetadata(
        deviceProps: Properties,
        dispenserUrl: String,
    ): FetchOutcome =
        withContext(Dispatchers.IO) {
            try {
                val propsJson = propertiesToJson(deviceProps)
                val bodyBytes = propsJson.toByteArray(Charsets.UTF_8)
                val response =
                    NetworkClient.execute(
                        url = dispenserUrl,
                        method = "POST",
                        headers =
                            mapOf(
                                "User-Agent" to DISPENSER_USER_AGENT,
                                "Content-Type" to "application/json",
                            ),
                        body = bodyBytes,
                        followRedirects = false,
                        connectTimeoutMs = CONNECT_TIMEOUT_MS,
                        readTimeoutMs = READ_TIMEOUT_MS,
                    )
                val code = response.status
                val responseBody = response.text

                if (code !in HTTP_OK_MIN..HTTP_OK_MAX) {
                    val retryAfterMs =
                        if (code == HTTP_RATE_LIMITED || code == HTTP_UNAVAILABLE) {
                            parseRetryAfterMs(response.header("Retry-After"))
                        } else {
                            null
                        }
                    return@withContext FetchOutcome(
                        result = Result.failure(mapError(code, responseBody)),
                        retryAfterMs = retryAfterMs,
                    )
                }

                try {
                    val auth = json.decodeFromString(AuthResponse.serializer(), responseBody)
                    FetchOutcome(Result.success(auth))
                } catch (expected: IllegalArgumentException) {
                    Log.status(TAG, "Parse auth failed: ${expected.message}")
                    FetchOutcome(Result.failure(AuthError.Unknown(code, responseBody)))
                }
            } catch (expected: IOException) {
                FetchOutcome(Result.failure(AuthError.Network(expected.message)))
            }
        }

    /**
     * Parses a `Retry-After` header (numeric seconds or HTTP-date per RFC 9110 §10.2.3) and
     * clamps non-zero server delays cleanly to [MIN_RETRY_AFTER_MS]..[MAX_RETRY_AFTER_MS].
     */
    internal fun parseRetryAfterMs(header: String?): Long? {
        val raw = RetryAfter.parseMs(header, nowMillis())
        if (raw <= 0L) return null
        return raw.coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
    }

    /**
     * Builds a checked-in [PlayAuthData] session from dispenser credentials.
     */
    suspend fun buildAuthData(
        email: String,
        token: String,
        deviceProps: Properties,
    ): Result<PlayAuthData> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(authBuilder(email, token, deviceProps))
            } catch (expected: IllegalStateException) {
                Log.status(TAG, "buildAuthData failed: ${expected.message}", expected)
                Result.failure(expected)
            } catch (expected: IllegalArgumentException) {
                Log.status(TAG, "buildAuthData failed: ${expected.message}", expected)
                Result.failure(expected)
            }
        }

    private sealed interface FlightSlot {
        data class Cooldown(
            val error: Throwable,
        ) : FlightSlot

        data class Join(
            val deferred: CompletableDeferred<Result<PlayAuthData>>,
        ) : FlightSlot

        data class Lead(
            val deferred: CompletableDeferred<Result<PlayAuthData>>,
        ) : FlightSlot
    }

    private suspend fun acquireFlightSlot(): FlightSlot =
        stateMutex.withLock {
            inFlight?.let { return@withLock FlightSlot.Join(it) }
            val now = nowMillis()
            if (now < cooldownUntilMs) {
                val error = lastCooldownError ?: AuthError.RateLimited
                Log.status(TAG, "Dispenser in cooldown for ${cooldownUntilMs - now}ms; failing fast ($error)")
                return@withLock FlightSlot.Cooldown(error)
            }
            val created = CompletableDeferred<Result<PlayAuthData>>()
            inFlight = created
            FlightSlot.Lead(created)
        }

    /**
     * Dispenses a fresh anonymous account, coalescing concurrent callers onto one in-flight call,
     * honoring `Retry-After` and shared 429/5xx cooldown windows.
     */
    open suspend fun ensureAuthData(
        deviceProps: Properties,
        dispenserUrls: List<String> = FALLBACK_DISPENSERS,
    ): Result<PlayAuthData> {
        while (true) {
            currentCoroutineContext().ensureActive()
            when (val slot = acquireFlightSlot()) {
                is FlightSlot.Cooldown -> return Result.failure(slot.error)
                is FlightSlot.Join -> {
                    val joined = awaitJoinedSlot(slot.deferred)
                    if (joined != null) return joined
                }
                is FlightSlot.Lead -> return runLeaderDispense(slot.deferred, deviceProps, dispenserUrls)
            }
        }
    }

    private suspend fun awaitJoinedSlot(deferred: CompletableDeferred<Result<PlayAuthData>>): Result<PlayAuthData>? =
        try {
            deferred.await()
        } catch (_: CancellationException) {
            // Re-throw if this waiter itself was cancelled; otherwise the leader was cancelled
            // so return null and loop to start or join a fresh attempt.
            currentCoroutineContext().ensureActive()
            null
        }

    private suspend fun runLeaderDispense(
        deferred: CompletableDeferred<Result<PlayAuthData>>,
        deviceProps: Properties,
        dispenserUrls: List<String>,
    ): Result<PlayAuthData> {
        var settled = false
        try {
            val outcome = executeDispense(deviceProps, dispenserUrls)
            stateMutex.withLock {
                if (inFlight === deferred) inFlight = null
                if (outcome.result.isSuccess) {
                    clearCooldownLocked()
                } else {
                    recordFailureLocked(outcome.result.exceptionOrNull(), outcome.retryAfterMs)
                }
            }
            settled = true
            deferred.complete(outcome.result)
            return outcome.result
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                stateMutex.withLock {
                    if (inFlight === deferred) inFlight = null
                }
            }
            deferred.cancel(e)
            throw e
        } finally {
            if (!settled && !deferred.isCompleted) {
                withContext(NonCancellable) {
                    stateMutex.withLock {
                        if (inFlight === deferred) inFlight = null
                    }
                }
                deferred.complete(Result.failure(IOException("Dispenser request aborted")))
            }
        }
    }

    private suspend fun executeDispense(
        deviceProps: Properties,
        dispenserUrls: List<String>,
    ): DispenseOutcome =
        withContext(Dispatchers.IO) {
            var lastError: Throwable? = null
            var lastRetryAfterMs: Long? = null

            for (url in dispenserUrls) {
                val urlOutcome = dispenseFromUrl(url, deviceProps)
                if (urlOutcome.result.isSuccess) return@withContext urlOutcome
                urlOutcome.result.exceptionOrNull()?.let { lastError = it }
                urlOutcome.retryAfterMs?.let { lastRetryAfterMs = it }
            }
            DispenseOutcome(
                result = Result.failure(lastError ?: IOException("All dispensers failed")),
                retryAfterMs = lastRetryAfterMs,
            )
        }

    private suspend fun dispenseFromUrl(
        url: String,
        deviceProps: Properties,
    ): DispenseOutcome {
        var lastError: Throwable? = null
        var lastRetryAfterMs: Long? = null

        for (attempt in 0 until MAX_ATTEMPTS) {
            currentCoroutineContext().ensureActive()

            val fetched = fetchAnonCredentialsWithMetadata(deviceProps, url)
            fetched.retryAfterMs?.let { lastRetryAfterMs = it }
            val cred = fetched.result.getOrNull()
            if (cred != null) {
                val authResult = buildAuthData(cred.email, cred.auth, deviceProps)
                if (authResult.isSuccess) return DispenseOutcome(authResult)
                lastError = authResult.exceptionOrNull()
            } else {
                val error = fetched.result.exceptionOrNull()
                lastError = error
                if (shouldStopUrlRetries(url, error, fetched.retryAfterMs)) break
            }

            if (attempt < MAX_ATTEMPTS - 1) {
                val wait = computeRetryDelayMs(attempt, lastError, fetched.retryAfterMs)
                Log.status(
                    TAG,
                    "Dispenser $url attempt ${attempt + 1} failed ($lastError), retrying in ${wait}ms",
                )
                delayMillis(wait)
            }
        }
        return DispenseOutcome(
            result = Result.failure(lastError ?: IOException("Dispenser $url failed")),
            retryAfterMs = lastRetryAfterMs,
        )
    }

    private fun shouldStopUrlRetries(
        url: String,
        error: Throwable?,
        retryAfterMs: Long?,
    ): Boolean {
        if (error != null && !isTransient(error)) {
            Log.status(TAG, "Dispenser $url rejected us permanently: $error")
            return true
        }
        if (retryAfterMs != null && retryAfterMs > EARLY_STOP_RETRY_AFTER_MS) {
            Log.status(
                TAG,
                "Dispenser $url requested Retry-After=${retryAfterMs}ms; stopping retries early",
            )
            return true
        }
        return false
    }

    private fun computeRetryDelayMs(
        attempt: Int,
        lastError: Throwable?,
        retryAfterMs: Long?,
    ): Long {
        if (retryAfterMs != null) return retryAfterMs
        val base = if (lastError is AuthError.RateLimited) RATE_LIMIT_BACKOFF_MS else BASE_BACKOFF_MS
        val backoff = base shl attempt
        return backoff + jitterMillis((backoff / 2).coerceAtLeast(1L))
    }

    private fun clearCooldownLocked() {
        cooldownUntilMs = 0L
        consecutiveCooldownFailures = 0
        lastCooldownError = null
    }

    private fun recordFailureLocked(
        error: Throwable?,
        retryAfterMs: Long?,
    ) {
        if (!shouldTriggerCooldown(error)) return
        val shift = consecutiveCooldownFailures.coerceAtMost(MAX_COOLDOWN_SHIFT)
        val expCooldownMs = (INITIAL_COOLDOWN_MS shl shift).coerceAtMost(MAX_COOLDOWN_MS)
        val durationMs = maxOf(expCooldownMs, retryAfterMs ?: 0L).coerceAtMost(MAX_COOLDOWN_MS)
        consecutiveCooldownFailures++
        cooldownUntilMs = nowMillis() + durationMs
        lastCooldownError = error
        Log.status(
            TAG,
            "Dispenser entering ${durationMs}ms cooldown after failure #$consecutiveCooldownFailures ($error)",
        )
    }

    private fun propertiesToJson(props: Properties): String {
        val sb = StringBuilder("{")
        var first = true
        for ((k, v) in props.entries) {
            if (!first) sb.append(",")
            sb
                .append("\"")
                .append(escapeJson(k.toString()))
                .append("\":\"")
                .append(escapeJson(v.toString()))
                .append("\"")
            first = false
        }
        sb.append("}")
        return sb.toString()
    }

    private fun escapeJson(s: String): String =
        s
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")

    private fun mapError(
        code: Int,
        body: String?,
    ): Throwable =
        when (code) {
            HTTP_BAD_REQUEST -> AuthError.BadRequest
            HTTP_FORBIDDEN -> AuthError.VpnRequired
            HTTP_NOT_FOUND -> AuthError.NotFound
            HTTP_RATE_LIMITED -> AuthError.RateLimited
            HTTP_UNAVAILABLE -> AuthError.Maintenance
            else -> AuthError.Unknown(code, body)
        }

    /** Formats a user-facing reason for a dispenser authentication failure. */
    fun errorMessage(error: Throwable): String = Companion.errorMessage(error)
}
