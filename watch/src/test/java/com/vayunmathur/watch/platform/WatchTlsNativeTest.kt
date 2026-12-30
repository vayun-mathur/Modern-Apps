package com.vayunmathur.watch.platform

import com.vayunmathur.watch.domain.bootstrap.AdbIdentity
import com.vayunmathur.watch.domain.bootstrap.SelfSignedCert
import com.vayunmathur.watch.platform.bootstrap.AdbTls
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.Socket
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WatchTlsNativeTest {
    @Test
    fun `mutual TLS 1_3 handshake and multi-record stream against JVM SSLServerSocket`() {
        assertTrue(WatchTlsNative.available, "libwatch_tls host library must load")

        val serverIdentity = AdbIdentity.generate()
        val serverCert = SelfSignedCert.create(serverIdentity.keyPair, "Test ADB Watch")
        val clientIdentity = AdbIdentity.generate()
        val clientCert = SelfSignedCert.create(clientIdentity.keyPair, "Test ADB Phone")

        val sslContext = buildServerSslContext(serverIdentity, serverCert, clientCert)
        val serverSocket =
            sslContext.serverSocketFactory.createServerSocket(0, 1, InetAddress.getLoopbackAddress()) as SSLServerSocket
        serverSocket.enabledProtocols = arrayOf("TLSv1.3")
        serverSocket.needClientAuth = true

        val clientToServerPayload = ByteArray(40_000) { i -> ((i * 31 + 7) and 0xff).toByte() }
        val serverToClientPayload = ByteArray(40_000) { i -> ((i * 17 + 13) and 0xff).toByte() }
        val serverObservedCert = AtomicReference<ByteArray?>()
        val serverObservedBytes = AtomicReference<ByteArray?>()
        val serverFailure = AtomicReference<Throwable?>()

        val serverThread =
            thread(name = "tls13-jvm-server") {
                try {
                    (serverSocket.accept() as SSLSocket).use { accepted ->
                        accepted.startHandshake()
                        val firstCert = accepted.session.peerCertificates.first()
                        serverObservedCert.set(firstCert.encoded)
                        serverObservedBytes.set(readExactly(accepted.inputStream, clientToServerPayload.size))
                        accepted.outputStream.write(serverToClientPayload)
                        accepted.outputStream.flush()
                    }
                } catch (t: Throwable) {
                    serverFailure.set(t)
                } finally {
                    runCatching { serverSocket.close() }
                }
            }

        Socket(InetAddress.getLoopbackAddress(), serverSocket.localPort).use { plain ->
            val session = AdbTls.openTlsSession(plain, "127.0.0.1", clientIdentity, clientCert)
            session.startHandshake()

            session.outputStream.write(clientToServerPayload)
            session.outputStream.flush()

            val received = readExactly(session.inputStream, serverToClientPayload.size)
            assertContentEquals(serverToClientPayload, received)

            // Idempotent close should not throw.
            session.close()
            session.close()
        }

        serverThread.join(10_000)
        serverFailure.get()?.let { throw AssertionError("Server thread failed", it) }
        assertContentEquals(clientCert.encoded, serverObservedCert.get())
        assertContentEquals(clientToServerPayload, serverObservedBytes.get())
    }

    @Test
    fun `JNI exportKeyingMaterial matches OpenSSL s_server byte-for-byte including NUL label`() {
        assertTrue(WatchTlsNative.available, "libwatch_tls host library must load")

        val tempDir = Files.createTempDirectory("watch-tls-jni-ekm")
        var serverProcess: Process? = null
        try {
            val label = "EXPERIMENTAL-adb-test"
            val keylogFile = tempDir.resolve("keylog.txt").toFile()
            val proc = startOpenSslExportServer(tempDir, label, keylogFile)
            serverProcess = proc

            val stdoutReader = BufferedReader(InputStreamReader(proc.inputStream))
            val port = awaitAcceptPort(stdoutReader)
            val (jniExperimentalEkm, jniAdbNulEkm, jniAdbNoNulEkm) = exportKeysOverJni(port, label)

            proc.outputStream.close()
            val opensslEkmHex = readKeyingMaterialHex(stdoutReader)
            proc.waitFor(5, TimeUnit.SECONDS)

            assertNotNull(opensslEkmHex, "openssl s_server must print Keying material")
            assertContentEquals(hexToBytes(opensslEkmHex), jniExperimentalEkm)

            val exporterSecretHex =
                keylogFile
                    .readLines()
                    .firstOrNull { it.startsWith("EXPORTER_SECRET ") }
                    ?.split(Regex("\\s+"))
                    ?.getOrNull(2)
            assertNotNull(exporterSecretHex, "keylog must contain EXPORTER_SECRET")
            val expectedAdbEkm =
                rfc8446ExportSha256(
                    exporterSecret = hexToBytes(exporterSecretHex),
                    label = AdbTls.EXPORT_LABEL.toByteArray(Charsets.UTF_8),
                    length = 64,
                )
            assertEquals(64, jniAdbNulEkm.size)
            assertContentEquals(expectedAdbEkm, jniAdbNulEkm)
            assertNotEquals(
                jniAdbNulEkm.contentToString(),
                jniAdbNoNulEkm.contentToString(),
                "Trailing NUL in adb-label must survive JNI intact",
            )
        } finally {
            serverProcess?.destroyForcibly()
            tempDir.toFile().deleteRecursively()
        }
    }

    private fun startOpenSslExportServer(
        tempDir: java.nio.file.Path,
        label: String,
        keylogFile: java.io.File,
    ): Process {
        val keyFile = tempDir.resolve("server.key").toFile()
        val certFile = tempDir.resolve("server.pem").toFile()
        runProcess(
            "openssl",
            "req",
            "-x509",
            "-newkey",
            "rsa:2048",
            "-nodes",
            "-keyout",
            keyFile.absolutePath,
            "-out",
            certFile.absolutePath,
            "-days",
            "1",
            "-subj",
            "/CN=watch-jni-test",
        )
        return ProcessBuilder(
            "openssl",
            "s_server",
            "-accept",
            "127.0.0.1:0",
            "-cert",
            certFile.absolutePath,
            "-key",
            keyFile.absolutePath,
            "-tls1_3",
            "-ciphersuites",
            "TLS_AES_128_GCM_SHA256",
            "-keymatexport",
            label,
            "-keymatexportlen",
            "64",
            "-keylogfile",
            keylogFile.absolutePath,
            "-naccept",
            "1",
        ).redirectErrorStream(false).start()
    }

    private fun exportKeysOverJni(
        port: Int,
        label: String,
    ): Triple<ByteArray, ByteArray, ByteArray> {
        val identity = AdbIdentity.generate()
        val cert = SelfSignedCert.create(identity.keyPair)
        Socket("127.0.0.1", port).use { plain ->
            val session = AdbTls.openTlsSession(plain, "127.0.0.1", identity, cert)
            session.startHandshake()
            val exp = session.exportKeyingMaterial(label.toByteArray(Charsets.UTF_8), null, 64)
            val adbNul = session.exportKeyingMaterial(AdbTls.EXPORT_LABEL.toByteArray(Charsets.UTF_8), null, 64)
            val adbNoNul = session.exportKeyingMaterial("adb-label".toByteArray(Charsets.UTF_8), null, 64)
            session.outputStream.write("ping\n".toByteArray(Charsets.US_ASCII))
            session.outputStream.flush()
            session.close()
            return Triple(exp, adbNul, adbNoNul)
        }
    }

    private fun buildServerSslContext(
        serverIdentity: AdbIdentity,
        serverCert: X509Certificate,
        trustedClientCert: X509Certificate,
    ): SSLContext {
        val password = "test".toCharArray()
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        ks.setKeyEntry("server", serverIdentity.keyPair.private, password, arrayOf(serverCert))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, password) }

        val ts = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        ts.setCertificateEntry("client", trustedClientCert)
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ts) }

        return SSLContext.getInstance("TLSv1.3").apply {
            init(kmf.keyManagers, tmf.trustManagers, null)
        }
    }

    private fun readExactly(
        input: InputStream,
        expected: Int,
    ): ByteArray {
        val out = ByteArray(expected)
        var offset = 0
        while (offset < expected) {
            val count = input.read(out, offset, expected - offset)
            check(count >= 0) { "Unexpected EOF at $offset / $expected" }
            offset += count
        }
        return out
    }

    private fun runProcess(vararg command: String) {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        val exited = process.waitFor(10, TimeUnit.SECONDS)
        check(exited && process.exitValue() == 0) { "Command failed: ${command.joinToString(" ")}\n$output" }
    }

    private fun awaitAcceptPort(reader: BufferedReader): Int {
        val pattern = Regex("""ACCEPT\s+127\.0\.0\.1:(\d+)""")
        while (true) {
            val line = reader.readLine() ?: error("openssl s_server exited before ACCEPT")
            val match = pattern.find(line)
            if (match != null) {
                return match.groupValues[1].toInt()
            }
        }
    }

    private fun readKeyingMaterialHex(reader: BufferedReader): String? {
        while (true) {
            val line = reader.readLine() ?: return null
            val trimmed = line.trim()
            if (trimmed.startsWith("Keying material:")) {
                return trimmed.removePrefix("Keying material:").trim()
            }
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        require(clean.length % 2 == 0) { "Odd hex length: ${clean.length}" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun rfc8446ExportSha256(
        exporterSecret: ByteArray,
        label: ByteArray,
        length: Int,
    ): ByteArray {
        val emptyHash = MessageDigest.getInstance("SHA-256").digest(ByteArray(0))
        val derived = hkdfExpandLabelSha256(exporterSecret, label, emptyHash, 32)
        return hkdfExpandLabelSha256(derived, "exporter".toByteArray(Charsets.US_ASCII), emptyHash, length)
    }

    private fun hkdfExpandLabelSha256(
        secret: ByteArray,
        label: ByteArray,
        context: ByteArray,
        length: Int,
    ): ByteArray {
        val fullLabel = "tls13 ".toByteArray(Charsets.US_ASCII) + label
        val info =
            ByteArrayOutputStream()
                .apply {
                    write((length ushr 8) and 0xff)
                    write(length and 0xff)
                    write(fullLabel.size)
                    write(fullLabel)
                    write(context.size)
                    write(context)
                }
                .toByteArray()
        val out = ByteArrayOutputStream()
        var previous = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret, "HmacSHA256"))
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            out.write(previous)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }
}
