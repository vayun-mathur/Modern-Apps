package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.platform.JsEngineNative
import com.vayunmathur.uniflix.platform.JsHostCallback
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Wall-clock bound for one plugin call. The pure-Rust engine enforces this
 * deadline across load + invoke; the [withTimeout] below is a backstop for it,
 * and socket timeouts in [NetworkClientBridge] bound network calls.
 */
private const val ENGINE_TIMEOUT_MS = 30_000L
private const val MAX_RANDOM_BYTES = 1024
private const val GCM_TAG_BITS = 128

/**
 * Heap cap for one plugin call. Generous above maintained-plugin needs (an
 * 8 MiB fetch body plus its base64 and text copies and JSON working set peaks
 * well under this) so legitimate plugins never trip it, while a plugin
 * allocating without bound fails with a JS memory error instead of OOMing the
 * whole app process.
 */
private const val JS_MEMORY_LIMIT_BYTES = 128L * 1024 * 1024

/** Call-stack budget: deep JS recursion errors cleanly instead of overflowing. */
private const val JS_MAX_STACK_BYTES = 1024L * 1024
private const val NANOS_PER_MS = 1_000_000L

internal val bridgeJson = Json { ignoreUnknownKeys = true }

/** Max CDM sessions one plugin call may hold open at once (prevents CDM exhaustion). */
private const val MAX_WIDEVINE_SESSIONS_PER_CALL = 4
private const val JS_ENGINE_THREADS = 4
private val JsEngineExecutor =
    Executors.newFixedThreadPool(JS_ENGINE_THREADS) { runnable ->
        Thread(runnable, "uniflix-js").apply { isDaemon = true }
    }
internal val JsEngineDispatcher: CoroutineDispatcher = JsEngineExecutor.asCoroutineDispatcher()

/** Max CDM sessions open across all calls; the per-call cap alone left the global map unbounded. */
internal const val MAX_WIDEVINE_SESSIONS_GLOBAL = 8
private val SESSION_ID_PATTERN = Regex(""""sessionId"\s*:\s*"([^"]*)"""")
private const val MAX_SAVE_CONFIG_ENTRIES = 64
private const val MAX_SAVE_CONFIG_KEY_CHARS = 128
private const val MAX_SAVE_CONFIG_VALUE_CHARS = 262_144
private const val HTTP_MOVED_PERMANENTLY = 301
private const val HTTP_FOUND = 302
private const val HTTP_SEE_OTHER = 303
private const val ARG_INDEX_THREE = 3
private val FORBIDDEN_SAVE_CONFIG_KEYS = setOf(
    "__proto__",
    "__definegetter__",
    "__definesetter__",
    "constructor",
    "prototype",
)

@Serializable
private data class NativeEvalEnvelope(
    val ok: String? = null,
    val err: String? = null,
    val kind: String? = null,
)

/**
 * Widevine CDM crypto-session operations for MSL-style key exchange.
 *
 * After a CDM key request is answered with a key response, the CDM holds
 * the session keys internally: the host can encrypt/decrypt/sign/verify
 * through the platform CryptoSession, but the raw keys never cross into
 * JS. Injectable so unit tests can substitute a software fake.
 */
interface WidevineCrypto {
    fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray)
    fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray): ByteArray
    fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray): ByteArray
    fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray): ByteArray
    fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray): Boolean
    fun closeSession(sessionId: ByteArray)
}

/**
 * Runs one installable JS plugin inside the pure-Rust `uniflix_js` engine
 * (`JsEngineNative`) with generic host capabilities.
 *
 * The contract is fully synchronous by design: plugin functions
 * (`resolve(args)`, `servers()`, `alternates(args)`, `login(config)`,
 * `probe(config)`) are plain sync functions returning JSON strings, and every
 * host binding executes synchronously on the worker thread.
 *
 * Exposed globals (capabilities only — no provider logic, origins, or keys):
 * - `__ufetch(url, method, headersJson, body?)` -> `{status, ok, text, bytes, headers}`
 * - `__uaesgcm_open(key, iv, aad, ctAndTag)` -> plaintext bytes (throws on auth failure)
 * - `__uaescbc_seal(key, iv, plaintext)` -> AES-CBC/PKCS5 ciphertext bytes
 * - `__urand(n)` -> n random bytes
 * - `__usha256(bytes)` / `__uhmac_sha256(key, bytes)` -> digest/MAC bytes
 * - `__udrm_widevine_keyrequest()` -> JSON `{keyRequest, provisionRequest, duid, sessionId, securityLevel}`
 * - `__uwv_provide` / `__uwv_encrypt` / `__uwv_decrypt` / `__uwv_sign` / `__uwv_verify` / `__uwv_close`
 * - `__usaveconfig(json)` -> persists refreshed session key-values via [saveConfig]
 *
 * A fresh sandboxed runtime is created per call inside Rust and dropped on
 * return; open CDM sessions are closed in `finally`.
 */
@OptIn(ExperimentalUnsignedTypes::class)
class JsPluginEngine(
    private val manifest: JsPluginManifest,
    private val network: NetworkBridge,
    private val timeoutMs: Long = ENGINE_TIMEOUT_MS,
    private val bridgeTimeoutMs: Long = timeoutMs,
    /** Receives `__usaveconfig` maps so a refreshed session survives this call. */
    private val saveConfig: ((Map<String, String>) -> Unit)? = null,
    /** Widevine CDM bridge for `__udrm_widevine_keyrequest`; injectable so unit tests can supply a fixture. */
    private val widevineKeyRequest: () -> String = { WidevineBridge.keyRequestJson() },
    /** CDM crypto-session bridge for `__uwv_*`; injectable so unit tests can supply a software fake. */
    private val widevineCrypto: WidevineCrypto = WidevineBridgeCrypto,
    /** Heap cap for this engine's calls; see [JS_MEMORY_LIMIT_BYTES]. */
    private val memoryLimitBytes: Long = JS_MEMORY_LIMIT_BYTES,
    /** Stack cap for this engine's calls; see [JS_MAX_STACK_BYTES]. */
    private val maxStackBytes: Long = JS_MAX_STACK_BYTES,
) {
    /** Calls `resolve(args)`; returns the plugin's JSON string. */
    suspend fun resolve(argsJson: String): String = call("resolve", argsJson)

    /** Calls `servers()`; returns the plugin's JSON string array. */
    suspend fun servers(): String = call("servers", null)

    /**
     * Calls the plugin's optional `login(configJson)`: exchanges the
     * credentials in the config for session details and returns a JSON
     * object (string values) to merge back into the addon config.
     */
    suspend fun login(configJson: String): String = call("login", configJson)

    /**
     * Calls the plugin's optional `probe(configJson)`: a health check that
     * returns a JSON string `{ok, stage, detail}`. Returns an empty string
     * when the plugin does not define `probe`, so the host can fall back.
     */
    suspend fun probe(configJson: String): String = call("probe", configJson, optional = true)

    /** Calls `alternates(args)`; `[]` when the plugin does not define it. */
    suspend fun alternates(argsJson: String): String =
        runCatching { call("alternates", argsJson) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault("[]")

    private suspend fun call(
        function: String,
        argsJson: String?,
        optional: Boolean = false,
    ): String {
        if (!JsEngineNative.available) {
            error("'${manifest.name}' could not start JS runtime: native library unavailable")
        }
        val openWidevineSessions = mutableListOf<ByteArray>()
        val deadlineNanos = System.nanoTime() + timeoutMs * NANOS_PER_MS
        val cancelToken = JsEngineNative.createCancelToken()
        val activeFetchJob = AtomicReference<Job?>(null)
        val callback = createHostCallback(deadlineNanos, openWidevineSessions, activeFetchJob)
        try {
            val envelopeJson =
                withContext(JsEngineDispatcher) {
                    withTimeout(timeoutMs) {
                        runOnJsPool(cancelToken, activeFetchJob) {
                            JsEngineNative.evalPlugin(
                                source = manifest.jsSource,
                                functionName = function,
                                argsJson = argsJson,
                                optional = optional,
                                timeoutMs = timeoutMs,
                                memoryLimitBytes = memoryLimitBytes,
                                maxStackBytes = maxStackBytes,
                                cancelToken = cancelToken,
                                callback = callback,
                            )
                        }
                    }
                }
            return unwrapEnvelope(envelopeJson)
        } catch (e: TimeoutCancellationException) {
            JsEngineNative.interrupt(cancelToken)
            activeFetchJob.getAndSet(null)?.cancel()
            throw IllegalStateException("'${manifest.name}' timed out after ${timeoutMs}ms", e)
        } catch (e: CancellationException) {
            JsEngineNative.interrupt(cancelToken)
            activeFetchJob.getAndSet(null)?.cancel()
            throw e
        } finally {
            JsEngineNative.releaseCancelToken(cancelToken)
            synchronized(openWidevineSessions) {
                for (sessionId in openWidevineSessions) {
                    runCatching { widevineCrypto.closeSession(sessionId) }
                }
                openWidevineSessions.clear()
            }
        }
    }

    private suspend fun <T> runOnJsPool(
        cancelToken: Long,
        activeFetchJob: AtomicReference<Job?>,
        block: () -> T,
    ): T =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                JsEngineNative.interrupt(cancelToken)
                activeFetchJob.getAndSet(null)?.cancel()
            }
            JsEngineExecutor.execute {
                try {
                    val result = block()
                    if (cont.isActive) cont.resume(result)
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resumeWithException(t)
                }
            }
        }

    private fun unwrapEnvelope(envelopeJson: String): String {
        val env =
            runCatching { bridgeJson.decodeFromString(NativeEvalEnvelope.serializer(), envelopeJson) }
                .getOrElse { failCall(mapError("error: malformed engine response")) }
        if (env.ok != null) return env.ok
        val detail = firstMeaningfulLine(env.err) ?: "error"
        when (env.kind) {
            "timeout" -> failCall(IllegalStateException("'${manifest.name}' timed out after ${timeoutMs}ms"))
            "cancelled" -> throw CancellationException(detail)
            "load" -> failCall(mapError("failed to load: $detail"))
            else -> failCall(IllegalStateException("'${manifest.name}' error: $detail"))
        }
    }

    private fun createHostCallback(
        deadlineNanos: Long,
        openWidevineSessions: MutableList<ByteArray>,
        activeFetchJob: AtomicReference<Job?>,
    ): JsHostCallback =
        object : JsHostCallback {
            override fun invoke(
                name: String,
                argsFrame: ByteArray,
            ): ByteArray {
                val args = JsEngineNative.decodeHostArgs(argsFrame)
                return try {
                    dispatchHostCall(name, args, deadlineNanos, openWidevineSessions, activeFetchJob)
                } catch (e: TimeoutCancellationException) {
                    JsEngineNative.encodeTimeout(e.message ?: "timed out after ${timeoutMs}ms")
                } catch (e: CancellationException) {
                    JsEngineNative.encodeCancelled(e.message ?: "cancelled")
                } catch (t: Throwable) {
                    JsEngineNative.encodeError(t.message ?: t::class.simpleName ?: "host error")
                }
            }
        }

    @Suppress("CyclomaticComplexMethod")
    private fun dispatchHostCall(
        name: String,
        args: Array<Any?>,
        deadlineNanos: Long,
        openWidevineSessions: MutableList<ByteArray>,
        activeFetchJob: AtomicReference<Job?>,
    ): ByteArray =
        when (name) {
            "__ufetch" -> JsEngineNative.encodeString(handleFetch(args, deadlineNanos, activeFetchJob))
            "__usaveconfig" -> {
                handleSaveConfig(args)
                JsEngineNative.encodeBool(true)
            }
            "__uaescbc_seal" -> JsEngineNative.encodeBytes(handleAesCbcSeal(args))
            "__uaesgcm_open" -> JsEngineNative.encodeBytes(handleAesGcmOpen(args))
            "__urand" -> JsEngineNative.encodeBytes(handleRand(args))
            "__usha256" -> JsEngineNative.encodeBytes(handleSha256(args))
            "__uhmac_sha256" -> JsEngineNative.encodeBytes(handleHmacSha256(args))
            "__udrm_widevine_keyrequest" ->
                JsEngineNative.encodeString(handleWidevineKeyRequest(openWidevineSessions))
            "__uwv_provide" -> {
                handleWidevineProvide(args, openWidevineSessions)
                JsEngineNative.encodeBool(true)
            }
            "__uwv_encrypt" -> JsEngineNative.encodeBytes(handleWidevineEncrypt(args, openWidevineSessions))
            "__uwv_decrypt" -> JsEngineNative.encodeBytes(handleWidevineDecrypt(args, openWidevineSessions))
            "__uwv_sign" -> JsEngineNative.encodeBytes(handleWidevineSign(args, openWidevineSessions))
            "__uwv_verify" -> JsEngineNative.encodeBool(handleWidevineVerify(args, openWidevineSessions))
            "__uwv_close" -> {
                handleWidevineClose(args, openWidevineSessions)
                JsEngineNative.encodeBool(true)
            }
            else -> error("unknown host function '$name'")
        }

    /** Throws [t]; keeps throw sites out of the JS call path. */
    private fun failCall(t: Throwable): Nothing = throw t

    /** First non-blank line of [message], trimmed; null when there is none. */
    private fun firstMeaningfulLine(message: String?): String? =
        message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun mapError(message: String): Throwable =
        IllegalStateException("'${manifest.name}' $message")

    private fun remainingMs(deadlineNanos: Long): Long =
        (deadlineNanos - System.nanoTime()) / NANOS_PER_MS

    private fun handleFetch(
        args: Array<Any?>,
        deadlineNanos: Long,
        activeFetchJob: AtomicReference<Job?>,
    ): String {
        val url = args.getOrNull(0) as? String ?: error("__ufetch: url must be a string")
        if (url.isBlank()) error("__ufetch: url must not be blank")
        validatePluginFetchUrl(url)
        val method = (args.getOrNull(1) as? String ?: "GET").ifBlank { "GET" }
        val headersJson = args.getOrNull(2) as? String ?: "{}"
        val body = args.bytesOrNull(ARG_INDEX_THREE)
        if (body != null && body.size > MAX_FETCH_BYTES) {
            error("__ufetch: request body too large (${body.size} bytes, max $MAX_FETCH_BYTES)")
        }
        val headers =
            runCatching {
                bridgeJson.decodeFromString<Map<String, String>>(headersJson)
            }.getOrElse { error("__ufetch: headers must be a JSON object of string values") }
        val remaining = remainingMs(deadlineNanos)
        if (remaining <= 0L) {
            error("__ufetch: timed out after ${timeoutMs}ms (engine deadline exhausted)")
        }
        val fetchTimeoutMs = minOf(bridgeTimeoutMs, remaining)
        val res =
            runBlocking(Dispatchers.IO) {
                activeFetchJob.set(coroutineContext[Job])
                try {
                    withTimeout(fetchTimeoutMs) {
                        fetchFollowingRedirects(url, method, headers, body, fetchTimeoutMs)
                    }
                } finally {
                    activeFetchJob.set(null)
                }
            }
        val declaredLength =
            res.headers.entries
                .firstOrNull { it.key.equals("Content-Length", ignoreCase = true) }
                ?.value?.firstOrNull()?.toLongOrNull()
        if (declaredLength != null && declaredLength > MAX_FETCH_BYTES) {
            error("__ufetch: response too large ($declaredLength bytes, max $MAX_FETCH_BYTES)")
        }
        if (res.bytes.size > MAX_FETCH_BYTES) {
            error("__ufetch: response too large (${res.bytes.size} bytes, max $MAX_FETCH_BYTES)")
        }
        return bridgeJson.encodeToString(
            FetchResponse.serializer(),
            FetchResponse(
                status = res.status,
                ok = res.isSuccess,
                text = res.bytes.toString(Charsets.UTF_8),
                bytes = java.util.Base64.getEncoder().encodeToString(res.bytes),
                headers = mergeHeaderValues(res.headers),
            ),
        )
    }

    /**
     * Follows redirects manually, at most [MAX_FETCH_REDIRECTS] hops. The
     * bridge never auto-follows, so every hop lands here: `Location` is
     * resolved against the current URL, the target re-runs the same
     * [validatePluginFetchUrl] guard as the initial URL (HTTPS-only,
     * public hosts), and plugin headers are dropped when the host changes
     * (kept on same-host hops) so credentials cannot leak across origins.
     */
    private suspend fun fetchFollowingRedirects(
        initialUrl: String,
        initialMethod: String,
        initialHeaders: Map<String, String>,
        initialBody: ByteArray?,
        timeoutMs: Long,
    ): FetchResult {
        val fetchDeadlineNanos = System.nanoTime() + timeoutMs * NANOS_PER_MS
        var currentUrl = initialUrl
        var currentMethod = initialMethod
        var currentHeaders = initialHeaders
        var currentBody = initialBody
        var hops = 0
        while (true) {
            val hopTimeoutMs = ((fetchDeadlineNanos - System.nanoTime()) / NANOS_PER_MS).coerceAtLeast(1L)
            val res = network.fetchWithTimeout(currentUrl, currentMethod, currentHeaders, currentBody, hopTimeoutMs)
            if (res.status !in REDIRECT_STATUSES) return res
            val location =
                res.headers.entries
                    .firstOrNull { (name, _) -> name.equals("location", ignoreCase = true) }
                    ?.value?.firstOrNull { it.isNotBlank() } ?: return res
            if (hops >= MAX_FETCH_REDIRECTS) {
                error("__ufetch: too many redirects (max $MAX_FETCH_REDIRECTS)")
            }
            hops++
            val nextUrl =
                runCatching {
                    java.net.URI(currentUrl).resolve(location.trim()).toString()
                }.getOrElse { error("__ufetch: invalid redirect location '$location'") }
            validatePluginFetchUrl(nextUrl)
            val sameHost =
                runCatching {
                    java.net.URI(currentUrl).host.equals(java.net.URI(nextUrl).host, ignoreCase = true)
                }.getOrDefault(false)
            if (!sameHost) currentHeaders = emptyMap()
            if (shouldRewriteRedirectToGet(res.status, currentMethod)) {
                currentMethod = "GET"
                currentBody = null
            }
            currentUrl = nextUrl
        }
    }

    private fun shouldRewriteRedirectToGet(status: Int, method: String): Boolean {
        val isPostToGet = (status == HTTP_MOVED_PERMANENTLY || status == HTTP_FOUND) &&
            method.equals("POST", ignoreCase = true)
        return status == HTTP_SEE_OTHER || isPostToGet
    }

    private fun handleSaveConfig(args: Array<Any?>) {
        val json = args.getOrNull(0) as? String
            ?: error("__usaveconfig: a JSON object string is required")
        val updates =
            runCatching {
                bridgeJson.decodeFromString<Map<String, String>>(json)
            }.getOrElse { error("__usaveconfig: argument must be a JSON object of string values") }
        if (updates.size > MAX_SAVE_CONFIG_ENTRIES) {
            error("__usaveconfig: too many entries (${updates.size}, max $MAX_SAVE_CONFIG_ENTRIES)")
        }
        for ((key, value) in updates) {
            if (key.isBlank()) error("__usaveconfig: keys must not be blank")
            if (key.length > MAX_SAVE_CONFIG_KEY_CHARS || value.length > MAX_SAVE_CONFIG_VALUE_CHARS) {
                error("__usaveconfig: entry '$key' out of size bounds")
            }
            if (key.lowercase() in FORBIDDEN_SAVE_CONFIG_KEYS) {
                error("__usaveconfig: key '$key' is not persistable")
            }
            if (key.equals("username", ignoreCase = true) ||
                key.equals("password", ignoreCase = true)
            ) {
                error("__usaveconfig: session saves must not overwrite credentials")
            }
        }
        saveConfig?.invoke(updates)
    }

    private fun handleAesCbcSeal(args: Array<Any?>): ByteArray {
        val key = args.bytes(0, "__uaescbc_seal")
        val iv = args.bytes(1, "__uaescbc_seal")
        val plain = args.bytes(2, "__uaescbc_seal")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        return cipher.doFinal(plain)
    }

    private fun handleAesGcmOpen(args: Array<Any?>): ByteArray {
        val key = args.bytes(0, "__uaesgcm_open")
        val iv = args.bytes(1, "__uaesgcm_open")
        val aad = args.bytes(2, "__uaesgcm_open")
        val ct = args.bytes(ARG_INDEX_THREE, "__uaesgcm_open")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ct)
    }

    private fun handleRand(args: Array<Any?>): ByteArray {
        val n = args.int(0, "__urand")
        if (n < 0 || n > MAX_RANDOM_BYTES) error("__urand: byte count out of range")
        return ByteArray(n).also { SecureRandom().nextBytes(it) }
    }

    private fun handleSha256(args: Array<Any?>): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(args.bytes(0, "__usha256"))

    private fun handleHmacSha256(args: Array<Any?>): ByteArray {
        val key = args.bytes(0, "__uhmac_sha256")
        if (key.isEmpty()) error("__uhmac_sha256: key must not be empty")
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(args.bytes(1, "__uhmac_sha256"))
    }

    private fun handleWidevineKeyRequest(openWidevineSessions: MutableList<ByteArray>): String {
        synchronized(openWidevineSessions) {
            if (openWidevineSessions.size >= MAX_WIDEVINE_SESSIONS_PER_CALL) {
                error(
                    "__udrm_widevine_keyrequest: too many open CDM sessions " +
                        "(max $MAX_WIDEVINE_SESSIONS_PER_CALL per call)",
                )
            }
        }
        val json = widevineKeyRequest()
        val parsed = parseWidevineResponseOrClose(json)
        if (parsed.sessionId.isNotBlank()) {
            synchronized(openWidevineSessions) {
                openWidevineSessions += java.util.Base64.getDecoder().decode(parsed.sessionId)
            }
        }
        return json
    }

    private fun requireOwnSession(
        openWidevineSessions: MutableList<ByteArray>,
        sessionId: ByteArray,
        op: String,
    ) {
        val owned = synchronized(openWidevineSessions) {
            openWidevineSessions.any { it.contentEquals(sessionId) }
        }
        if (!owned) {
            error("$op: CDM session was not opened by this call")
        }
    }

    private fun handleWidevineProvide(
        args: Array<Any?>,
        openWidevineSessions: MutableList<ByteArray>,
    ) {
        val sessionId = args.bytes(0, "__uwv_provide")
        requireOwnSession(openWidevineSessions, sessionId, "__uwv_provide")
        widevineCrypto.provideKeyResponse(sessionId, args.bytes(1, "__uwv_provide"))
    }

    private fun handleWidevineEncrypt(
        args: Array<Any?>,
        openWidevineSessions: MutableList<ByteArray>,
    ): ByteArray {
        val sessionId = args.bytes(0, "__uwv_encrypt")
        requireOwnSession(openWidevineSessions, sessionId, "__uwv_encrypt")
        return widevineCrypto.encrypt(
            sessionId,
            args.bytes(1, "__uwv_encrypt"),
            args.bytes(2, "__uwv_encrypt"),
            args.bytes(ARG_INDEX_THREE, "__uwv_encrypt"),
        )
    }

    private fun handleWidevineDecrypt(
        args: Array<Any?>,
        openWidevineSessions: MutableList<ByteArray>,
    ): ByteArray {
        val sessionId = args.bytes(0, "__uwv_decrypt")
        requireOwnSession(openWidevineSessions, sessionId, "__uwv_decrypt")
        return widevineCrypto.decrypt(
            sessionId,
            args.bytes(1, "__uwv_decrypt"),
            args.bytes(2, "__uwv_decrypt"),
            args.bytes(ARG_INDEX_THREE, "__uwv_decrypt"),
        )
    }

    private fun handleWidevineSign(
        args: Array<Any?>,
        openWidevineSessions: MutableList<ByteArray>,
    ): ByteArray {
        val sessionId = args.bytes(0, "__uwv_sign")
        requireOwnSession(openWidevineSessions, sessionId, "__uwv_sign")
        return widevineCrypto.sign(
            sessionId,
            args.bytes(1, "__uwv_sign"),
            args.bytes(2, "__uwv_sign"),
        )
    }

    private fun handleWidevineVerify(
        args: Array<Any?>,
        openWidevineSessions: MutableList<ByteArray>,
    ): Boolean {
        val sessionId = args.bytes(0, "__uwv_verify")
        requireOwnSession(openWidevineSessions, sessionId, "__uwv_verify")
        return widevineCrypto.verify(
            sessionId,
            args.bytes(1, "__uwv_verify"),
            args.bytes(2, "__uwv_verify"),
            args.bytes(ARG_INDEX_THREE, "__uwv_verify"),
        )
    }

    private fun handleWidevineClose(
        args: Array<Any?>,
        openWidevineSessions: MutableList<ByteArray>,
    ) {
        val sessionId = args.bytes(0, "__uwv_close")
        requireOwnSession(openWidevineSessions, sessionId, "__uwv_close")
        widevineCrypto.closeSession(sessionId)
        synchronized(openWidevineSessions) {
            val index = openWidevineSessions.indexOfFirst { it.contentEquals(sessionId) }
            if (index >= 0) openWidevineSessions.removeAt(index)
        }
    }

    private fun parseWidevineResponseOrClose(json: String): WidevineResponse =
        runCatching {
            bridgeJson.decodeFromString(WidevineResponse.serializer(), json)
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            val sid = SESSION_ID_PATTERN.find(json)?.groupValues?.getOrNull(1)
            if (!sid.isNullOrBlank()) {
                runCatching {
                    widevineCrypto.closeSession(java.util.Base64.getDecoder().decode(sid))
                }
            }
            error("__udrm_widevine_keyrequest: malformed key response")
        }

    private fun Array<Any?>.int(index: Int, what: String): Int =
        (getOrNull(index) as? Number)?.toInt() ?: error("$what: numeric argument required")

    /** Accepts `Uint8Array` or `Int8Array` bytes from JS. */
    private fun Array<Any?>.bytes(index: Int, what: String): ByteArray =
        bytesOrNull(index) ?: error("$what: byte array required")

    private fun Array<Any?>.bytesOrNull(index: Int): ByteArray? =
        when (val value = getOrNull(index)) {
            null -> null
            is ByteArray -> value
            is UByteArray -> value.asByteArray()
            else -> null
        }
}

/**
 * `__ufetch` result as a JSON string (not a JS object): string returns are
 * the proven marshalling shape, so structured host results cross as JSON the
 * plugin parses. `bytes` is base64; decode with a tiny `b64ToBytes` helper.
 */
@Serializable
private data class FetchResponse(
    val status: Int,
    val ok: Boolean,
    val text: String,
    val bytes: String,
    val headers: Map<String, String> = emptyMap(),
)
