package com.vayunmathur.auto.network

import com.vayunmathur.library.log.Log
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Listens for a head unit on the port the Desktop Head Unit uses.
 *
 * The DHU runs on a workstation and reaches the phone through
 * `adb forward tcp:5277 tcp:5277`, so the phone is the one listening. That is the same
 * direction as the rest of GAL, where the phone is the TLS server and the head unit
 * connects to it.
 *
 * Bound strictly to loopback: the only thing that should reach this is an adb forward,
 * and binding the wildcard address would expose the projection socket to the local network.
 */
class HeadUnitServer(
    private val port: Int = DHU_PORT,
) : Closeable {
    private val lock = Any()
    private var server: ServerSocket? = null

    /**
     * Blocks until a head unit connects.
     *
     * [shouldAbort] is checked under the same lock as [close] right before
     * binding/accepting so a concurrent wakeup or shutdown never loses its
     * close signal between checking external state and entering `accept()`.
     */
    fun accept(shouldAbort: () -> Boolean = { false }): Socket {
        val socket =
            synchronized(lock) {
                if (shouldAbort()) throw IOException("accept aborted before listen")
                server ?: (tryIpv4Loopback() ?: bindLoopbackFallback()).also {
                    server = it
                    Log.status(TAG, "listening for a head unit on ${it.inetAddress.hostAddress}:$port")
                }
            }
        val accepted = socket.accept()
        var handedOff = false
        try {
            // Projection is latency-sensitive and its writes are small and frequent; Nagle
            // would coalesce frames and add a visible stutter.
            accepted.tcpNoDelay = true
            Log.status(TAG, "head unit connected from ${accepted.remoteSocketAddress}")
            handedOff = true
            return accepted
        } finally {
            if (!handedOff) {
                runCatching { accepted.close() }
            }
        }
    }

    override fun close() {
        val toClose =
            synchronized(lock) {
                server.also { server = null }
            }
        runCatching { toClose?.close() }
    }

    private fun tryIpv4Loopback(): ServerSocket? =
        runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName(IPV4_LOOPBACK), port), BACKLOG)
            }
        }.getOrNull()

    private fun bindLoopbackFallback(): ServerSocket =
        ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getLoopbackAddress(), port), BACKLOG)
            Log.status(TAG, "IPv4 loopback bind failed; listening on system loopback instead")
        }

    /** Constants for [HeadUnitServer], including the Desktop Head Unit port. */
    companion object {
        /** The port the Desktop Head Unit expects to be forwarded to. */
        const val DHU_PORT = 5277

        private const val TAG = "MaAuto.Server"
        private const val BACKLOG = 1

        /** Explicit IPv4 loopback: `getLoopbackAddress()` yields IPv6 `::1` on ART. */
        private const val IPV4_LOOPBACK = "127.0.0.1"
    }
}
