package com.vayunmathur.remote.network

import com.vayunmathur.remote.domain.PairingProtocol
import com.vayunmathur.remote.domain.ProtoWire
import java.io.IOException
import java.net.InetSocketAddress
import java.security.GeneralSecurityException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLSocket

/** Result of a completed Android TV Remote Protocol v2 pairing exchange. */
internal data class PairingCompletion(
    val serverName: String,
    val serverCertSha256Hex: String,
)

/** Outcome of submitting the user-entered 6-character hex code. */
internal sealed interface PairingSubmitResult {
    data class Success(
        val completion: PairingCompletion,
    ) : PairingSubmitResult

    data object BadCode : PairingSubmitResult

    data class Failed(
        val message: String,
    ) : PairingSubmitResult
}

/**
 * Live TLS pairing session against a Google TV / Android TV on port 6467.
 *
 * Call [openAndRequestCode] first so the TV displays its 6-character hex PIN; keep the
 * session open until the user submits the code via [submitCode] or cancels via [close].
 */
internal class AndroidTvPairingClient(
    private val identity: ClientIdentity,
    private val clientName: String,
) {
    private var socket: SSLSocket? = null
    private var serverCert: X509Certificate? = null
    private var serverName: String = ""

    /** Opens TLS to [host]:[pairingPort] and advances the handshake until the TV shows the PIN. */
    fun openAndRequestCode(
        host: String,
        pairingPort: Int,
    ): String {
        close()
        val capturedCert = AtomicReference<X509Certificate?>(null)
        val sslContext = identity.sslContext(ClientIdentity.pairingTrustManager { capturedCert.set(it) })
        val sslSocket = sslContext.socketFactory.createSocket() as SSLSocket
        try {
            sslSocket.soTimeout = HANDSHAKE_TIMEOUT_MS
            sslSocket.connect(InetSocketAddress(host, pairingPort), CONNECT_TIMEOUT_MS)
            sslSocket.startHandshake()
            val peerCert = peerCertificateOf(sslSocket, capturedCert)
            val ackName = exchangePairingSetup(sslSocket.inputStream, sslSocket.outputStream)
            sslSocket.soTimeout = USER_ENTRY_TIMEOUT_MS
            socket = sslSocket
            serverCert = peerCert
            serverName = ackName
            return ackName
        } catch (e: IOException) {
            runCatching { sslSocket.close() }
            throw e
        } catch (e: GeneralSecurityException) {
            runCatching { sslSocket.close() }
            throw IOException("TLS handshake failed", e)
        }
    }

    private fun peerCertificateOf(
        sslSocket: SSLSocket,
        capturedCert: AtomicReference<X509Certificate?>,
    ): X509Certificate =
        capturedCert.get()
            ?: (sslSocket.session.peerCertificates.firstOrNull() as? X509Certificate)
            ?: throw IOException("TV presented no X.509 certificate")

    private fun exchangePairingSetup(
        input: java.io.InputStream,
        output: java.io.OutputStream,
    ): String {
        writeMessage(
            output,
            PairingProtocol.Message(
                payload =
                    PairingProtocol.Payload.PairingRequest(
                        serviceName = PairingProtocol.SERVICE_NAME,
                        clientName = clientName,
                    ),
            ),
        )
        val reqAck = readOkMessage(input, "pairing request")
        val ackName =
            (reqAck.payload as? PairingProtocol.Payload.PairingRequestAck)?.serverName.orEmpty()

        val hexEncoding = PairingProtocol.Encoding()
        writeMessage(
            output,
            PairingProtocol.Message(
                payload =
                    PairingProtocol.Payload.PairingOption(
                        inputEncodings = listOf(hexEncoding),
                        preferredRole = PairingProtocol.ROLE_TYPE_INPUT,
                    ),
            ),
        )
        readOkMessage(input, "pairing option")

        writeMessage(
            output,
            PairingProtocol.Message(
                payload =
                    PairingProtocol.Payload.PairingConfiguration(
                        encoding = hexEncoding,
                        clientRole = PairingProtocol.ROLE_TYPE_INPUT,
                    ),
            ),
        )
        readOkMessage(input, "pairing configuration")
        return ackName
    }

    /** Verifies [rawCode] locally against both RSA keys and completes `PairingSecret`. */
    fun submitCode(rawCode: String): PairingSubmitResult {
        val sslSocket = socket ?: return PairingSubmitResult.Failed("Pairing session closed")
        val tvCert = serverCert ?: return PairingSubmitResult.Failed("Missing TV certificate")
        val clientKey =
            identity.certificate.publicKey as? RSAPublicKey
                ?: return PairingSubmitResult.Failed("Client certificate is not RSA")
        val serverKey =
            tvCert.publicKey as? RSAPublicKey
                ?: return PairingSubmitResult.Failed("TV certificate is not RSA")

        val secret =
            when (
                val res =
                    PairingProtocol.computeSecret(
                        clientModulus = clientKey.modulus,
                        clientExponent = clientKey.publicExponent,
                        serverModulus = serverKey.modulus,
                        serverExponent = serverKey.publicExponent,
                        rawCode = rawCode,
                    )
            ) {
                is PairingProtocol.SecretResult.Valid -> res.secret
                PairingProtocol.SecretResult.InvalidFormat,
                PairingProtocol.SecretResult.CheckByteMismatch,
                -> return PairingSubmitResult.BadCode
            }

        return try {
            sslSocket.soTimeout = HANDSHAKE_TIMEOUT_MS
            writeMessage(
                sslSocket.outputStream,
                PairingProtocol.Message(
                    payload = PairingProtocol.Payload.PairingSecret(secret),
                ),
            )
            val reply = readMessage(sslSocket.inputStream)
            when (reply.status) {
                PairingProtocol.STATUS_OK -> {
                    val completion =
                        PairingCompletion(
                            serverName = serverName,
                            serverCertSha256Hex = ClientIdentity.sha256Hex(tvCert),
                        )
                    close()
                    PairingSubmitResult.Success(completion)
                }
                PairingProtocol.STATUS_BAD_SECRET -> PairingSubmitResult.BadCode
                else -> PairingSubmitResult.Failed("TV rejected pairing (status ${reply.status})")
            }
        } catch (e: IOException) {
            PairingSubmitResult.Failed(e.message ?: "Connection lost during verification")
        }
    }

    fun close() {
        val s = socket
        socket = null
        serverCert = null
        if (s != null) runCatching { s.close() }
    }

    private fun writeMessage(
        output: java.io.OutputStream,
        msg: PairingProtocol.Message,
    ) {
        ProtoWire.writeFrame(output, PairingProtocol.encode(msg))
    }

    private fun readMessage(input: java.io.InputStream): PairingProtocol.Message {
        val frame = ProtoWire.readFrame(input) ?: throw IOException("TV closed pairing connection")
        return PairingProtocol.decode(frame)
    }

    private fun readOkMessage(
        input: java.io.InputStream,
        step: String,
    ): PairingProtocol.Message {
        val msg = readMessage(input)
        if (msg.status != PairingProtocol.STATUS_OK) {
            throw IOException("TV rejected $step (status ${msg.status})")
        }
        return msg
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 8_000
        const val HANDSHAKE_TIMEOUT_MS = 10_000
        const val USER_ENTRY_TIMEOUT_MS = 120_000
    }
}
