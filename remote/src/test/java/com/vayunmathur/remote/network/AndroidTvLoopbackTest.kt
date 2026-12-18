package com.vayunmathur.remote.network

import com.vayunmathur.remote.domain.PairingProtocol
import com.vayunmathur.remote.domain.ProtoWire
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.TvImeState
import com.vayunmathur.remote.domain.TvKeyCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.OutputStream
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/**
 * End-to-end mTLS loopback tests proving our RSA-2048 X.509 identity, certificate pinning,
 * Polo SHA-256 pairing exchange, and Android TV Remote v2 session work over real TLS sockets.
 */
class AndroidTvLoopbackTest {
    @Test
    fun `pairing completes end-to-end over TLS and pins server certificate`() {
        val tvIdentity = ClientIdentity.generate("Fake Google TV")
        val phoneIdentity = ClientIdentity.generate("Pixel 9")
        val expectedSha256 = ClientIdentity.sha256Hex(tvIdentity.certificate)
        val (expectedDigest, tvCode) = buildExpectedPairingSecret(phoneIdentity, tvIdentity)

        val serverSocket = openLoopbackServer(tvIdentity, needClientAuth = false)
        val serverThread = startFakePairingServer(serverSocket, expectedDigest)

        val client = AndroidTvPairingClient(phoneIdentity, "Pixel 9")
        assertEquals("Living Room TV", client.openAndRequestCode("127.0.0.1", serverSocket.localPort))
        assertEquals(PairingSubmitResult.BadCode, client.submitCode("000000"))

        val result = client.submitCode(tvCode)
        assertTrue(result is PairingSubmitResult.Success)
        val completion = (result as PairingSubmitResult.Success).completion
        assertEquals("Living Room TV", completion.serverName)
        assertEquals(expectedSha256, completion.serverCertSha256Hex)
        serverThread.join(5_000)
    }

    @Test
    fun `remote session exchanges configure ping keys volume ime and app launch`() {
        val tvIdentity = ClientIdentity.generate("Fake Google TV")
        val phoneIdentity = ClientIdentity.generate("Pixel 9")
        val tvPin = ClientIdentity.sha256Hex(tvIdentity.certificate)

        val serverSocket = openLoopbackServer(tvIdentity, needClientAuth = true)
        val serverReceived = CopyOnWriteArrayList<RemoteProtocol.Message>()
        val allCommandsReceived = CountDownLatch(4)
        val serverThread = startFakeRemoteServer(serverSocket, phoneIdentity, serverReceived, allCommandsReceived)

        val readyLatch = CountDownLatch(1)
        val imeLatch = CountDownLatch(1)
        val events = CopyOnWriteArrayList<RemoteSessionEvent>()
        val client = AndroidTvRemoteClient(phoneIdentity, RemoteProtocol.DeviceInfo("Pixel 9", "Google"))

        val clientThread =
            thread {
                client.runLoop("127.0.0.1", serverSocket.localPort, tvPin) { ev ->
                    events += ev
                    if (ev is RemoteSessionEvent.Ready) readyLatch.countDown()
                    if (ev is RemoteSessionEvent.ImeUpdated) imeLatch.countDown()
                }
            }

        assertTrue(readyLatch.await(5, TimeUnit.SECONDS))
        assertTrue(imeLatch.await(5, TimeUnit.SECONDS))
        assertTrue(client.sendKey(TvKeyCode.DPAD_CENTER))
        assertTrue(client.sendText("nature 4k", TvImeState(imeCounter = 3, fieldCounter = 1)))
        assertTrue(client.launchApp("https://www.youtube.com"))
        assertTrue(allCommandsReceived.await(5, TimeUnit.SECONDS))
        client.close()
        clientThread.join(5_000)
        serverThread.join(5_000)

        assertTrue(serverReceived.any { it == RemoteProtocol.Message.PingResponse(77) })
        assertTrue(serverReceived.any { it == RemoteProtocol.Message.KeyInject(TvKeyCode.DPAD_CENTER) })
        assertTrue(
            serverReceived.any {
                it is RemoteProtocol.Message.ImeBatchEdit &&
                    it.edits.first().value == "nature 4k"
            },
        )
        assertTrue(serverReceived.any { it == RemoteProtocol.Message.AppLinkLaunchRequest("https://www.youtube.com") })
        assertTrue(events.any { it is RemoteSessionEvent.VolumeChanged && it.volume.level == 12 })
    }

    @Test
    fun `remote session detects certificate pin mismatch`() {
        val tvIdentity = ClientIdentity.generate("Rotated TV")
        val phoneIdentity = ClientIdentity.generate("Pixel 9")
        val serverSocket = openLoopbackServer(tvIdentity, needClientAuth = false)
        val serverThread =
            thread {
                serverSocket.use { ss -> runCatching { (ss.accept() as SSLSocket).use { it.startHandshake() } } }
            }

        val client = AndroidTvRemoteClient(phoneIdentity, RemoteProtocol.DeviceInfo("Pixel 9", "Google"))
        val reason = client.runLoop("127.0.0.1", serverSocket.localPort, "0".repeat(64)) {}
        serverThread.join(5_000)
        assertEquals(RemoteDisconnectReason.CERT_MISMATCH, reason)
    }

    private fun openLoopbackServer(
        tvIdentity: ClientIdentity,
        needClientAuth: Boolean,
    ): SSLServerSocket {
        val ctx = tvIdentity.sslContext(ClientIdentity.pairingTrustManager {})
        return (ctx.serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply {
            if (needClientAuth) this.needClientAuth = true else this.wantClientAuth = true
        }
    }

    private fun buildExpectedPairingSecret(
        phoneIdentity: ClientIdentity,
        tvIdentity: ClientIdentity,
    ): Pair<ByteArray, String> {
        val nonce = byteArrayOf(0x4B, 0x2C)
        val phonePub = phoneIdentity.certificate.publicKey as RSAPublicKey
        val tvPub = tvIdentity.certificate.publicKey as RSAPublicKey
        val digest =
            MessageDigest.getInstance("SHA-256").run {
                update(PairingProtocol.run { phonePub.modulus.toUnsignedBytes() })
                update(PairingProtocol.run { phonePub.publicExponent.toUnsignedBytes() })
                update(PairingProtocol.run { tvPub.modulus.toUnsignedBytes() })
                update(PairingProtocol.run { tvPub.publicExponent.toUnsignedBytes() })
                update(nonce)
                digest()
            }
        val code =
            "%02X%02X%02X".format(
                Locale.US,
                digest[0].toInt() and 0xFF,
                nonce[0].toInt() and 0xFF,
                nonce[1].toInt() and 0xFF,
            )
        return digest to code
    }

    private fun startFakePairingServer(
        serverSocket: SSLServerSocket,
        expectedDigest: ByteArray,
    ): Thread =
        thread {
            serverSocket.use { ss ->
                (ss.accept() as SSLSocket).use { sock ->
                    val inp = sock.inputStream
                    val out = sock.outputStream
                    ProtoWire.readFrame(inp)!!
                    writePairing(out, PairingProtocol.Payload.PairingRequestAck("Living Room TV"))
                    val opt = PairingProtocol.decode(ProtoWire.readFrame(inp)!!)
                    ProtoWire.writeFrame(out, PairingProtocol.encode(opt))
                    ProtoWire.readFrame(inp)!!
                    writePairing(out, PairingProtocol.Payload.PairingConfigurationAck)
                    val sec = PairingProtocol.decode(ProtoWire.readFrame(inp)!!)
                    val received = (sec.payload as PairingProtocol.Payload.PairingSecret).secret
                    val status =
                        if (received.contentEquals(expectedDigest)) {
                            PairingProtocol.STATUS_OK
                        } else {
                            PairingProtocol.STATUS_BAD_SECRET
                        }
                    writePairing(out, PairingProtocol.Payload.PairingSecretAck(expectedDigest), status)
                }
            }
        }

    private fun writePairing(
        out: OutputStream,
        payload: PairingProtocol.Payload,
        status: Int = PairingProtocol.STATUS_OK,
    ) {
        ProtoWire.writeFrame(out, PairingProtocol.encode(PairingProtocol.Message(status = status, payload = payload)))
    }

    private fun startFakeRemoteServer(
        serverSocket: SSLServerSocket,
        phoneIdentity: ClientIdentity,
        serverReceived: CopyOnWriteArrayList<RemoteProtocol.Message>,
        allCommandsReceived: CountDownLatch,
    ): Thread =
        thread {
            serverSocket.use { ss ->
                (ss.accept() as SSLSocket).use { sock ->
                    sock.startHandshake()
                    val peerCert = sock.session.peerCertificates.first() as X509Certificate
                    assertEquals(
                        ClientIdentity.sha256Hex(phoneIdentity.certificate),
                        ClientIdentity.sha256Hex(peerCert),
                    )
                    val inp = sock.inputStream
                    val out = sock.outputStream
                    sendRemote(
                        out,
                        RemoteProtocol.Message.Configure(
                            RemoteProtocol.SUPPORTED_FEATURES,
                            RemoteProtocol.DeviceInfo("Chromecast", "Google"),
                        ),
                    )
                    assertTrue(RemoteProtocol.decode(ProtoWire.readFrame(inp)!!) is RemoteProtocol.Message.Configure)
                    sendRemote(out, RemoteProtocol.Message.SetActive(RemoteProtocol.SUPPORTED_FEATURES))
                    assertTrue(RemoteProtocol.decode(ProtoWire.readFrame(inp)!!) is RemoteProtocol.Message.SetActive)
                    sendInitialTvStatus(out)
                    while (allCommandsReceived.count > 0) {
                        val frame = ProtoWire.readFrame(inp) ?: break
                        serverReceived += RemoteProtocol.decode(frame)
                        allCommandsReceived.countDown()
                    }
                }
            }
        }

    private fun sendInitialTvStatus(out: OutputStream) {
        sendRemote(out, RemoteProtocol.Message.Start(true))
        sendRemote(
            out,
            RemoteProtocol.Message.SetVolumeLevel("TV", volumeMax = 25, volumeLevel = 12, volumeMuted = false),
        )
        sendRemote(
            out,
            RemoteProtocol.Message.ImeKeyInject(
                imeCounter = 3,
                appPackage = "com.google.android.youtube.tv",
                textFieldStatus = RemoteProtocol.TextFieldStatus(counterField = 1, value = "", label = "Search"),
            ),
        )
        sendRemote(out, RemoteProtocol.Message.PingRequest(val1 = 77))
    }

    private fun sendRemote(
        out: OutputStream,
        msg: RemoteProtocol.Message,
    ) {
        ProtoWire.writeFrame(out, RemoteProtocol.encode(msg))
    }
}
