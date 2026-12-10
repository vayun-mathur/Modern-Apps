package com.vayunmathur.share.platform.airdrop

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.vayunmathur.share.domain.airdrop.AirDropMessages
import com.vayunmathur.share.domain.airdrop.BinaryPlist
import com.vayunmathur.share.domain.airdrop.Cpio
import com.vayunmathur.share.domain.airdrop.DvZip
import com.vayunmathur.share.domain.protocol.ShareState
import com.vayunmathur.share.network.airdrop.AirDropHttp
import com.vayunmathur.share.platform.ReceivedFileStore
import com.vayunmathur.testsupport.awaitValue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AirDropReceiverTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val remote: InetAddress = InetAddress.getByName("127.0.0.1")

    @Before
    fun clearFileProviderCache() {
        val field = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
        field.isAccessible = true
        (field.get(null) as MutableMap<*, *>).clear()
    }

    private fun receiver(free: Long = 1_000_000_000L) =
        AirDropReceiver(ReceivedFileStore(ctx), { "TestMac" }, { free }, { _, _ -> })

    private fun request(path: String, body: ByteArray, headers: Map<String, String> = emptyMap()): AirDropHttp.Request {
        val h = AirDropHttp.Headers(headers.mapKeys { it.key.lowercase() })
        return AirDropHttp.Request("POST", path, h, ByteArrayInputStream(body))
    }

    @Test
    fun `discover returns our computer name`() = runBlocking {
        val r = receiver()
        val resp = r.handle(request("/Discover", BinaryPlist.encode(emptyMap<String, Any?>())), remote)
        assertEquals(200, resp.status)
        val parsed = AirDropMessages.DiscoverResponse.fromPlist(BinaryPlist.decodeDict(resp.body))!!
        assertEquals("TestMac", parsed.receiverComputerName)
    }

    @Test
    fun `unknown path is 404 and malformed ask is 401`() = runBlocking {
        val r = receiver()
        assertEquals(404, r.handle(request("/Nope", ByteArray(0)), remote).status)
        assertEquals(401, r.handle(request("/Ask", byteArrayOf(1, 2, 3)), remote).status)
    }

    @Test
    fun `ask declined when not enough space`() = runBlocking {
        val ask = AirDropMessages.AskRequest(
            senderComputerName = "Sender", senderModelName = "Phone", senderId = "abcd",
            files = listOf(AirDropMessages.AskFile.forFile("big.bin", 10_000_000L)),
        )
        val r = receiver(free = 100L)
        assertEquals(401, r.handle(request("/Ask", BinaryPlist.encode(ask.toPlist())), remote).status)
    }

    @Test
    fun `ask then upload dvzip completes with staged files`() = runBlocking {
        val r = receiver()
        val files = listOf(AirDropMessages.AskFile.forFile("note.txt", 11L))
        val ask = AirDropMessages.AskRequest(
            senderComputerName = "PeerPhone", senderModelName = "Phone", senderId = "wxyz",
            files = files, transferId = "tid-1",
        )
        val askJob = async { r.handle(request("/Ask", BinaryPlist.encode(ask.toPlist())), remote) }
        // Wait for the session to appear, then accept. Suspend on the
        // incoming flow's own emission instead of polling it against a 5 s
        // wall clock, which a CPU-capped batched JVM could starve past.
        val handle = r.incoming.awaitValue { it.isNotEmpty() }.first().sessionHandle
        val incoming = r.sessionFor(handle)!!
        assertEquals(ShareState.AwaitingAccept, incoming.state.value)
        assertEquals("PeerPhone", incoming.displayName)
        assertEquals(1, incoming.pendingFiles.value.size)
        assertEquals("note.txt", incoming.pendingFiles.value[0].name)
        assertEquals(0, r.accept(handle, true))
        val askResp = askJob.await()
        assertEquals(200, askResp.status)
        assertEquals(ShareState.Transferring, incoming.state.value)
        assertTrue(r.hasActiveTransfers)

        // Build dvzip upload body
        val bodyOut = ByteArrayOutputStream()
        val dv = DvZip.Writer(bodyOut)
        val cpio = Cpio.Writer(dv)
        cpio.file("./note.txt", 11, ByteArrayInputStream("hello drop!".toByteArray()))
        cpio.finish(); dv.close()
        val uploadResp = r.handle(
            request("/Upload", bodyOut.toByteArray(), mapOf("Content-Type" to AirDropMessages.CONTENT_TYPE_DVZIP, "TransferID" to "tid-1")),
            remote,
        )
        assertEquals(200, uploadResp.status)
        assertEquals(ShareState.Completed, incoming.state.value)
        assertEquals(1, incoming.receivedFiles.value.size)
        assertEquals("note.txt", incoming.receivedFiles.value[0].name)
        assertFalse(r.hasActiveTransfers)
        // second upload with no session -> 400 handled by fresh receiver
        // retire + cancel semantics
        assertEquals(-1, r.accept(999999L, true))
        r.retire(handle)
        assertEquals(null, r.sessionFor(handle))
    }

    @Test
    fun `ask reject path returns 401`() = runBlocking {
        val r = receiver()
        val ask = AirDropMessages.AskRequest(
            senderComputerName = "Peer", senderModelName = "Phone", senderId = "wxyz",
            files = listOf(AirDropMessages.AskFile.forFile("a.txt", 1L)),
        )
        val job = async { r.handle(request("/Ask", BinaryPlist.encode(ask.toPlist())), remote) }
        var handle: Long? = null
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            handle = r.incoming.value.firstOrNull()?.sessionHandle
            if (handle != null) break
            delay(20)
        }
        assertNotNull(handle)
        assertEquals(0, r.accept(handle!!, false))
        assertEquals(401, job.await().status)
        assertEquals(ShareState.Failed, r.sessionFor(handle)?.state?.value)
    }

    @Test
    fun `upload without matching ask is 400`() = runBlocking {
        val r = receiver()
        assertEquals(400, r.handle(request("/Upload", byteArrayOf(1), mapOf("Content-Type" to "application/x-dvzip")), remote).status)
    }

    @Test
    fun `ask totalBytes saturates on overflow instead of bypassing free-space check`() = runBlocking {
        val ask = AirDropMessages.AskRequest(
            senderComputerName = "OverflowPeer",
            senderModelName = "Phone",
            senderId = "ovf1",
            files = listOf(
                AirDropMessages.AskFile.forFile("a.bin", Long.MAX_VALUE / 2 + 1000L),
                AirDropMessages.AskFile.forFile("b.bin", Long.MAX_VALUE / 2 + 1000L),
            ),
        )
        assertEquals(Long.MAX_VALUE, ask.totalBytes)
        val r = receiver(free = 1_000_000_000L)
        assertEquals(401, r.handle(request("/Ask", BinaryPlist.encode(ask.toPlist())), remote).status)
    }

    @Test
    fun `cancelled upload aborts extraction deletes staged files and stays Failed`() = runBlocking {
        val r = receiver()
        val stagedName = "cancelled-upload-entry.txt"
        val stagedFile = java.io.File(ctx.filesDir, "received/$stagedName").apply { delete() }
        val ask = AirDropMessages.AskRequest(
            senderComputerName = "CancelPeer",
            senderModelName = "Phone",
            senderId = "cncl",
            files = listOf(AirDropMessages.AskFile.forFile(stagedName, 5L)),
            transferId = "tid-cancel",
        )
        val askJob = async { r.handle(request("/Ask", BinaryPlist.encode(ask.toPlist())), remote) }
        val handle = r.incoming.awaitValue { it.isNotEmpty() }.first().sessionHandle
        val incoming = r.sessionFor(handle)!!
        assertEquals(0, r.accept(handle, true))
        assertEquals(200, askJob.await().status)

        val archiveOut = ByteArrayOutputStream()
        Cpio.Writer(archiveOut).use {
            it.file("./$stagedName", 5, ByteArrayInputStream("hello".toByteArray()))
        }
        val archiveBytes = archiveOut.toByteArray()
        // Cancel mid-read as the archive body streams in.
        val cancellingStream = object : java.io.InputStream() {
            private var pos = 0
            override fun read(): Int {
                if (pos >= archiveBytes.size) return -1
                if (pos > 0) r.cancel(handle)
                return archiveBytes[pos++].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= archiveBytes.size) return -1
                val n = minOf(len, archiveBytes.size - pos)
                System.arraycopy(archiveBytes, pos, b, off, n)
                pos += n
                r.cancel(handle)
                return n
            }
        }
        val uploadReq = AirDropHttp.Request(
            "POST",
            "/Upload",
            AirDropHttp.Headers(mapOf("content-type" to AirDropMessages.CONTENT_TYPE_CPIO, "transferid" to "tid-cancel")),
            cancellingStream,
        )
        val uploadResp = r.handle(uploadReq, remote)
        assertEquals(500, uploadResp.status)
        assertEquals(ShareState.Failed, incoming.state.value)
        assertTrue(incoming.receivedFiles.value.isEmpty())
        assertFalse("cancelled upload must not leave staged file behind", stagedFile.exists())
    }

    @Test
    fun `second upload for same accepted session is rejected with 400 and awaitIdle waits`() = runBlocking {
        val r = receiver()
        val ask = AirDropMessages.AskRequest(
            senderComputerName = "DupPeer",
            senderModelName = "Phone",
            senderId = "dup1",
            files = listOf(AirDropMessages.AskFile.forFile("dup.txt", 3L)),
            transferId = "tid-dup",
        )
        val askJob = async { r.handle(request("/Ask", BinaryPlist.encode(ask.toPlist())), remote) }
        val handle = r.incoming.awaitValue { it.isNotEmpty() }.first().sessionHandle
        assertEquals(0, r.accept(handle, true))
        assertEquals(200, askJob.await().status)

        val idleJob = async { r.awaitIdle() }
        delay(20)
        assertFalse("awaitIdle must wait while AirDrop session is Transferring", idleJob.isCompleted)

        val archiveOut = ByteArrayOutputStream()
        Cpio.Writer(archiveOut).use {
            it.file("./dup.txt", 3, ByteArrayInputStream("abc".toByteArray()))
        }
        val archiveBytes = archiveOut.toByteArray()
        val firstResp = r.handle(
            request(
                "/Upload",
                archiveBytes,
                mapOf("Content-Type" to AirDropMessages.CONTENT_TYPE_CPIO, "TransferID" to "tid-dup"),
            ),
            remote,
        )
        assertEquals(200, firstResp.status)
        idleJob.await()

        val dupResp = r.handle(
            request(
                "/Upload",
                archiveBytes,
                mapOf("Content-Type" to AirDropMessages.CONTENT_TYPE_CPIO, "TransferID" to "tid-dup"),
            ),
            remote,
        )
        assertEquals(400, dupResp.status)
    }

    @Test
    fun `upload exceeding free space fails and deletes staged files`() = runBlocking {
        // Sender understates FileSize=10 in /Ask to pass the pre-check, then uploads 4096 bytes.
        val r = receiver(free = 1024L)
        val name = "oversized-upload.bin"
        val stagedFile = java.io.File(ctx.filesDir, "received/$name").apply { delete() }
        val ask = AirDropMessages.AskRequest(
            senderComputerName = "LiarPeer",
            senderModelName = "Phone",
            senderId = "liar",
            files = listOf(AirDropMessages.AskFile.forFile(name, 10L)),
            transferId = "tid-liar",
        )
        val askJob = async { r.handle(request("/Ask", BinaryPlist.encode(ask.toPlist())), remote) }
        val handle = r.incoming.awaitValue { it.isNotEmpty() }.first().sessionHandle
        assertEquals(0, r.accept(handle, true))
        assertEquals(200, askJob.await().status)

        val archiveOut = ByteArrayOutputStream()
        Cpio.Writer(archiveOut).use {
            it.file("./$name", 4096, ByteArrayInputStream(ByteArray(4096) { 0x2A }))
        }
        val otherRemote = InetAddress.getByName("127.0.0.2")
        // Cross-host upload with matching TransferID must be rejected with 400.
        assertEquals(
            400,
            r.handle(
                request(
                    "/Upload",
                    archiveOut.toByteArray(),
                    mapOf("Content-Type" to AirDropMessages.CONTENT_TYPE_CPIO, "TransferID" to "tid-liar"),
                ),
                otherRemote,
            ).status,
        )
        val resp = r.handle(
            request(
                "/Upload",
                archiveOut.toByteArray(),
                mapOf("Content-Type" to AirDropMessages.CONTENT_TYPE_CPIO, "TransferID" to "tid-liar"),
            ),
            remote,
        )
        assertEquals(500, resp.status)
        assertEquals(ShareState.Failed, r.sessionFor(handle)?.state?.value)
        assertFalse("oversized upload must not leave staged file", stagedFile.exists())
    }
}
