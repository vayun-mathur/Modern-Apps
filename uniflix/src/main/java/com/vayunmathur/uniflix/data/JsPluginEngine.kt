package com.vayunmathur.uniflix.data

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.function
import com.dylibso.chicory.runtime.Instance
import com.dylibso.chicory.wasm.Parser
import com.dylibso.chicory.wasm.types.MemoryLimits
import com.vayunmathur.uniflix.domain.JsPluginManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Wall-clock bound for one plugin call. QuickJS's [QuickJs.evaluationTimeoutMillis]
 * hard-bounds time spent executing JavaScript; the [withTimeout] below is a
 * backstop for it, and socket timeouts in [NetworkClientBridge] bound network.
 */
private const val ENGINE_TIMEOUT_MS = 30_000L
private const val MAX_RANDOM_BYTES = 1024
private const val MAX_FETCH_BYTES = 8 * 1024 * 1024
private const val MAX_FETCH_REDIRECTS = 5
private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
private const val BRIDGE_CONNECT_TIMEOUT_MS = 10_000L
private const val BRIDGE_READ_TIMEOUT_MS = 15_000L
private const val GCM_TAG_BITS = 128

/** Max CDM sessions one plugin call may hold open at once (prevents CDM exhaustion). */
private const val MAX_WIDEVINE_SESSIONS_PER_CALL = 4
private const val MAX_SAVE_CONFIG_ENTRIES = 64
private const val MAX_SAVE_CONFIG_KEY_CHARS = 128
private const val MAX_SAVE_CONFIG_VALUE_CHARS = 262_144
private val FORBIDDEN_SAVE_CONFIG_KEYS = setOf("__proto__", "__definegetter__", "__definesetter__", "constructor", "prototype")

/** One bridged HTTP response, mirroring NetworkClient's RawResponse. */
data class FetchResult(
    val status: Int,
    val bytes: ByteArray,
    val headers: Map<String, List<String>> = emptyMap(),
) {
    val isSuccess: Boolean get() = status in 200..299
}

/**
 * Host HTTP for JS plugins. Production delegates to [NetworkClient] so the
 * STANDARD trust bundle and pinning apply; tests inject a fake (no Robolectric).
 */
interface NetworkBridge {
    suspend fun fetch(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): FetchResult
}

/**
 * Production bridge: all plugin traffic flows through NetworkClient.
 * Redirects are NOT followed here (`followRedirects = false`, supported
 * by both NetworkClient engines): the engine follows them manually so
 * every hop is re-validated like the initial URL — the engines would
 * otherwise follow a redirect (including https -> http) onto an
 * unvalidated host while re-sending the plugin's headers.
 */
object NetworkClientBridge : NetworkBridge {
    override suspend fun fetch(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): FetchResult {
        val resp = com.vayunmathur.library.network.NetworkClient.execute(
            url,
            method = method,
            headers = headers,
            body = body,
            followRedirects = false,
            connectTimeoutMs = BRIDGE_CONNECT_TIMEOUT_MS,
            readTimeoutMs = BRIDGE_READ_TIMEOUT_MS,
        )
        return FetchResult(status = resp.status, bytes = resp.bytes, headers = resp.headers)
    }
}

private val bridgeJson = Json { ignoreUnknownKeys = true }

private const val MAX_WASM_INSTANCES = 8
private const val MAX_WASM_BYTES = 8 * 1024 * 1024
private const val MAX_WASM_ALLOC_BYTES = 8 * 1024 * 1024

/** Linear-memory ceiling per WASM instance: 256 pages (16 MiB). */
private const val MAX_WASM_MEMORY_PAGES = 256

/**
 * Executed-instruction ceiling per WASM instance. The pinned Chicory
 * runtime ships no fuel machine, so the budget is a counting
 * [com.dylibso.chicory.runtime.ExecutionListener] that throws once the
 * instance passes this many instructions (see [WasmTable]). No
 * maintained plugin uses WASM, so this sits generously above real
 * helper workloads while still stopping a spinning module in seconds
 * instead of hanging the call past every JS/socket timeout.
 */
private const val MAX_WASM_INSTRUCTIONS = 10_000_000L

/**
 * SSRF guard for plugin fetches: HTTPS only, and no loopback, private,
 * link-local, CGNAT, or local-name hosts. An installed plugin is trusted
 * code chosen by the user, but a buggy or malicious one must not turn the
 * phone into a probe of the LAN, router admin pages, or cloud metadata
 * endpoints. Hostname-to-private DNS rebinding cannot be fully excluded
 * here (the bridge resolves at connect time); see the security notes in
 * `uniflix/AGENTS.md`.
 */
internal fun validatePluginFetchUrl(url: String) {
    val uri = runCatching { java.net.URI(url) }.getOrElse {
        error("__ufetch: invalid URL")
    }
    if (!uri.scheme.equals("https", ignoreCase = true)) {
        error("__ufetch: only https URLs are allowed")
    }
    val host = uri.host?.lowercase()?.trimEnd('.')
        ?: error("__ufetch: URL must have a host")
    if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
        host.endsWith(".internal") || host.endsWith(".home.arpa")
    ) {
        error("__ufetch: local hosts are not allowed")
    }
    if (isNonPublicIpLiteral(host)) {
        error("__ufetch: non-public IP hosts are not allowed")
    }
}

internal fun isNonPublicIpLiteral(host: String): Boolean {
    val h = host.removeSurrounding("[", "]")
    if (':' in h) return isNonPublicIpv6Literal(h)
    val ipv4 = parseInetAtonIpv4(h) ?: return false
    return isNonPublicIpv4(ipv4)
}

/**
 * Classifies an IPv6 literal (any host containing `:`). `InetAddress`
 * parsing a colon literal never touches DNS; it also normalises
 * IPv4-mapped forms (`::ffff:7f00:1`) to the embedded IPv4 address, which
 * the address flags then classify. An unparseable colon host is not a
 * valid DNS name either, so it is rejected rather than passed through.
 */
private fun isNonPublicIpv6Literal(host: String): Boolean {
    val address = runCatching { java.net.InetAddress.getByName(host) }.getOrNull()
        ?: return true
    if (address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress ||
        address.isAnyLocalAddress
    ) {
        return true
    }
    // InetAddress.isSiteLocalAddress does not cover ULA (fc00::/7).
    val bytes = address.address
    return bytes.isNotEmpty() && (bytes[0].toInt() and 0xFE) == 0xFC
}

/** Non-public ranges for a 32-bit IPv4 address (most significant octet first). */
private fun isNonPublicIpv4(ipv4: Long): Boolean {
    val a = (ipv4 shr 24).toInt()
    val b = (ipv4 shr 16).toInt() and 0xFF
    return a == 0 || a == 10 || a == 127 || a >= 224 ||
        (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
        (a == 169 && b == 254) || (a == 100 && b in 64..127)
}

/**
 * Parses the `inet_aton` IPv4 forms browsers accept but dotted-decimal
 * parsing misses: fewer than four parts (`127.1`), a single 32-bit value
 * (`2130706433`), and hex (`0x7f.0.0.1`) or octal (`0177.0.0.1`) parts.
 * `InetAddress.getByName` cannot be used here: it rejects hex parts and
 * reads leading-zero parts as decimal. Returns the 32-bit address, or
 * null when [host] is not a numeric literal (a DNS name, left to the
 * caller's name handling; no DNS lookup is made).
 */
private fun parseInetAtonIpv4(host: String): Long? {
    val parts = host.split('.')
    if (parts.size > 4) return null
    val values = parts.map { parseInetAtonPart(it) ?: return null }
    for (i in 0 until values.size - 1) {
        if (values[i] > 255) return null
    }
    val lastBits = 8 * (5 - values.size)
    if (values.last() >= (1L shl lastBits)) return null
    var address = values.last()
    for (i in 0 until values.size - 1) {
        address = address or (values[i] shl (24 - 8 * i))
    }
    return address
}

/** One `inet_aton` part: `0x` hex, leading-`0` octal, else decimal. */
private fun parseInetAtonPart(part: String): Long? {
    if (part.isEmpty()) return null
    return when {
        part.startsWith("0x") || part.startsWith("0X") -> {
            val digits = part.substring(2)
            if (digits.isEmpty() || digits.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) {
                null
            } else {
                digits.toLongOrNull(16)
            }
        }
        part.length > 1 && part[0] == '0' -> {
            if (part.any { it !in '0'..'7' }) null else part.toLongOrNull(8)
        }
        else -> if (part.all { it.isDigit() }) part.toLongOrNull() else null
    }
}

/**
 * Joins multi-value response headers with newlines, merging names that
 * differ only by case under the first-seen name (HTTP field names are
 * case-insensitive; a second case variant must not shadow Set-Cookie).
 */
internal fun mergeHeaderValues(headers: Map<String, List<String>>): Map<String, String> {
    val merged = linkedMapOf<String, MutableList<String>>()
    val keyByLower = mutableMapOf<String, String>()
    for ((name, values) in headers) {
        val key = keyByLower.getOrPut(name.lowercase()) { name }
        merged.getOrPut(key) { mutableListOf() }.addAll(values)
    }
    return merged.mapValues { (_, values) -> values.joinToString("\n") }
}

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

/** Live WASM instances for one engine invocation, keyed by small integer handles. */
private class WasmTable {
    private var nextId = 1
    private val instances = mutableMapOf<Int, Instance>()

    fun add(bytes: ByteArray): Int {
        if (bytes.size > MAX_WASM_BYTES) error("__uwasm: module too large (${bytes.size} bytes, max $MAX_WASM_BYTES)")
        if (instances.size >= MAX_WASM_INSTANCES) error("__uwasm: too many live instances (max $MAX_WASM_INSTANCES)")
        // Zero-import modules take the empty-imports path; the default memory
        // factory is ByteBufferMemory, the Android-preferred implementation.
        // Never select ByteArrayMemory (VarHandle/MethodHandles).
        //
        // Step and memory budgets (E1): withMemoryLimits caps linear
        // memory growth (honouring the module's declared initial size,
        // up to the cap), and the execution listener counts instructions
        // and throws past MAX_WASM_INSTRUCTIONS, so a spinning module
        // fails the call instead of hanging the JS thread — QuickJS and
        // socket timeouts cannot interrupt a blocking host call.
        val module = Parser.parse(bytes)
        val declaredInitialPages = runCatching {
            module.memorySection().map { it.getMemory(0).limits().initialPages() }.orElse(1)
        }.getOrDefault(1).coerceIn(1, MAX_WASM_MEMORY_PAGES)
        var executed = 0L
        val instance = Instance.builder(module)
            .withMemoryLimits(MemoryLimits(declaredInitialPages, MAX_WASM_MEMORY_PAGES))
            .withUnsafeExecutionListener { _, _ ->
                executed++
                if (executed > MAX_WASM_INSTRUCTIONS) {
                    throw IllegalStateException(
                        "__uwasm: instruction budget exhausted (max $MAX_WASM_INSTRUCTIONS per instance)",
                    )
                }
            }
            .build()
        val id = nextId++
        instances[id] = instance
        return id
    }

    fun get(id: Int): Instance = instances[id] ?: error("__uwasm: unknown handle $id")
}

/**
 * Runs one installable JS plugin inside QuickJS with generic host capabilities.
 *
 * The contract is fully synchronous by design: plugin functions
 * (`resolve(args)`, `servers()`, `alternates(args)`) are plain sync functions
 * returning JSON strings, and every host binding is a sync `function`. In
 * particular `__ufetch` blocks the JS thread (via `runBlocking` over
 * [NetworkBridge]) instead of returning a promise — quickjs-kt only unwraps a
 * promise result on paths no plugin should depend on, so promises are kept
 * out of the contract entirely.
 *
 * Exposed globals (capabilities only — no provider logic, origins, or keys):
 * - `__ufetch(url, method, headersJson, body?)` -> `{status, ok, text, bytes, headers}` (blocking;
 *   `headers` carries the response headers, including `set-cookie`, for plugin `login()` flows)
 * - `__uwasm_embedded()` -> handle for the plugin's embedded WASM section (0 when absent)
 * - `__uwasm_new(bytes)` / `__uwasm_alloc(handle, size)` / `__uwasm_write(handle, ptr, data)` /
 *   `__uwasm_read(handle, ptr, len)` / `__uwasm_call(handle, name, argsJson)` / `__uwasm_free(handle, ptr, size)`
 * - `__uaesgcm_open(key, iv, aad, ctAndTag)` -> plaintext bytes (throws on auth failure)
 * - `__uaescbc_seal(key, iv, plaintext)` -> AES-CBC/PKCS5 ciphertext bytes
 * - `__urand(n)` -> n random bytes
 * - `__usha256(bytes)` / `__uhmac_sha256(key, bytes)` -> digest/MAC bytes
 * - `__udrm_widevine_keyrequest()` -> JSON {keyRequest, provisionRequest, duid, sessionId,
 *   securityLevel} from the platform Widevine CDM (streaming key request and provisioning
 *   request are distinct byte strings; `duid` is the device unique id, `sessionId` the
 *   opened CDM session — they are not interchangeable). The CDM session stays open in
 *   the host so a key response can be loaded into it.
 * - `__uwv_provide(sessionId, keyResponse)` / `__uwv_encrypt(sessionId, keyId, iv, plain)` /
 *   `__uwv_decrypt(sessionId, keyId, iv, cipher)` / `__uwv_sign(sessionId, keyId, data)` /
 *   `__uwv_verify(sessionId, keyId, data, signature)` / `__uwv_close(sessionId)` ->
 *   CDM CryptoSession operations (AES/CBC/PKCS5Padding + HmacSHA256, matching the
 *   platform CDM's crypto session); session keys never leave the CDM
 * - `__usaveconfig(json)` -> persists refreshed session key-values via the
 *   engine's optional save callback (no-op when none was supplied)
 *
 * Byte arrays cross the boundary as `Uint8Array` (Kotlin `UByteArray`); inputs
 * also accept `Int8Array` (Kotlin `ByteArray`).
 *
 * A fresh runtime is created per call and closed in `finally`. There is no
 * DOM, no fetch, and no system trust — all network flows through
 * [NetworkBridge].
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
        runCatching { call("alternates", argsJson) }.getOrDefault("[]")

    private suspend fun call(function: String, argsJson: String?, optional: Boolean = false): String {
        val qjs = runCatching { QuickJs.create(Dispatchers.Default) }.getOrElse {
            error("'${manifest.name}' could not start JS runtime: ${it.message}")
        }
        // CDM sessions this call opened and has not yet closed via
        // __uwv_close; the finally below closes any remainder so a plugin
        // that forgets, throws, or times out cannot leak CDM sessions
        // (WidevineBridge keeps them in a global map across calls).
        val openWidevineSessions = mutableListOf<ByteArray>()
        try {
            qjs.evaluationTimeoutMillis = timeoutMs
            val wasm = WasmTable()
            defineFetch(qjs)
            defineWasm(qjs, wasm)
            defineCrypto(qjs, openWidevineSessions)
            defineSaveConfig(qjs)
            return withTimeout(timeoutMs) {
                runCatching {
                    qjs.evaluate<Unit>(manifest.jsSource, "${manifest.id}.js")
                }.getOrElse {
                    throw mapError("failed to load: ${it.message}")
                }
                // Args travel as a JSON string literal parsed inside JS, so
                // object literals never hit expression-position parsing and
                // quoting is handled by the JSON encoding, not by hand.
                //
                // One sync IIFE per call: the async-constructor check rejects
                // promise-returning plugin fns up front (quickjs-kt does not
                // unwrap promise results on the JNI path), and the typeof
                // check keeps non-string returns as JS errors with the fn
                // name instead of converter failures.
                val args = if (argsJson == null) {
                    "undefined"
                } else {
                    "JSON.parse(${bridgeJson.encodeToString(argsJson)})"
                }
                val callBody = "if ($function.constructor.name === 'AsyncFunction') " +
                    "throw new Error('$function() must be sync and return a JSON string (no promises)'); " +
                    "var r = $function($args); " +
                    "if (typeof r !== 'string') throw new Error('$function() must return a JSON string'); " +
                    "return r;"
                val expression = if (optional) {
                    "(() => { if (typeof $function !== 'function') return ''; $callBody })()"
                } else {
                    "(() => { $callBody })()"
                }
                val raw = runCatching {
                    qjs.evaluate<String>(expression, "${manifest.id}.js")
                }.getOrElse {
                    failCall(mapError(it))
                }
                if (raw.startsWith("Promise {")) {
                    failCall(mapError("$function() must be sync and return a JSON string (no promises)"))
                }
                raw
            }
        } catch (e: TimeoutCancellationException) {
            qjs.interruptEvaluation()
            throw IllegalStateException("'${manifest.name}' timed out after ${timeoutMs}ms", e)
        } finally {
            for (sessionId in openWidevineSessions) {
                runCatching { widevineCrypto.closeSession(sessionId) }
            }
            openWidevineSessions.clear()
            runCatching { qjs.close() }
        }
    }

    /** Throws [t]; keeps throw sites out of the JS call path. */
    private fun failCall(t: Throwable): Nothing = throw t

    private fun mapError(cause: Throwable): Throwable {
        // Structured cancellation (outer withTimeout) must propagate as-is so
        // the caller's catch maps it to the timeout message; wrapping it here
        // would defeat the deadline.
        if (cause is TimeoutCancellationException) throw cause
        if (cause is QuickJsInterruptedException) {
            return IllegalStateException("'${manifest.name}' timed out after ${timeoutMs}ms")
        }
        if (cause is QuickJsException) {
            // QuickJsException.message carries the JS stack frames after
            // the first line ("Error: ...\n    at fn (file:line)\n ...").
            // That stack is internal noise in the user-facing error
            // badge: it pushes every plugin error past the 280-char
            // pluginErrorText cap, so the cap then truncates the actual
            // message (e.g. mid config-key). Keep only the thrown
            // message's first meaningful line.
            val detail = firstMeaningfulLine(cause.message) ?: "error"
            return IllegalStateException("'${manifest.name}' error: $detail")
        }
        return IllegalStateException(
            "'${manifest.name}' error: ${firstMeaningfulLine(cause.message) ?: "error"}",
        )
    }

    /** First non-blank line of [message], trimmed; null when there is none. */
    private fun firstMeaningfulLine(message: String?): String? =
        message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun mapError(message: String): Throwable =
        IllegalStateException("'${manifest.name}' $message")

    private fun defineFetch(qjs: QuickJs) {
        // Sync binding over a suspend bridge: blocks the evaluating worker
        // while the fetch runs on IO. Safe because the bridge never re-enters
        // this QuickJs instance (it only touches NetworkClient), and the
        // registry resolves addons sequentially so at most one worker blocks.
        qjs.function("__ufetch") { args ->
            val url = args.getOrNull(0) as? String ?: error("__ufetch: url must be a string")
            if (url.isBlank()) error("__ufetch: url must not be blank")
            validatePluginFetchUrl(url)
            val method = (args.getOrNull(1) as? String ?: "GET").ifBlank { "GET" }
            val headersJson = args.getOrNull(2) as? String ?: "{}"
            val body = args.bytesOrNull(3)
            if (body != null && body.size > MAX_FETCH_BYTES) {
                error("__ufetch: request body too large (${body.size} bytes, max $MAX_FETCH_BYTES)")
            }
            val headers = runCatching {
                bridgeJson.decodeFromString<Map<String, String>>(headersJson)
            }.getOrElse { error("__ufetch: headers must be a JSON object of string values") }
            val res = runBlocking(Dispatchers.IO) {
                // Bounded here, not just by the outer withTimeout: the worker
                // thread blocks inside this binding, so an unbounded fetch
                // would wedge it past every outer deadline.
                withTimeout(bridgeTimeoutMs) { fetchFollowingRedirects(url, method, headers, body) }
            }
            if (res.bytes.size > MAX_FETCH_BYTES) {
                error("__ufetch: response too large (${res.bytes.size} bytes, max $MAX_FETCH_BYTES)")
            }
            bridgeJson.encodeToString(
                FetchResponse.serializer(),
                FetchResponse(
                    status = res.status,
                    ok = res.isSuccess,
                    text = res.bytes.toString(Charsets.UTF_8),
                    bytes = java.util.Base64.getEncoder().encodeToString(res.bytes),
                    // Response headers (incl. Set-Cookie) so a plugin login()
                    // can capture the session it just established. Names that
                    // differ only by case merge under the first-seen name, so
                    // no Set-Cookie value is shadowed by a case variant.
                    headers = mergeHeaderValues(res.headers),
                ),
            )
        }
    }

    /**
     * Follows redirects manually, at most [MAX_FETCH_REDIRECTS] hops. The
     * bridge never auto-follows, so every hop lands here: `Location` is
     * resolved against the current URL, the target re-runs the same
     * [validatePluginFetchUrl] guard as the initial URL (HTTPS-only,
     * public hosts), and plugin headers are dropped when the host changes
     * (kept on same-host hops) so credentials cannot leak across origins.
     * Method/body rewriting mirrors the shared engines: 303 always drops
     * to GET, 301/302 drop a POST to GET, 307/308 keep both.
     */
    private suspend fun fetchFollowingRedirects(
        initialUrl: String,
        initialMethod: String,
        initialHeaders: Map<String, String>,
        initialBody: ByteArray?,
    ): FetchResult {
        var currentUrl = initialUrl
        var currentMethod = initialMethod
        var currentHeaders = initialHeaders
        var currentBody = initialBody
        var hops = 0
        while (true) {
            val res = network.fetch(currentUrl, currentMethod, currentHeaders, currentBody)
            if (res.status !in REDIRECT_STATUSES) return res
            val location = res.headers.entries
                .firstOrNull { (name, _) -> name.equals("location", ignoreCase = true) }
                ?.value?.firstOrNull { it.isNotBlank() } ?: return res
            if (hops >= MAX_FETCH_REDIRECTS) {
                error("__ufetch: too many redirects (max $MAX_FETCH_REDIRECTS)")
            }
            hops++
            val nextUrl = runCatching {
                java.net.URI(currentUrl).resolve(location.trim()).toString()
            }.getOrElse { error("__ufetch: invalid redirect location '$location'") }
            validatePluginFetchUrl(nextUrl)
            val sameHost = runCatching {
                java.net.URI(currentUrl).host.equals(java.net.URI(nextUrl).host, ignoreCase = true)
            }.getOrDefault(false)
            if (!sameHost) currentHeaders = emptyMap()
            if (res.status == 303 ||
                ((res.status == 301 || res.status == 302) && currentMethod.equals("POST", ignoreCase = true))
            ) {
                currentMethod = "GET"
                currentBody = null
            }
            currentUrl = nextUrl
        }
    }

    private fun defineSaveConfig(qjs: QuickJs) {
        qjs.function("__usaveconfig") { args ->
            val json = args.getOrNull(0) as? String
                ?: error("__usaveconfig: a JSON object string is required")
            val updates = runCatching {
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
                // A session save must never rewrite the stored credentials:
                // the host alone writes username/password at sign-in.
                // Config keys are matched case-insensitively everywhere
                // else in these bounds, so the credential names are too.
                if (key.equals("username", ignoreCase = true) ||
                    key.equals("password", ignoreCase = true)
                ) {
                    error("__usaveconfig: session saves must not overwrite credentials")
                }
            }
            saveConfig?.invoke(updates)
            true
        }
    }

    private fun defineWasm(qjs: QuickJs, table: WasmTable) {
        qjs.function("__uwasm_embedded") {
            val bytes = manifest.wasmBytes ?: return@function 0
            table.add(bytes)
        }
        qjs.function("__uwasm_new") { args ->
            table.add(args.bytes(0, "__uwasm_new"))
        }
        qjs.function("__uwasm_alloc") { args ->
            val handle = args.int(0, "__uwasm_alloc")
            val size = args.int(1, "__uwasm_alloc")
            if (size < 0 || size > MAX_WASM_ALLOC_BYTES) error("__uwasm_alloc: size out of range")
            table.get(handle).export("alloc").apply(size.toLong())[0].toInt()
        }
        qjs.function("__uwasm_write") { args ->
            val handle = args.int(0, "__uwasm_write")
            val ptr = args.int(1, "__uwasm_write")
            val data = args.bytes(2, "__uwasm_write")
            table.get(handle).exports().memory("memory").write(ptr, data)
            true
        }
        qjs.function("__uwasm_read") { args ->
            val handle = args.int(0, "__uwasm_read")
            val ptr = args.int(1, "__uwasm_read")
            val len = args.int(2, "__uwasm_read")
            if (len < 0 || len > MAX_FETCH_BYTES) error("__uwasm_read: length out of range")
            table.get(handle).exports().memory("memory").readBytes(ptr, len).asUByteArray()
        }
        qjs.function("__uwasm_call") { args ->
            val handle = args.int(0, "__uwasm_call")
            val name = args.getOrNull(1) as? String ?: error("__uwasm_call: name required")
            val paramsJson = args.getOrNull(2) as? String ?: "[]"
            val params = runCatching {
                bridgeJson.decodeFromString(ListSerializer(Long.serializer()), paramsJson)
            }.getOrElse { error("__uwasm_call: args must be a JSON array of numbers") }
            table.get(handle).export(name).apply(*params.toLongArray())[0]
        }
        qjs.function("__uwasm_free") { args ->
            val handle = args.int(0, "__uwasm_free")
            val ptr = args.int(1, "__uwasm_free")
            val size = args.int(2, "__uwasm_free")
            table.get(handle).export("dealloc").apply(ptr.toLong(), size.toLong())
            true
        }
    }

    private fun defineCrypto(qjs: QuickJs, openWidevineSessions: MutableList<ByteArray>) {
        // AES-CBC seal (encrypt) for provider access-token schemes that sign
        // requests by encrypting a timestamped token (PKCS5 padding).
        qjs.function("__uaescbc_seal") { args ->
            val key = args.bytes(0, "__uaescbc_seal")
            val iv = args.bytes(1, "__uaescbc_seal")
            val plain = args.bytes(2, "__uaescbc_seal")
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(iv))
            cipher.doFinal(plain).asUByteArray()
        }
        qjs.function("__uaesgcm_open") { args ->
            val key = args.bytes(0, "__uaesgcm_open")
            val iv = args.bytes(1, "__uaesgcm_open")
            val aad = args.bytes(2, "__uaesgcm_open")
            val ct = args.bytes(3, "__uaesgcm_open")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(ct).asUByteArray()
        }
        qjs.function("__urand") { args ->
            val n = args.int(0, "__urand")
            if (n < 0 || n > MAX_RANDOM_BYTES) error("__urand: byte count out of range")
            ByteArray(n).also { SecureRandom().nextBytes(it) }.asUByteArray()
        }
        // Generic hashes/MAC for provider request signing (Bolt HMAC, PKCE,
        // MSL entity auth). Byte arrays in, byte arrays out, like the rest.
        qjs.function("__usha256") { args ->
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(args.bytes(0, "__usha256")).asUByteArray()
        }
        qjs.function("__uhmac_sha256") { args ->
            val key = args.bytes(0, "__uhmac_sha256")
            if (key.isEmpty()) error("__uhmac_sha256: key must not be empty")
            val mac = javax.crypto.Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            mac.doFinal(args.bytes(1, "__uhmac_sha256")).asUByteArray()
        }
        // Widevine CDM bridge for providers whose entity auth is a CDM
        // challenge (Netflix MSL WidevineAppIdAuthData). Returns a JSON
        // string {keyRequest, provisionRequest, duid, sessionId,
        // securityLevel} (base64 fields); throws where the platform CDM is
        // unavailable (e.g. unit tests without an injected fixture).
        qjs.function("__udrm_widevine_keyrequest") {
            if (openWidevineSessions.size >= MAX_WIDEVINE_SESSIONS_PER_CALL) {
                error("__udrm_widevine_keyrequest: too many open CDM sessions (max $MAX_WIDEVINE_SESSIONS_PER_CALL per call)")
            }
            val json = widevineKeyRequest()
            // Track the opened session so call() can close it at call end
            // even when the plugin never calls __uwv_close.
            runCatching {
                val parsed = bridgeJson.decodeFromString(WidevineResponse.serializer(), json)
                if (parsed.sessionId.isNotBlank()) {
                    openWidevineSessions += java.util.Base64.getDecoder().decode(parsed.sessionId)
                }
            }
            json
        }
        // CDM sessions are usable only by the call that opened them: the
        // production bridge keeps sessions in a process-wide map, so
        // without this check a plugin could drive a session another
        // addon's call opened (or a fabricated id) instead of getting
        // the clean not-open error.
        fun requireOwnSession(sessionId: ByteArray, op: String) {
            if (openWidevineSessions.none { it.contentEquals(sessionId) }) {
                error("$op: CDM session was not opened by this call")
            }
        }
        qjs.function("__uwv_provide") { args ->
            val sessionId = args.bytes(0, "__uwv_provide")
            requireOwnSession(sessionId, "__uwv_provide")
            widevineCrypto.provideKeyResponse(sessionId, args.bytes(1, "__uwv_provide"))
            true
        }
        qjs.function("__uwv_encrypt") { args ->
            val sessionId = args.bytes(0, "__uwv_encrypt")
            requireOwnSession(sessionId, "__uwv_encrypt")
            widevineCrypto.encrypt(
                sessionId, args.bytes(1, "__uwv_encrypt"),
                args.bytes(2, "__uwv_encrypt"), args.bytes(3, "__uwv_encrypt"),
            ).asUByteArray()
        }
        qjs.function("__uwv_decrypt") { args ->
            val sessionId = args.bytes(0, "__uwv_decrypt")
            requireOwnSession(sessionId, "__uwv_decrypt")
            widevineCrypto.decrypt(
                sessionId, args.bytes(1, "__uwv_decrypt"),
                args.bytes(2, "__uwv_decrypt"), args.bytes(3, "__uwv_decrypt"),
            ).asUByteArray()
        }
        qjs.function("__uwv_sign") { args ->
            val sessionId = args.bytes(0, "__uwv_sign")
            requireOwnSession(sessionId, "__uwv_sign")
            widevineCrypto.sign(
                sessionId, args.bytes(1, "__uwv_sign"), args.bytes(2, "__uwv_sign"),
            ).asUByteArray()
        }
        qjs.function("__uwv_verify") { args ->
            val sessionId = args.bytes(0, "__uwv_verify")
            requireOwnSession(sessionId, "__uwv_verify")
            widevineCrypto.verify(
                sessionId, args.bytes(1, "__uwv_verify"),
                args.bytes(2, "__uwv_verify"), args.bytes(3, "__uwv_verify"),
            )
        }
        qjs.function("__uwv_close") { args ->
            val sessionId = args.bytes(0, "__uwv_close")
            requireOwnSession(sessionId, "__uwv_close")
            widevineCrypto.closeSession(sessionId)
            // One entry per open: a call may open the same session id
            // twice (the host tracks opens, not unique ids), and each
            // plugin close retires exactly one of them; any left over
            // are closed by the call's finally block.
            val index = openWidevineSessions.indexOfFirst { it.contentEquals(sessionId) }
            if (index >= 0) openWidevineSessions.removeAt(index)
            true
        }
    }

    private fun Array<Any?>.int(index: Int, what: String): Int =
        (getOrNull(index) as? Number)?.toInt() ?: error("$what: numeric argument required")

    /** Accepts `Uint8Array` (UByteArray) or `Int8Array` (ByteArray) from JS. */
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
@kotlinx.serialization.Serializable
private data class FetchResponse(
    val status: Int,
    val ok: Boolean,
    val text: String,
    val bytes: String,
    val headers: Map<String, String> = emptyMap(),
)

@kotlinx.serialization.Serializable
private data class WidevineResponse(
    val keyRequest: String,
    val provisionRequest: String,
    val duid: String,
    val sessionId: String,
    val securityLevel: String,
)

/**
 * Platform Widevine CDM access for `__udrm_widevine_keyrequest`.
 *
 * Returns a *key* request (`MediaDrm.getKeyRequest`, streaming type), never
 * a provision request: provisioning asks the CDM to (re)provision the device
 * and its payload is a certificate request, not the challenge providers
 * (WidevineAppIdAuthData) sign. The whole CDM lifecycle is serialized on
 * [lock] — MediaDrm is not safe for concurrent use across engine workers —
 * and the session is always closed, then the CDM released. Where no CDM
 * exists the call fails with a clean "unavailable" message, not a host
 * stack, so plugins can catch it and fall back.
 */
object WidevineBridge {
    private val widevineUuid = java.util.UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L)
    private val lock = Any()

    private class Session(
        val drm: android.media.MediaDrm,
        val sessionId: ByteArray,
    ) {
        var crypto: android.media.MediaDrm.CryptoSession? = null
    }

    private val sessions = mutableMapOf<String, Session>()

    private fun sessionKey(sessionId: ByteArray): String =
        android.util.Base64.encodeToString(sessionId, android.util.Base64.NO_WRAP)

    private fun session(sessionId: ByteArray): Session = synchronized(lock) {
        sessions[sessionKey(sessionId)]
            ?: throw IllegalStateException("Widevine CDM session is not open (key request first)")
    }

    internal fun cryptoSession(sessionId: ByteArray): android.media.MediaDrm.CryptoSession {
        val session = session(sessionId)
        return session.crypto ?: synchronized(lock) {
            session.crypto ?: session.drm.getCryptoSession(
                session.sessionId, "AES/CBC/PKCS5Padding", "HmacSHA256",
            ).also { session.crypto = it }
        }
    }

    internal fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) {
        val session = session(sessionId)
        synchronized(lock) { session.drm.provideKeyResponse(session.sessionId, keyResponse) }
    }

    internal fun closeSession(sessionId: ByteArray) {
        val session = synchronized(lock) { sessions.remove(sessionKey(sessionId)) } ?: return
        runCatching { session.drm.closeSession(session.sessionId) }
        @Suppress("DEPRECATION")
        runCatching { session.drm.release() }
    }

    fun keyRequestJson(): String = synchronized(lock) {
        val drm = runCatching { android.media.MediaDrm(widevineUuid) }.getOrElse {
            throw IllegalStateException("Widevine CDM unavailable: ${it.message}")
        }
        try {
            val level = runCatching { drm.getPropertyString("securityLevel") }.getOrDefault("")
            val systemId = runCatching {
                drm.getPropertyByteArray("deviceUniqueId")
            }.getOrDefault(ByteArray(0))
            val sessionId = runCatching { drm.openSession() }.getOrElse {
                throw IllegalStateException("Widevine CDM unavailable: ${it.message}")
            }
            // A provisioning request and a streaming key request are
            // different CDM byte strings (provisioning proves the device;
            // a key request asks for content keys). Return both, plus the
            // session id, so callers never substitute one for another.
            val provisionRequest = runCatching { drm.getProvisionRequest().data }
                .getOrDefault(ByteArray(0))
            val keyRequest = runCatching {
                drm.getKeyRequest(
                    sessionId, null, "", android.media.MediaDrm.KEY_TYPE_STREAMING, null,
                ).data
            }.getOrElse {
                throw IllegalStateException("Widevine key request failed: ${it.message}")
            }
            // Keep the session open: a following __uwv_provide loads the
            // key response into this session and __uwv_* crypto runs on
            // it. The plugin closes it with __uwv_close, or the engine
            // closes any session still open when the call returns.
            sessions[sessionKey(sessionId)] = Session(drm, sessionId)
            val b64 = android.util.Base64.NO_WRAP
            bridgeJson.encodeToString(
                WidevineResponse.serializer(),
                WidevineResponse(
                    keyRequest = android.util.Base64.encodeToString(keyRequest, b64),
                    provisionRequest = android.util.Base64.encodeToString(provisionRequest, b64),
                    duid = android.util.Base64.encodeToString(systemId, b64),
                    sessionId = android.util.Base64.encodeToString(sessionId, b64),
                    securityLevel = level,
                ),
            )
        } catch (e: Throwable) {
            @Suppress("DEPRECATION")
            runCatching { drm.release() }
            throw e
        }
    }
}

/** Production [WidevineCrypto] over the sessions [WidevineBridge] keeps open. */
object WidevineBridgeCrypto : WidevineCrypto {
    override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) =
        WidevineBridge.provideKeyResponse(sessionId, keyResponse)

    override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray): ByteArray =
        WidevineBridge.cryptoSession(sessionId).encrypt(keyId, plain, iv)

    override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray): ByteArray =
        WidevineBridge.cryptoSession(sessionId).decrypt(keyId, cipher, iv)

    override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray): ByteArray =
        WidevineBridge.cryptoSession(sessionId).sign(keyId, data)

    override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray): Boolean =
        WidevineBridge.cryptoSession(sessionId).verify(keyId, data, signature)

    override fun closeSession(sessionId: ByteArray) = WidevineBridge.closeSession(sessionId)
}
