package com.vayunmathur.communicate.data.call

import com.vayunmathur.library.log.Log
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Transport-agnostic ICE (STUN/TURN/TURNS) server descriptor replacing `org.webrtc.PeerConnection.IceServer`.
 *
 * [hostname] carries the TLS SNI / certificate hostname when [urls] connect directly to an IP address
 * (matching Signal's `/v2/calling/relays` `urlsWithIps` + `hostname` format).
 */
data class IceServerSpec(
    val urls: List<String>,
    val username: String = "",
    val password: String = "",
    val hostname: String? = null,
)

/** Resolved TURN server specification handed directly to pure-Rust `communicate_rtc`. */
data class TurnServerSpec(
    val url: String,
    val username: String,
    val password: String,
)

/**
 * Pure Android OS-TLS (`SSLSocketFactory`) bridge for `turns:` relays with strict SNI & HTTPS
 * hostname verification.
 *
 * Preserves Modern-Apps' zero-TLS-in-Rust invariant: for any `turns:host_or_ip:port` URI, opens a
 * local loopback `127.0.0.1:<ephemeral>` TCP server that tunnels RFC 5766 TCP-framed TURN packets
 * over an OS-verified [SSLSocket] so `communicate_rtc`'s pure-Rust TCP TURN client connects without
 * linking any Rust TLS crate (`rustls`/`openssl`/`boring`/`ring`).
 */
class TurnTlsProxy(
    private val sslSocketFactoryProvider: () -> SSLSocketFactory? = { null },
) {
    private val closed = AtomicBoolean(false)
    private val serverSockets = CopyOnWriteArrayList<ServerSocket>()
    private val activeSockets = CopyOnWriteArrayList<Socket>()

    /**
     * Partition [iceServers] into STUN URLs and ready-to-use [TurnServerSpec]s, spinning up local
     * OS-TLS loopback proxies for any `turns:` endpoints.
     */
    fun prepare(iceServers: List<IceServerSpec>): Pair<List<String>, List<TurnServerSpec>> {
        val stunUrls = mutableListOf<String>()
        val turnSpecs = mutableListOf<TurnServerSpec>()
        for (server in iceServers) {
            for (rawUrl in server.urls) {
                val url = rawUrl.trim()
                when {
                    url.startsWith("stun:", ignoreCase = true) ||
                        url.startsWith("stuns:", ignoreCase = true) -> stunUrls.add(url)
                    url.startsWith("turn:", ignoreCase = true) -> {
                        turnSpecs.add(TurnServerSpec(url, server.username, server.password))
                    }
                    url.startsWith("turns:", ignoreCase = true) -> {
                        val bridged = startTlsTunnel(url, server.hostname)
                        if (bridged != null) {
                            turnSpecs.add(TurnServerSpec(bridged, server.username, server.password))
                        }
                    }
                }
            }
        }
        return stunUrls to turnSpecs
    }

    /** Shut down all local proxy listeners and upstream TLS sockets (idempotent). */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        serverSockets.forEach { runCatching { it.close() } }
        serverSockets.clear()
        activeSockets.forEach { runCatching { it.close() } }
        activeSockets.clear()
    }

    private fun startTlsTunnel(turnsUrl: String, sniHostname: String?): String? {
        if (closed.get()) return null
        val target = parseTurnsHostPort(turnsUrl) ?: return null
        val sniHost = sniHostname?.takeIf { it.isNotBlank() } ?: target.first
        return try {
            val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
            serverSockets.add(server)
            val localPort = server.localPort
            Thread(
                { runAcceptLoop(server, target.first, target.second, sniHost) },
                "turn-tls-proxy-$localPort",
            ).apply {
                isDaemon = true
                start()
            }
            "turn:127.0.0.1:$localPort?transport=tcp"
        } catch (expected: Throwable) {
            Log.status(TAG, "failed to open local TURNS proxy for $turnsUrl", expected)
            null
        }
    }

    private fun runAcceptLoop(server: ServerSocket, host: String, port: Int, sniHost: String) {
        try {
            while (!closed.get() && !server.isClosed) {
                val local = server.accept()
                activeSockets.add(local)
                Thread({ bridgeConnection(local, host, port, sniHost) }, "turn-tls-conn").apply {
                    isDaemon = true
                    start()
                }
            }
        } catch (_: Throwable) {
            // Expected when close() closes the ServerSocket.
        }
    }

    private fun bridgeConnection(local: Socket, host: String, port: Int, sniHost: String) {
        var tlsSocket: SSLSocket? = null
        try {
            local.tcpNoDelay = true
            val factory = sslSocketFactoryProvider()
                ?: (SSLSocketFactory.getDefault() as SSLSocketFactory)
            val raw = Socket()
            raw.tcpNoDelay = true
            raw.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            val ssl = factory.createSocket(raw, sniHost, port, true) as SSLSocket
            val params = ssl.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            if (!isIpLiteral(sniHost)) {
                params.serverNames = listOf(SNIHostName(sniHost))
            }
            ssl.sslParameters = params
            ssl.startHandshake()
            tlsSocket = ssl
            activeSockets.add(ssl)

            val downstream = Thread(
                { copyStream(ssl.inputStream, local.outputStream) },
                "turn-tls-down",
            ).apply {
                isDaemon = true
                start()
            }
            copyStream(local.inputStream, ssl.outputStream)
            runCatching { downstream.join(JOIN_TIMEOUT_MS) }
        } catch (expected: Throwable) {
            if (!closed.get()) {
                Log.status(TAG, "TURNS TLS bridge to $host:$port (SNI=$sniHost) ended", expected)
            }
        } finally {
            runCatching { tlsSocket?.close() }
            runCatching { local.close() }
        }
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buf = ByteArray(COPY_BUFFER_BYTES)
        try {
            while (!closed.get()) {
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Throwable) {
            // Socket closed.
        }
    }

    companion object {
        private const val TAG = "TurnTlsProxy"
        private const val DEFAULT_TURNS_PORT = 5349
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val JOIN_TIMEOUT_MS = 500L
        private const val COPY_BUFFER_BYTES = 4_096

        /** Parse `turns:host:port[?transport=tcp]` or `turns:[ipv6]:port` into `(host, port)`. */
        fun parseTurnsHostPort(url: String): Pair<String, Int>? {
            val rest = url.trim().removePrefix("turns:").removePrefix("TURNS:").trimStart('/')
            val authority = rest.substringBefore('?').trim()
            if (authority.isEmpty()) return null
            if (authority.startsWith('[')) {
                val close = authority.indexOf(']')
                if (close < 0) return null
                val host = authority.substring(1, close)
                val portStr = authority.substring(close + 1).removePrefix(":")
                val port = if (portStr.isEmpty()) DEFAULT_TURNS_PORT else portStr.toIntOrNull() ?: return null
                return host to port
            }
            val colon = authority.lastIndexOf(':')
            return if (colon > 0) {
                val host = authority.substring(0, colon)
                val port = authority.substring(colon + 1).toIntOrNull() ?: return null
                host to port
            } else {
                authority to DEFAULT_TURNS_PORT
            }
        }

        private fun isIpLiteral(host: String): Boolean =
            host.contains(':') || host.all { it.isDigit() || it == '.' }
    }
}
