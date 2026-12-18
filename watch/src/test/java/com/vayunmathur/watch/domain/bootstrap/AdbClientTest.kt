package com.vayunmathur.watch.domain.bootstrap

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdbClientTest {
    /** In-memory transport pair; the test plays adbd on the other end. */
    private class PipeTransport(
        override val input: InputStream,
        override val output: OutputStream,
        val tlsUpgraded: AtomicBoolean = AtomicBoolean(false),
    ) : AdbTransport {
        override fun upgradeToTls() {
            tlsUpgraded.set(true)
        }

        override fun close() {
            runCatching { output.close() }
            runCatching { input.close() }
        }
    }

    @Test
    fun `connect with STLS upgrade then sync and install against a fake adbd`() {
        val clientToServer = PipedOutputStream()
        val serverIn = PipedInputStream(clientToServer, 64 * 1024)
        val serverToClient = PipedOutputStream()
        val clientIn = PipedInputStream(serverToClient, 64 * 1024)
        val transport = PipeTransport(clientIn, clientToServer)
        val client = AdbClient(transport, AdbIdentity.generate())

        val server = thread { serveFakeAdbd(serverIn, serverToClient) }

        client.connect()
        assertTrue(transport.tlsUpgraded.get())
        assertEquals("device::fake-watch", client.deviceBanner)
        val apk = File.createTempFile("bootstrap-test", ".apk").apply { writeBytes(ByteArray(2048) { 1 }) }
        client.install(apk, "watch")
        server.join(10_000)
        apk.delete()
    }

    private fun serveFakeAdbd(
        serverIn: PipedInputStream,
        serverToClient: PipedOutputStream,
    ) {
        val hello = AdbProtocol.Message.readFrom(serverIn)
        assertEquals(AdbProtocol.CNXN, hello.command)
        // Request STLS upgrade, then answer CNXN once the client replies STLS.
        AdbProtocol.Message(AdbProtocol.STLS, AdbProtocol.STLS_VERSION, 0).writeTo(serverToClient)
        val stlsReply = AdbProtocol.Message.readFrom(serverIn)
        assertEquals(AdbProtocol.STLS, stlsReply.command)
        AdbProtocol
            .Message(
                AdbProtocol.CNXN,
                AdbProtocol.VERSION,
                AdbProtocol.MAX_PAYLOAD,
                "device::fake-watch".toByteArray(),
            ).writeTo(serverToClient)
        // SYNC stream.
        val syncOpen = AdbProtocol.Message.readFrom(serverIn)
        assertEquals(AdbProtocol.OPEN, syncOpen.command)
        assertTrue(syncOpen.payload.decodeToString().startsWith("sync:"))
        val syncLocal = syncOpen.arg0
        AdbProtocol.Message(AdbProtocol.OKAY, 99, syncLocal).writeTo(serverToClient)
        var sawDone = false
        while (!sawDone) {
            val chunk = AdbProtocol.Message.readFrom(serverIn)
            assertEquals(AdbProtocol.WRTE, chunk.command)
            AdbProtocol.Message(AdbProtocol.OKAY, 99, syncLocal).writeTo(serverToClient)
            if (String(chunk.payload, 0, minOf(4, chunk.payload.size)) == "DONE") sawDone = true
        }
        AdbProtocol
            .Message(AdbProtocol.WRTE, 99, syncLocal, "OKAY".toByteArray() + byteArrayOf(0, 0, 0, 0))
            .writeTo(serverToClient)
        assertEquals(AdbProtocol.OKAY, AdbProtocol.Message.readFrom(serverIn).command)
        assertEquals(AdbProtocol.CLSE, AdbProtocol.Message.readFrom(serverIn).command)
        // adbd echoes CLSE(0, syncLocal) on close; client must ignore it when opening shell.
        AdbProtocol.Message(AdbProtocol.CLSE, 0, syncLocal).writeTo(serverToClient)
        // Shell stream for pm install.
        val shellOpen = AdbProtocol.Message.readFrom(serverIn)
        assertEquals(AdbProtocol.OPEN, shellOpen.command)
        assertTrue(shellOpen.payload.decodeToString().contains("pm install"))
        val shellLocal = shellOpen.arg0
        AdbProtocol.Message(AdbProtocol.OKAY, 98, shellLocal).writeTo(serverToClient)
        AdbProtocol
            .Message(AdbProtocol.WRTE, 98, shellLocal, "Success\n".toByteArray())
            .writeTo(serverToClient)
        assertEquals(AdbProtocol.OKAY, AdbProtocol.Message.readFrom(serverIn).command)
        AdbProtocol.Message(AdbProtocol.CLSE, 98, shellLocal).writeTo(serverToClient)
    }
}
