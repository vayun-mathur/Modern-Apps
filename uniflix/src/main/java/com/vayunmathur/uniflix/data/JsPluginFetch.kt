package com.vayunmathur.uniflix.data

/** Max request/response body the plugin fetch bridge carries (8 MiB). */
internal const val MAX_FETCH_BYTES = 8 * 1024 * 1024

internal const val MAX_FETCH_REDIRECTS = 5
internal val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
private const val BRIDGE_CONNECT_TIMEOUT_MS = 10_000L
private const val BRIDGE_READ_TIMEOUT_MS = 15_000L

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

    /**
     * [fetch] under a hard total budget of [timeoutMs] milliseconds for the
     * whole call (every redirect hop and the body read included), not just
     * per-socket inactivity. The default ignores the budget, which is only
     * safe for instant test fakes; the production bridge forwards it to
     * NetworkClient's call timeout so a trickling server cannot pin the
     * JS worker.
     */
    suspend fun fetchWithTimeout(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: ByteArray?,
        timeoutMs: Long?,
    ): FetchResult = fetch(url, method, headers, body)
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
    ): FetchResult = fetchWithTimeout(url, method, headers, body, timeoutMs = null)

    override suspend fun fetchWithTimeout(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: ByteArray?,
        timeoutMs: Long?,
    ): FetchResult {
        val resp = com.vayunmathur.library.network.NetworkClient.execute(
            url,
            method = method,
            headers = headers,
            body = body,
            followRedirects = false,
            connectTimeoutMs = timeoutMs?.let { minOf(BRIDGE_CONNECT_TIMEOUT_MS, it) }
                ?: BRIDGE_CONNECT_TIMEOUT_MS,
            readTimeoutMs = timeoutMs?.let { minOf(BRIDGE_READ_TIMEOUT_MS, it) }
                ?: BRIDGE_READ_TIMEOUT_MS,
            callTimeoutMs = timeoutMs,
            maxBodyBytes = MAX_FETCH_BYTES.toLong(),
        )
        return FetchResult(status = resp.status, bytes = resp.bytes, headers = resp.headers)
    }
}

private const val IPV6_ULA_MASK = 0xFE
private const val IPV6_ULA_PREFIX = 0xFC
private const val IPV4_PRIVATE_10 = 10
private const val IPV4_LOOPBACK_127 = 127
private const val IPV4_MULTICAST_START = 224
private const val IPV4_PRIVATE_172 = 172
private const val IPV4_PRIVATE_172_MIN = 16
private const val IPV4_PRIVATE_172_MAX = 31
private const val IPV4_PRIVATE_192 = 192
private const val IPV4_PRIVATE_192_B = 168
private const val IPV4_LINK_LOCAL_169 = 169
private const val IPV4_LINK_LOCAL_B = 254
private const val IPV4_CGNAT_100 = 100
private const val IPV4_CGNAT_MIN = 64
private const val IPV4_CGNAT_MAX = 127
private const val IPV4_MAX_PARTS = 4
private const val IPV4_MAX_OCTET = 255
private const val BITS_PER_OCTET = 8
private const val IPV4_TOP_SHIFT = 24
private const val IPV4_SECOND_SHIFT = 16
private const val OCTET_MASK = 0xFF
private const val RADIX_HEX = 16
private const val RADIX_OCTAL = 8
private val LOCAL_HOST_SUFFIXES = listOf(".localhost", ".local", ".internal", ".home.arpa")

internal fun validatePluginFetchUrl(url: String) {
    val uri = runCatching { java.net.URI(url) }.getOrElse {
        error("__ufetch: invalid URL")
    }
    if (!uri.scheme.equals("https", ignoreCase = true)) {
        error("__ufetch: only https URLs are allowed")
    }
    val host = uri.host?.lowercase()?.trimEnd('.')
        ?: error("__ufetch: URL must have a host")
    if (isLocalHostName(host)) {
        error("__ufetch: local hosts are not allowed")
    }
    if (isNonPublicIpLiteral(host)) {
        error("__ufetch: non-public IP hosts are not allowed")
    }
}

private fun isLocalHostName(host: String): Boolean =
    host == "localhost" || LOCAL_HOST_SUFFIXES.any { host.endsWith(it) }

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
    val isSpecial = address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress
    val isUnroutable = address.isMulticastAddress || address.isAnyLocalAddress
    if (isSpecial || isUnroutable) {
        return true
    }
    // InetAddress.isSiteLocalAddress does not cover ULA (fc00::/7).
    val bytes = address.address
    return bytes.isNotEmpty() && (bytes[0].toInt() and IPV6_ULA_MASK) == IPV6_ULA_PREFIX
}

/** Non-public ranges for a 32-bit IPv4 address (most significant octet first). */
private fun isNonPublicIpv4(ipv4: Long): Boolean {
    val a = (ipv4 shr IPV4_TOP_SHIFT).toInt()
    val b = (ipv4 shr IPV4_SECOND_SHIFT).toInt() and OCTET_MASK
    return a == 0 || a == IPV4_PRIVATE_10 || a == IPV4_LOOPBACK_127 || a >= IPV4_MULTICAST_START ||
        (a == IPV4_PRIVATE_172 && b in IPV4_PRIVATE_172_MIN..IPV4_PRIVATE_172_MAX) ||
        (a == IPV4_PRIVATE_192 && b == IPV4_PRIVATE_192_B) ||
        (a == IPV4_LINK_LOCAL_169 && b == IPV4_LINK_LOCAL_B) ||
        (a == IPV4_CGNAT_100 && b in IPV4_CGNAT_MIN..IPV4_CGNAT_MAX)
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
    if (parts.size > IPV4_MAX_PARTS) return null
    val values = parts.map { parseInetAtonPart(it) ?: return null }
    for (i in 0 until values.size - 1) {
        if (values[i] > IPV4_MAX_OCTET) return null
    }
    val lastBits = BITS_PER_OCTET * (IPV4_MAX_PARTS + 1 - values.size)
    if (values.last() >= (1L shl lastBits)) return null
    var address = values.last()
    for (i in 0 until values.size - 1) {
        address = address or (values[i] shl (IPV4_TOP_SHIFT - BITS_PER_OCTET * i))
    }
    return address
}

private fun isHexDigit(ch: Char): Boolean =
    ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'

/** One `inet_aton` part: `0x` hex, leading-`0` octal, else decimal. */
private fun parseInetAtonPart(part: String): Long? {
    if (part.isEmpty()) return null
    return when {
        part.startsWith("0x") || part.startsWith("0X") -> {
            val digits = part.substring(2)
            if (digits.isEmpty() || digits.any { !isHexDigit(it) }) {
                null
            } else {
                digits.toLongOrNull(RADIX_HEX)
            }
        }
        part.length > 1 && part[0] == '0' -> {
            if (part.any { it !in '0'..'7' }) null else part.toLongOrNull(RADIX_OCTAL)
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
