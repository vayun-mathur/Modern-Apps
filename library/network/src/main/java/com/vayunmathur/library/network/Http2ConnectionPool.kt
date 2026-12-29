package com.vayunmathur.library.network

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Identity key for pooling HTTP/2 connections: host, port, and exact TLS trust configuration
 * (reference equality on [sslSocketFactory] so a `TrustBundle` change never reuses an old socket).
 */
internal class Http2PoolKey(
    val host: String,
    val port: Int,
    val useSystemTrust: Boolean,
    val sslSocketFactory: SSLSocketFactory,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Http2PoolKey) return false
        return host == other.host &&
            port == other.port &&
            useSystemTrust == other.useSystemTrust &&
            sslSocketFactory === other.sslSocketFactory
    }

    override fun hashCode(): Int {
        var result = host.hashCode()
        result = HASH_PRIME * result + port
        result = HASH_PRIME * result + useSystemTrust.hashCode()
        result = HASH_PRIME * result + System.identityHashCode(sslSocketFactory)
        return result
    }

    companion object {
        private const val HASH_PRIME = 31
    }
}

/**
 * Pure-Kotlin ALPN + HTTP/2 connection pool.
 *
 * - Coalesces concurrent initial handshakes to the same [Http2PoolKey] so parallel requests open
 *   a single TLS socket and multiplex immediately once ALPN negotiates `"h2"`.
 * - Enforces fail-closed HTTPS hostname verification (`endpointIdentificationAlgorithm = "HTTPS"`).
 * - Remembers hosts that negotiate non-`h2` (e.g. `"http/1.1"`) for [HTTP1_FALLBACK_TTL_MS] so
 *   subsequent requests delegate straight to [HttpUrlEngine] without re-probing ALPN.
 */
internal class Http2ConnectionPool(
    private val maxIdleConnections: Int,
    private val keepAliveMs: Long,
) {
    private val poolLock = Any()
    private val connections = LinkedHashMap<Http2PoolKey, MutableList<Http2Connection>>()
    private val connecting = ConcurrentHashMap<Http2PoolKey, CompletableFuture<Http2Connection?>>()
    private val http1FallbackUntilNanos = ConcurrentHashMap<String, Long>()

    /**
     * Returns an active multiplexed [Http2Connection] for [key], or `null` when the peer
     * negotiated HTTP/1.1 (or a proxy is configured) so the caller should delegate to
     * [HttpUrlEngine].
     */
    fun acquire(
        key: Http2PoolKey,
        connectTimeoutMs: Int,
    ): Http2Connection? {
        if (hasConfiguredProxy(key.host, key.port)) return null
        if (isCachedHttp1(key.host, key.port)) return null

        findReusableConnection(key)?.let { return it }

        // Single-flight coalescing: if another coroutine is already handshaking for this key,
        // wait for that handshake so parallel requests multiplex onto 1 TCP/TLS connection.
        val myFuture = CompletableFuture<Http2Connection?>()
        val existing = connecting.putIfAbsent(key, myFuture)
        if (existing != null) {
            val shared = awaitInFlightConnect(existing, key)
            if (shared != null || isCachedHttp1(key.host, key.port)) return shared
            // Peer negotiated h2 but that connection already filled maxConcurrentStreams; open another.
            val extra = openAlpnConnection(key, connectTimeoutMs)
            if (extra != null) registerConnection(key, extra)
            return extra
        }

        return try {
            val conn = openAlpnConnection(key, connectTimeoutMs)
            if (conn != null) {
                registerConnection(key, conn)
            }
            myFuture.complete(conn)
            conn
        } catch (e: IOException) {
            myFuture.completeExceptionally(e)
            throw e
        } catch (expected: RuntimeException) {
            myFuture.completeExceptionally(expected)
            poolError("TLS/ALPN handshake failed for ${key.host}:${key.port}: ${expected.message}", expected)
        } finally {
            connecting.remove(key, myFuture)
        }
    }

    /** Closes all pooled connections and clears the HTTP/1.1 ALPN fallback cache. */
    fun evictAll() {
        val snapshot =
            synchronized(poolLock) {
                val all = connections.values.flatten()
                connections.clear()
                all
            }
        http1FallbackUntilNanos.clear()
        for (conn in snapshot) {
            conn.close()
        }
    }

    private fun awaitInFlightConnect(
        inFlight: CompletableFuture<Http2Connection?>,
        key: Http2PoolKey,
    ): Http2Connection? {
        val conn =
            try {
                inFlight.get()
            } catch (e: ExecutionException) {
                val cause = e.cause
                if (cause is IOException) poolError(cause.message ?: "TLS/ALPN handshake failed", e)
                poolError("TLS/ALPN handshake failed for ${key.host}:${key.port}", e)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                poolError("Interrupted waiting for HTTP/2 connection to ${key.host}:${key.port}", e)
            }
        if (conn == null) return null
        if (conn.canAcceptStream()) return conn
        return findReusableConnection(key)
    }

    private fun findReusableConnection(key: Http2PoolKey): Http2Connection? {
        val now = System.nanoTime()
        val toClose = mutableListOf<Http2Connection>()
        val found =
            synchronized(poolLock) {
                pruneIdleLocked(now, toClose)
                connections[key]?.firstOrNull { it.canAcceptStream() }
            }
        for (stale in toClose) stale.close()
        return found
    }

    private fun registerConnection(
        key: Http2PoolKey,
        conn: Http2Connection,
    ) {
        val toClose = mutableListOf<Http2Connection>()
        synchronized(poolLock) {
            connections.getOrPut(key) { mutableListOf() }.add(conn)
            pruneIdleLocked(System.nanoTime(), toClose)
        }
        for (stale in toClose) stale.close()
    }

    private fun onConnectionClosed(
        key: Http2PoolKey,
        conn: Http2Connection,
    ) {
        synchronized(poolLock) {
            val list = connections[key] ?: return
            list.remove(conn)
            if (list.isEmpty()) connections.remove(key)
        }
    }

    private fun pruneIdleLocked(
        nowNanos: Long,
        toClose: MutableList<Http2Connection>,
    ) {
        val keepAliveNanos = TimeUnit.MILLISECONDS.toNanos(keepAliveMs)
        val idle = mutableListOf<Pair<Http2PoolKey, Http2Connection>>()
        val keyIter = connections.entries.iterator()
        while (keyIter.hasNext()) {
            val entry = keyIter.next()
            val list = entry.value
            val connIter = list.iterator()
            while (connIter.hasNext()) {
                val conn = connIter.next()
                val expired = conn.activeStreamCount == 0 && (nowNanos - conn.lastActivityNanos) >= keepAliveNanos
                if (conn.isClosed || expired) {
                    connIter.remove()
                    if (!conn.isClosed) toClose.add(conn)
                } else if (conn.activeStreamCount == 0) {
                    idle.add(entry.key to conn)
                }
            }
            if (list.isEmpty()) keyIter.remove()
        }
        if (idle.size > maxIdleConnections) {
            idle.sortBy { it.second.lastActivityNanos }
            val excess = idle.size - maxIdleConnections
            for (i in 0 until excess) {
                val (k, conn) = idle[i]
                connections[k]?.remove(conn)
                if (connections[k]?.isEmpty() == true) connections.remove(k)
                toClose.add(conn)
            }
        }
    }

    private fun openAlpnConnection(
        key: Http2PoolKey,
        connectTimeoutMs: Int,
    ): Http2Connection? {
        val sock =
            key.sslSocketFactory.createSocket() as? SSLSocket
                ?: poolError("TLS factory produced no SSLSocket for ${key.host}:${key.port}")
        try {
            sock.connect(InetSocketAddress(key.host, key.port), connectTimeoutMs)
            sock.tcpNoDelay = true
            sock.soTimeout = connectTimeoutMs
            val params = sock.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            params.applicationProtocols = ALPN_PROTOCOLS
            if (isDnsHostname(key.host)) {
                params.serverNames = listOf(SNIHostName(key.host))
            }
            sock.sslParameters = params
            sock.startHandshake()
            val negotiated = sock.applicationProtocol
            if (negotiated != PROTOCOL_H2) {
                runCatching { sock.close() }
                markHttp1Fallback(key.host, key.port)
                return null
            }
            return Http2Connection(
                host = key.host,
                port = key.port,
                socket = sock,
                idleTimeoutMs = keepAliveMs,
                onClosed = { closed -> onConnectionClosed(key, closed) },
            )
        } catch (e: IOException) {
            runCatching { sock.close() }
            throw e
        } catch (expected: RuntimeException) {
            runCatching { sock.close() }
            poolError("TLS handshake failed for ${key.host}:${key.port}: ${expected.message}", expected)
        }
    }

    private fun isCachedHttp1(
        host: String,
        port: Int,
    ): Boolean {
        val cacheKey = "$host:$port"
        val expiry = http1FallbackUntilNanos[cacheKey] ?: return false
        if (System.nanoTime() < expiry) return true
        http1FallbackUntilNanos.remove(cacheKey, expiry)
        return false
    }

    private fun markHttp1Fallback(
        host: String,
        port: Int,
    ) {
        val expiry = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(HTTP1_FALLBACK_TTL_MS)
        http1FallbackUntilNanos["$host:$port"] = expiry
    }

    private fun hasConfiguredProxy(
        host: String,
        port: Int,
    ): Boolean {
        val selector = ProxySelector.getDefault() ?: return false
        val uri =
            try {
                URI("https", null, host, port, "/", null, null)
            } catch (_: Exception) {
                return false
            }
        val proxies = runCatching { selector.select(uri) }.getOrNull().orEmpty()
        return proxies.any { it.type() != Proxy.Type.DIRECT }
    }

    private fun isDnsHostname(host: String): Boolean {
        if (host.isEmpty() || host.contains(':')) return false
        // IPv4 literal check: SNIHostName rejects IP literals per RFC 6066.
        return !host.all { it.isDigit() || it == '.' }
    }

    companion object {
        private const val PROTOCOL_H2 = "h2"
        private val ALPN_PROTOCOLS = arrayOf("h2", "http/1.1")
        private const val HTTP1_FALLBACK_TTL_MS = 5L * 60L * 1000L

        private fun poolError(
            message: String,
            cause: Throwable? = null,
        ): Nothing = throw IOException(message, cause)
    }
}
