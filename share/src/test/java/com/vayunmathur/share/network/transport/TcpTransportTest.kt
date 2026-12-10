package com.vayunmathur.share.network.transport

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.vayunmathur.share.domain.protocol.ShareState
import com.vayunmathur.share.platform.ReceivedFileStore
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TcpTransportTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearFileProviderCache() {
        val field = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
        field.isAccessible = true
        (field.get(null) as MutableMap<*, *>).clear()
    }

    @Test
    fun `loopback file transfer completes end to end`() = runBlocking {
        val dir = File(ctx.cacheDir, "tcp-test-${System.nanoTime()}").apply { mkdirs() }
        val src = File(dir, "hello.txt").apply { writeText("hello tcp world") }
        val serverStore = ReceivedFileStore(ctx)
        val clientStore = ReceivedFileStore(ctx)
        val server = TcpTransport("ServerDevice", serverStore)
        val client = TcpTransport("ClientDevice", clientStore)
        try {
            val port = server.listen()
            assertTrue(port > 0)
            assertEquals(port, server.listenPort.value)
            // listen is idempotent
            assertEquals(port, server.listen())
            val conn = client.connect("127.0.0.1", port)
            assertNotNull(client.connectionFor(conn.sessionHandle))
            assertEquals(false, conn.incoming)
            // Wait for incoming on server
            val incoming = withTimeoutOrNull(15_000) {
                server.incomingConnections.first { it.isNotEmpty() }.first()
            }
            assertNotNull("server should see incoming connection", incoming)
            assertTrue(incoming!!.incoming)
            // Send in background, accept when asked
            val sendJob = async { client.sendFiles(conn, listOf(src)) }
            // Poll for AwaitingAccept then accept
            var accepted = false
            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline && !accepted) {
                if (incoming.state.value == ShareState.AwaitingAccept) {
                    val rc = server.acceptIncoming(incoming.sessionHandle, true)
                    assertTrue("accept rc=$rc", rc >= 0)
                    accepted = true
                }
                delay(50)
            }
            assertTrue("should reach AwaitingAccept", accepted)
            withTimeoutOrNull(20_000) { sendJob.await() }
            // Receiver should get the file
            val got = withTimeoutOrNull(15_000) {
                incoming.receivedFiles.first { it.isNotEmpty() }.first()
            }
            assertNotNull("receiver should publish received file", got)
            assertEquals("hello.txt", got!!.name)
            // displayName falls back to endpoint until peer name known
            assertTrue(conn.displayName.isNotBlank())
            assertNull(client.connectionFor(999999L))
            assertEquals(-1, server.acceptIncoming(999999L, true))
        } finally {
            client.release(); server.release()
        }
    }

    @Test
    fun `setLocalIdentity and retire by handle`() = runBlocking {
        val store = ReceivedFileStore(ctx)
        val t = TcpTransport("A", store)
        try {
            t.setLocalIdentity("Renamed", ByteArray(0), "ABCD")
            assertNull(t.connectionFor(42L))
            t.retire(42L) // no-op
            t.stopListening()
            assertNull(t.listenPort.value)
        } finally { t.release() }
    }

    @Test
    fun `awaitIdle returns immediately with no connections`() = runBlocking {
        val t = TcpTransport("Idle", ReceivedFileStore(ctx))
        try {
            withTimeoutOrNull(3_000) { t.awaitIdle() }
            assertTrue(t.connections.value.isEmpty())
            assertTrue(t.incomingConnections.value.isEmpty())
        } finally { t.release() }
    }

    @Test
    fun `loopback multi-file transfer delivers every announced file`() = runBlocking {
        val dir = File(ctx.cacheDir, "tcp-multi-file-test").apply { mkdirs() }
        val src1 = File(dir, "part1.txt").apply { writeText("first payload") }
        val src2 = File(dir, "part2.txt").apply { writeText("second payload") }
        val serverStore = ReceivedFileStore(ctx)
        val clientStore = ReceivedFileStore(ctx)
        val server = TcpTransport("MultiServer", serverStore)
        val client = TcpTransport("MultiClient", clientStore)
        try {
            val port = server.listen()
            val conn = client.connect("127.0.0.1", port)
            val incoming = withTimeoutOrNull(15_000) {
                server.incomingConnections.first { it.isNotEmpty() }.first()
            }
            assertNotNull("server should see incoming connection", incoming)
            val sendJob = async { client.sendFiles(conn, listOf(src1, src2)) }
            withTimeoutOrNull(15_000) {
                incoming!!.state.first { it == ShareState.AwaitingAccept }
            }
            assertEquals(ShareState.AwaitingAccept, incoming!!.state.value)
            assertTrue(server.acceptIncoming(incoming.sessionHandle, true) >= 0)
            withTimeoutOrNull(20_000) { sendJob.await() }
            val got = withTimeoutOrNull(15_000) {
                incoming.receivedFiles.first { it.size == 2 }
            }
            assertNotNull("receiver must receive both announced files", got)
            assertEquals(listOf("part1.txt", "part2.txt"), got!!.map { it.name })
            val finalState = withTimeoutOrNull(5_000) {
                incoming.state.first { it == ShareState.Completed }
            }
            assertEquals(ShareState.Completed, finalState)
        } finally {
            client.release()
            server.release()
            src1.delete()
            src2.delete()
        }
    }

    @Test
    fun `abrupt peer close transitions connection to Failed and unblocks awaitIdle`() = runBlocking {
        val server = TcpTransport("DropServer", ReceivedFileStore(ctx))
        try {
            val port = server.listen()
            // Dial and immediately close before completing UKEY2.
            java.net.Socket("127.0.0.1", port).use { }
            val incoming = withTimeoutOrNull(10_000) {
                server.incomingConnections.first { it.isNotEmpty() }.first()
            }
            assertNotNull("server should see accepted connection", incoming)
            val finalState = withTimeoutOrNull(10_000) {
                incoming!!.state.first { it.isTerminal }
            }
            assertEquals(ShareState.Failed, finalState)
            val idle = withTimeoutOrNull(5_000) { server.awaitIdle(); true }
            assertEquals(true, idle)
        } finally {
            server.release()
        }
    }

    @Test
    fun `zero byte file transfer completes end to end`() = runBlocking {
        val dir = File(ctx.cacheDir, "tcp-empty-file-test").apply { mkdirs() }
        val emptySrc = File(dir, "empty.txt").apply { writeBytes(ByteArray(0)) }
        val server = TcpTransport("EmptyServer", ReceivedFileStore(ctx))
        val client = TcpTransport("EmptyClient", ReceivedFileStore(ctx))
        try {
            val port = server.listen()
            val conn = client.connect("127.0.0.1", port)
            val incoming = withTimeoutOrNull(15_000) {
                server.incomingConnections.first { it.isNotEmpty() }.first()
            }!!
            val sendJob = async { client.sendFiles(conn, listOf(emptySrc)) }
            withTimeoutOrNull(15_000) { incoming.state.first { it == ShareState.AwaitingAccept } }
            assertTrue(server.acceptIncoming(incoming.sessionHandle, true) >= 0)
            withTimeoutOrNull(20_000) { sendJob.await() }
            val got = withTimeoutOrNull(15_000) { incoming.receivedFiles.first { it.isNotEmpty() }.first() }
            assertNotNull("receiver should receive zero-byte file", got)
            assertEquals("empty.txt", got!!.name)
            assertEquals(0L, got.sizeBytes)
            assertEquals(
                ShareState.Completed,
                withTimeoutOrNull(5_000) { incoming.state.first { it == ShareState.Completed } },
            )
        } finally {
            client.release()
            server.release()
            emptySrc.delete()
        }
    }
}
