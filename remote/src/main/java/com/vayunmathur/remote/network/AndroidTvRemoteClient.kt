package com.vayunmathur.remote.network

import com.vayunmathur.library.log.Log
import com.vayunmathur.remote.domain.ProtoWire
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.TvImeState
import com.vayunmathur.remote.domain.TvKeyCode
import com.vayunmathur.remote.domain.TvVolumeState
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket

/** Live events emitted by an open [AndroidTvRemoteClient] session. */
internal sealed interface RemoteSessionEvent {
    data object Ready : RemoteSessionEvent

    data class PowerChanged(
        val poweredOn: Boolean,
    ) : RemoteSessionEvent

    data class VolumeChanged(
        val volume: TvVolumeState,
    ) : RemoteSessionEvent

    data class ImeUpdated(
        val appPackage: String,
        val ime: TvImeState,
    ) : RemoteSessionEvent

    data class KeyboardRequested(
        val label: String,
        val value: String,
        val fieldCounter: Int,
    ) : RemoteSessionEvent
}

/** Terminal reason why [AndroidTvRemoteClient.runLoop] ended. */
internal enum class RemoteDisconnectReason {
    CLOSED_BY_CALLER,
    NETWORK_ERROR,
    PAIRING_REQUIRED,
    CERT_MISMATCH,
}

/**
 * Single mTLS remote control session to a paired Google TV / Android TV (port 6466).
 *
 * Handles the `RemoteConfigure` / `RemoteSetActive` handshake, replies immediately to
 * `RemotePingRequest` keepalives, emits TV state updates, and serializes outgoing commands.
 */
internal class AndroidTvRemoteClient(
    private val identity: ClientIdentity,
    private val deviceInfo: RemoteProtocol.DeviceInfo,
) {
    private val writeLock = Any()

    @Volatile
    private var socket: SSLSocket? = null

    @Volatile
    private var output: OutputStream? = null

    @Volatile
    private var closedByCaller = false

    /**
     * Connects to [host]:[port] pinning [expectedCertSha256Hex] and blocks reading messages
     * until closed or disconnected. Call only from a dedicated I/O dispatcher.
     */
    fun runLoop(
        host: String,
        port: Int,
        expectedCertSha256Hex: String,
        onEvent: (RemoteSessionEvent) -> Unit,
    ): RemoteDisconnectReason {
        closedByCaller = false
        val sslContext = identity.sslContext(ClientIdentity.pinnedTrustManager(expectedCertSha256Hex))
        val sslSocket = sslContext.socketFactory.createSocket() as SSLSocket
        socket = sslSocket
        var readyEmitted = false
        try {
            sslSocket.soTimeout = READ_TIMEOUT_MS
            sslSocket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            sslSocket.startHandshake()
            val input = sslSocket.inputStream
            val out = sslSocket.outputStream
            output = out

            while (!closedByCaller) {
                val frame = ProtoWire.readFrame(input) ?: break
                val msg = RemoteProtocol.decode(frame)
                readyEmitted = handleIncoming(msg, out, readyEmitted, onEvent)
            }
            return if (closedByCaller) {
                RemoteDisconnectReason.CLOSED_BY_CALLER
            } else if (!readyEmitted) {
                RemoteDisconnectReason.PAIRING_REQUIRED
            } else {
                RemoteDisconnectReason.NETWORK_ERROR
            }
        } catch (e: CertMismatchException) {
            Log.status("AndroidTvRemoteClient", "TV certificate pin mismatch", e)
            return RemoteDisconnectReason.CERT_MISMATCH
        } catch (e: SSLHandshakeException) {
            return classifySslFailure(e)
        } catch (e: SSLException) {
            return if (closedByCaller) RemoteDisconnectReason.CLOSED_BY_CALLER else classifySslFailure(e)
        } catch (_: IOException) {
            return if (closedByCaller) {
                RemoteDisconnectReason.CLOSED_BY_CALLER
            } else {
                RemoteDisconnectReason.NETWORK_ERROR
            }
        } finally {
            output = null
            socket = null
            runCatching { sslSocket.close() }
        }
    }

    fun sendKey(
        keyCode: Int,
        direction: RemoteProtocol.KeyDirection = RemoteProtocol.KeyDirection.SHORT,
    ): Boolean = sendMessage(RemoteProtocol.Message.KeyInject(keyCode, direction))

    fun sendText(
        text: String,
        ime: TvImeState,
    ): Boolean {
        if (text.isEmpty()) return true
        if (ime.hasActiveField) {
            val edit =
                RemoteProtocol.EditInfo(
                    insert = 1,
                    start = ime.fieldValue.length,
                    end = ime.fieldValue.length,
                    value = text,
                )
            return sendMessage(
                RemoteProtocol.Message.ImeBatchEdit(
                    imeCounter = ime.imeCounter,
                    fieldCounter = ime.fieldCounter,
                    edits = listOf(edit),
                ),
            )
        }
        var sentAny = false
        for (ch in text) {
            val code = TvKeyCode.keyCodeForAscii(ch) ?: continue
            if (!sendKey(code, RemoteProtocol.KeyDirection.SHORT)) return false
            sentAny = true
        }
        return sentAny
    }

    fun launchApp(appLink: String): Boolean {
        val trimmed = appLink.trim()
        if (trimmed.isEmpty()) return false
        return sendMessage(RemoteProtocol.Message.AppLinkLaunchRequest(trimmed))
    }

    fun close() {
        closedByCaller = true
        val s = socket
        socket = null
        output = null
        if (s != null) runCatching { s.close() }
    }

    private fun handleIncoming(
        msg: RemoteProtocol.Message,
        out: OutputStream,
        readyEmitted: Boolean,
        onEvent: (RemoteSessionEvent) -> Unit,
    ): Boolean {
        var isReady = readyEmitted
        when (msg) {
            is RemoteProtocol.Message.Configure -> {
                val negotiated = negotiateFeatures(msg.code1)
                writeFrameLocked(out, RemoteProtocol.Message.Configure(negotiated, deviceInfo))
            }
            is RemoteProtocol.Message.SetActive -> {
                val negotiated = negotiateFeatures(msg.active)
                writeFrameLocked(out, RemoteProtocol.Message.SetActive(negotiated))
                if (!isReady) {
                    isReady = true
                    onEvent(RemoteSessionEvent.Ready)
                }
            }
            is RemoteProtocol.Message.PingRequest ->
                writeFrameLocked(out, RemoteProtocol.Message.PingResponse(msg.val1))
            is RemoteProtocol.Message.Start ->
                onEvent(RemoteSessionEvent.PowerChanged(msg.started))
            is RemoteProtocol.Message.SetVolumeLevel ->
                onEvent(
                    RemoteSessionEvent.VolumeChanged(
                        TvVolumeState(
                            level = msg.volumeLevel,
                            max = msg.volumeMax,
                            muted = msg.volumeMuted,
                            known = msg.volumeMax > 0,
                        ),
                    ),
                )
            is RemoteProtocol.Message.ImeKeyInject ->
                onEvent(
                    RemoteSessionEvent.ImeUpdated(
                        appPackage = msg.appPackage,
                        ime =
                            TvImeState(
                                imeCounter = msg.imeCounter,
                                fieldCounter = msg.textFieldStatus.counterField,
                                fieldLabel = msg.textFieldStatus.label,
                                fieldValue = msg.textFieldStatus.value,
                                keyboardRequested = false,
                            ),
                    ),
                )
            is RemoteProtocol.Message.ImeShowRequest ->
                onEvent(
                    RemoteSessionEvent.KeyboardRequested(
                        label = msg.textFieldStatus.label,
                        value = msg.textFieldStatus.value,
                        fieldCounter = msg.textFieldStatus.counterField,
                    ),
                )
            else -> Unit
        }
        return isReady
    }

    private fun negotiateFeatures(peerMask: Int): Int {
        val intersected = peerMask and RemoteProtocol.SUPPORTED_FEATURES
        return if (intersected != 0) intersected else RemoteProtocol.SUPPORTED_FEATURES
    }

    private fun sendMessage(message: RemoteProtocol.Message): Boolean {
        val out = output ?: return false
        return try {
            writeFrameLocked(out, message)
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun writeFrameLocked(
        out: OutputStream,
        message: RemoteProtocol.Message,
    ) {
        synchronized(writeLock) {
            ProtoWire.writeFrame(out, RemoteProtocol.encode(message))
        }
    }

    private fun classifySslFailure(err: Throwable): RemoteDisconnectReason {
        var cursor: Throwable? = err
        while (cursor != null) {
            if (cursor is CertMismatchException) return RemoteDisconnectReason.CERT_MISMATCH
            if (cursor is CertificateException) return RemoteDisconnectReason.CERT_MISMATCH
            cursor = cursor.cause
        }
        val msg = err.message.orEmpty().lowercase()
        return if (
            msg.contains("certificate") ||
            msg.contains("bad_cert") ||
            msg.contains("handshake")
        ) {
            RemoteDisconnectReason.PAIRING_REQUIRED
        } else {
            RemoteDisconnectReason.NETWORK_ERROR
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 6_000
        const val READ_TIMEOUT_MS = 25_000
    }
}
