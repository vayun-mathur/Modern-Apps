package com.vayunmathur.share.platform.airdrop

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.share.domain.airdrop.AirDropMessages
import com.vayunmathur.share.domain.airdrop.BinaryPlist
import com.vayunmathur.share.domain.airdrop.Cpio
import com.vayunmathur.share.domain.protocol.ShareState
import com.vayunmathur.share.network.airdrop.AirDropHttp
import com.vayunmathur.share.platform.ReceivedFileStore
import com.vayunmathur.testsupport.awaitValue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression: an AirDrop upload whose archive fails after one or more entries
 * have been fully extracted must not leave those entries in the received
 * staging directory. They were never published in `receivedFiles`, so no
 * notification offers Share/Save for them; before the fix they stayed on disk
 * as unreachable orphans until the 24-hour cold-start sweep.
 */
@RunWith(RobolectricTestRunner::class)
class AirDropFailedUploadCleanupTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val remote: InetAddress = InetAddress.getByName("127.0.0.1")

    private fun request(path: String, body: ByteArray, headers: Map<String, String> = emptyMap()): AirDropHttp.Request {
        val h = AirDropHttp.Headers(headers.mapKeys { it.key.lowercase() })
        return AirDropHttp.Request("POST", path, h, ByteArrayInputStream(body))
    }

    @Test
    fun `truncated upload deletes entries extracted before the failure`() = runBlocking {
        val receiver = AirDropReceiver(ReceivedFileStore(ctx), { "TestMac" }, { 1_000_000_000L }, { _, _ -> })
        val firstName = "cleanup-first-${System.nanoTime()}.txt"
        val secondName = "cleanup-second-${System.nanoTime()}.txt"
        val stagedFirst = File(ctx.filesDir, "received/$firstName")
        stagedFirst.delete()

        val ask = AirDropMessages.AskRequest(
            senderComputerName = "PeerPhone",
            senderModelName = "Phone",
            senderId = "wxyz",
            files = listOf(
                AirDropMessages.AskFile.forFile(firstName, 5L),
                AirDropMessages.AskFile.forFile(secondName, 10L),
            ),
            transferId = "tid-cleanup",
        )
        val askJob = async { receiver.handle(request("/Ask", BinaryPlist.encode(ask.toPlist())), remote) }
        val handle = receiver.incoming.awaitValue { it.isNotEmpty() }.first().sessionHandle
        val incoming = receiver.sessionFor(handle)!!
        assertEquals(0, receiver.accept(handle, true))
        assertEquals(200, askJob.await().status)

        // A complete first entry followed by a second entry whose body is cut
        // short: the reader hits EOF while extracting the second file.
        val archiveOut = ByteArrayOutputStream()
        val cpio = Cpio.Writer(archiveOut)
        cpio.file("./$firstName", 5, ByteArrayInputStream("first".toByteArray()))
        cpio.file("./$secondName", 10, ByteArrayInputStream("0123456789".toByteArray()))
        cpio.finish()
        val truncated = archiveOut.toByteArray().dropLast(8).toByteArray()

        val uploadResp = receiver.handle(
            request(
                "/Upload",
                truncated,
                mapOf(
                    "Content-Type" to AirDropMessages.CONTENT_TYPE_CPIO,
                    "TransferID" to "tid-cleanup",
                ),
            ),
            remote,
        )

        assertEquals(500, uploadResp.status)
        assertEquals(ShareState.Failed, incoming.state.value)
        assertTrue(incoming.receivedFiles.value.isEmpty())
        assertFalse(
            "entry extracted before the failure was left staged: $stagedFirst",
            stagedFirst.exists(),
        )
    }
}
