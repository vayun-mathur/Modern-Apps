package com.vayunmathur.share.network.airdrop

import com.vayunmathur.share.domain.airdrop.AirDropMessages
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.OutputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

private const val CONNECT_TIMEOUT_MS = 5_000

/**
 * One HTTPS connection to an AirDrop receiver, reused for Discover → Ask → Upload.
 *
 * [socketFactory] comes from the selected link, so traffic is pinned to `mosey0` when the
 * peer was found there rather than leaking out over Wi-Fi.
 */
class AirDropHttpClient(
    private val address: InetAddress,
    private val port: Int,
    private val socketFactory: SocketFactory,
    private val readTimeoutMs: Int,
) : AutoCloseable {

    private val tls: SSLSocketFactory = AirDropTls.clientContext().socketFactory
    private var socket: SSLSocket? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null

    /** `Host` exactly as Mosey writes it, with IPv6 bracketed (`cce.z`). */
    private val hostHeader: String
        get() {
            val host = (address as? Inet6Address)?.let {
                "[${it.hostAddress?.substringBefore('%')}]"
            } ?: address.hostAddress
            return "$host:$port"
        }

    @Suppress("TooGenericExceptionCaught")
    private fun connection(): Pair<BufferedInputStream, BufferedOutputStream> {
        val existingInput = input
        val existingOutput = output
        if (socket?.isClosed == false && existingInput != null && existingOutput != null) {
            return existingInput to existingOutput
        }
        val raw: Socket = socketFactory.createSocket()
        var ssl: SSLSocket? = null
        try {
            raw.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
            val wrapped = tls.createSocket(raw, address.hostAddress, port, true) as SSLSocket
            ssl = wrapped
            wrapped.enabledProtocols = AirDropTls.PROTOCOLS.filter { it in wrapped.supportedProtocols }.toTypedArray()
            wrapped.soTimeout = readTimeoutMs
            wrapped.startHandshake()
            val inp = BufferedInputStream(wrapped.inputStream)
            val out = BufferedOutputStream(wrapped.outputStream)
            socket = wrapped
            input = inp
            output = out
            return inp to out
        } catch (e: Exception) {
            runCatching { ssl?.close() }
            runCatching { raw.close() }
            throw e
        }
    }

    fun postPlist(path: String, body: ByteArray, keepAlive: Boolean = true): AirDropHttp.Response {
        var ok = false
        try {
            val (inp, out) = connection()
            AirDropHttp.writeRequestHead(
                out,
                "POST",
                path,
                listOf(
                    "Host" to hostHeader,
                    "Content-Type" to AirDropMessages.CONTENT_TYPE_PLIST,
                    "Connection" to if (keepAlive) "keep-alive" else "close",
                    "Accept" to "*/*",
                    "User-Agent" to AirDropMessages.USER_AGENT,
                    "Accept-Language" to "en-us",
                    "Accept-Encoding" to "gzip, deflate",
                    "Content-Length" to body.size.toString(),
                ),
            )
            out.write(body)
            out.flush()
            val response = AirDropHttp.readResponse(inp)
            val serverClosed = response.headers["connection"]?.equals("close", ignoreCase = true) == true
            if (!keepAlive || serverClosed) close()
            ok = true
            return response
        } finally {
            if (!ok) close()
        }
    }

    /** Streams an `/Upload` body through [writeBody] using chunked transfer encoding. */
    fun upload(
        contentType: String,
        totalBytes: Long,
        transferId: String?,
        writeBody: (OutputStream) -> Unit,
    ): AirDropHttp.Response {
        var ok = false
        try {
            val (inp, out) = connection()
            val headers = buildList {
                add("Host" to hostHeader)
                add("Content-Type" to contentType)
                add("Connection" to "keep-alive")
                add("User-Agent" to AirDropMessages.USER_AGENT)
                add("TotalBytes" to totalBytes.toString())
                add("Transfer-Encoding" to "chunked")
                add("Accept-Encoding" to "identity")
                transferId?.let { add("TransferID" to it) }
            }
            AirDropHttp.writeRequestHead(out, "POST", "/Upload", headers)
            val chunked = AirDropHttp.ChunkedOutputStream(out)
            writeBody(chunked)
            chunked.finish()
            val response = AirDropHttp.readResponse(inp)
            if (response.headers["connection"]?.equals("close", ignoreCase = true) == true) close()
            ok = true
            return response
        } finally {
            if (!ok) close()
        }
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }
}
