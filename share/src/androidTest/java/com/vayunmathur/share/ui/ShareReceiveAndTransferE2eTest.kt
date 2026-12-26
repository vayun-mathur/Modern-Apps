package com.vayunmathur.share.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.share.data.SharePrefs
import com.vayunmathur.share.domain.protocol.ReceivedChunk
import com.vayunmathur.share.domain.protocol.ShareState
import com.vayunmathur.share.network.transport.Connection
import com.vayunmathur.share.network.transport.TcpTransport
import com.vayunmathur.share.platform.ReceivedFileStore
import com.vayunmathur.share.platform.SendUiState
import com.vayunmathur.share.platform.ShareActions
import com.vayunmathur.share.platform.discovery.NearbyDevice
import com.vayunmathur.share.platform.receive.ShareNotificationReceiver
import com.vayunmathur.share.platform.receive.ShareReceiveController
import com.vayunmathur.share.platform.receive.ShareSaveActivity
import com.vayunmathur.share.platform.transfer.ShareTransferService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * On-device E2E coverage for `:share`'s receive pipeline, `SharePrefs`
 * persistence, `ReceivedFileStore`, `ShareSaveActivity`,
 * `ShareNotificationReceiver`, and full offline loopback UKEY2 TCP transfers
 * driving live `TransferCardHost` UI in both `ShareSendContent` and
 * `SharePopupContent` (accept/Done and reject/Dismiss paths).
 */
@RunWith(AndroidJUnit4::class)
class ShareReceiveAndTransferE2eTest {
    @Test
    fun sharePrefs_receiveEnabledTogglePersistsAndRestores() =
        runBlocking {
            val context = ShareE2eHarness.instrumentation().targetContext
            val original = SharePrefs.isReceiveEnabled(context)
            try {
                SharePrefs.setReceiveEnabled(context, true)
                assertTrue("expected receive enabled=true to persist", SharePrefs.isReceiveEnabled(context))

                SharePrefs.setReceiveEnabled(context, false)
                assertFalse("expected receive enabled=false to persist", SharePrefs.isReceiveEnabled(context))
            } finally {
                SharePrefs.setReceiveEnabled(context, original)
            }
            assertEquals(original, SharePrefs.isReceiveEnabled(context))
        }

    @Test
    fun receiveController_localNameValidationAndNativeEndpointInfo() {
        val context = ShareE2eHarness.instrumentation().targetContext
        val originalName = ShareReceiveController.localName
        try {
            // Blank/whitespace names must be ignored.
            ShareReceiveController.setLocalName(context, "   ")
            assertEquals(originalName, ShareReceiveController.localName)

            ShareReceiveController.setLocalName(context, "  E2E Pixel  ")
            assertEquals("E2E Pixel", ShareReceiveController.localName)

            val endpointInfo = ShareReceiveController.endpointInfo()
            assertNotNull("native libshare_nearby must build endpoint info on device", endpointInfo)
            assertTrue("endpoint info must be non-empty", endpointInfo!!.isNotEmpty())
        } finally {
            ShareReceiveController.setLocalName(context, originalName)
        }
        assertEquals(originalName, ShareReceiveController.localName)
    }

    @Test
    fun receivedFileStore_chunkedAppendDedupeSanitizeContentUriAndCloseSession() {
        val context = ShareE2eHarness.instrumentation().targetContext
        val store = ReceivedFileStore(context)
        val created = mutableListOf<File>()
        try {
            // Multi-chunk append returns null until isLast = true.
            val part1 =
                ReceivedChunk(
                    payloadId = 101L,
                    offset = 0L,
                    totalSize = 11L,
                    isLast = false,
                    name = "e2e_store_note.txt",
                    body = "hello ".toByteArray(),
                )
            val part2 =
                ReceivedChunk(
                    payloadId = 101L,
                    offset = 6L,
                    totalSize = 11L,
                    isLast = true,
                    name = "e2e_store_note.txt",
                    body = "world".toByteArray(),
                )
            assertNull(store.append(sessionKey = 1L, chunk = part1))
            val completed = store.append(sessionKey = 1L, chunk = part2)
            assertNotNull("last chunk must return completed file", completed)
            created += completed!!
            assertEquals("hello world", completed.readText())

            // FileProvider contentUri must be readable through ContentResolver.
            val uri = store.contentUri(completed)
            assertEquals("${context.packageName}.fileprovider", uri.authority)
            val readBack = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            assertEquals("hello world", readBack)

            // Duplicate filename gets a unique suffix without overwriting the first.
            val duplicate =
                store.append(
                    sessionKey = 2L,
                    chunk =
                        ReceivedChunk(
                            payloadId = 102L,
                            offset = 0L,
                            totalSize = 3L,
                            isLast = true,
                            name = completed.name,
                            body = "two".toByteArray(),
                        ),
                )
            assertNotNull(duplicate)
            created += duplicate!!
            assertTrue(
                "duplicate filename must be distinct from existing file",
                duplicate.name != completed.name,
            )

            // Path traversal segments must stay contained under files/received.
            val sanitized = store.newFile("../../outside/e2e_safe.txt")
            created += sanitized
            val receivedRoot = File(context.filesDir, "received").canonicalFile
            assertEquals(receivedRoot, sanitized.canonicalFile.parentFile)

            // Abandoning an open session removes the unfinished fragment.
            assertNull(
                store.append(
                    sessionKey = 3L,
                    chunk =
                        ReceivedChunk(
                            payloadId = 103L,
                            offset = 0L,
                            totalSize = 10L,
                            isLast = false,
                            name = "e2e_partial_drop.bin",
                            body = "abc".toByteArray(),
                        ),
                ),
            )
            store.closeSession(3L)
            assertFalse(
                "abandoned partial file must be deleted on closeSession",
                File(receivedRoot, "e2e_partial_drop.bin").exists(),
            )
        } finally {
            store.closeAll()
            created.forEach { it.delete() }
        }
    }

    @Test
    fun shareSaveActivity_emptyExtrasFinishesCleanly() {
        val context = ShareE2eHarness.instrumentation().targetContext
        val intent = Intent(context, ShareSaveActivity::class.java)
        ActivityScenario.launch<ShareSaveActivity>(intent).use { scenario ->
            assertTrue(
                "ShareSaveActivity with no URIs must finish immediately",
                ShareE2eHarness.pollUntil { scenario.state == Lifecycle.State.DESTROYED },
            )
        }
    }

    @Test
    fun shareSaveActivity_validFileProviderUri_launchesPickerOrFinishesCleanly() {
        ShareE2eHarness.grantAllRequestedPermissions()
        val context = ShareE2eHarness.instrumentation().targetContext
        val device = ShareE2eHarness.device()
        val store = ReceivedFileStore(context)
        val staged = store.newFile("e2e_save_sample.txt").apply { writeText("save-copy-payload") }

        try {
            val uri = store.contentUri(staged)
            val intent =
                Intent(context, ShareSaveActivity::class.java).apply {
                    putParcelableArrayListExtra(ShareSaveActivity.EXTRA_FILE_URIS, arrayListOf(uri))
                }
            ActivityScenario.launch<ShareSaveActivity>(intent).use { scenario ->
                val pickerOrDone =
                    ShareE2eHarness.pollUntil {
                        device.currentPackageName != context.packageName ||
                            scenario.state == Lifecycle.State.DESTROYED
                    }
                assertTrue(
                    "ShareSaveActivity neither opened document creator nor finished cleanly",
                    pickerOrDone,
                )
                if (device.currentPackageName != context.packageName) {
                    device.pressBack()
                    assertTrue(
                        "ShareSaveActivity did not finish after cancelling picker",
                        ShareE2eHarness.pollUntil { scenario.state == Lifecycle.State.DESTROYED },
                    )
                }
            }
        } finally {
            staged.delete()
        }
    }

    @Test
    fun shareNotificationReceiver_staleHandleActionsDoNotCrash() {
        val context = ShareE2eHarness.instrumentation().targetContext
        val receiver = ShareNotificationReceiver()
        val actions =
            listOf(
                ShareTransferService.ACTION_ACCEPT,
                ShareTransferService.ACTION_REJECT,
                ShareTransferService.ACTION_CANCEL,
            )
        for (action in actions) {
            val intent =
                Intent(context, ShareNotificationReceiver::class.java).apply {
                    this.action = action
                    putExtra(ShareTransferService.EXTRA_SESSION_HANDLE, STALE_SESSION_HANDLE)
                    putExtra(ShareTransferService.EXTRA_NOTIF_ID, 4999)
                }
            receiver.onReceive(context, intent)
        }
        assertFalse(ShareReceiveController.hasSession(context, STALE_SESSION_HANDLE))
    }

    @Test
    fun loopbackTransfer_acceptCompletesAndTransferCardHostShowsSentAndDone() {
        val context = ShareE2eHarness.instrumentation().targetContext
        val device = ShareE2eHarness.device()
        val srcDir = File(context.cacheDir, "e2e_loopback_accept").apply { mkdirs() }
        val srcFile =
            File(srcDir, "e2e_loopback_accept.txt").apply {
                writeText("offline-ukey2-loopback-payload")
            }
        val receiverStore = ReceivedFileStore(context)
        val senderStore = ReceivedFileStore(context)
        val receiver = TcpTransport("ReceiverPhone", receiverStore)
        val sender = TcpTransport("SenderPhone", senderStore)
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val disconnects = AtomicInteger(0)
        var receivedFilesToClean: List<File> = emptyList()

        try {
            val port = receiver.listen()
            assertTrue("ephemeral TCP port must be positive", port > 0)
            val senderConn = runBlocking { sender.connect("127.0.0.1", port) }
            assertTrue(
                "receiver did not accept loopback connection",
                ShareE2eHarness.pollUntil { receiver.incomingConnections.value.isNotEmpty() },
            )
            val incoming = receiver.incomingConnections.value.first()

            var uiState by mutableStateOf(
                SendUiState(
                    isScanning = false,
                    outgoingUris = listOf(Uri.fromFile(srcFile)),
                    outgoingDisplayNames = listOf(srcFile.name),
                    activeConnection = senderConn,
                ),
            )
            val actions =
                object : ShareActions {
                    override fun startScan() {}

                    override fun stopScan() {}

                    override fun connectToDevice(device: NearbyDevice) {}

                    override fun setOutgoingUris(uris: List<Uri>) {}

                    override fun clearOutgoing() {}

                    override fun disconnect(connection: Connection) {
                        disconnects.incrementAndGet()
                        uiState = uiState.copy(activeConnection = null)
                        ioScope.launch { sender.disconnect(connection) }
                    }
                }

            ioScope.launch { sender.sendFiles(senderConn, listOf(srcFile)) }

            ShareE2eHarness
                .launchCompose {
                    ShareSendContent(uiState = uiState, actions = actions)
                }.use {
                    assertTrue(
                        "incoming loopback session never reached AwaitingAccept",
                        ShareE2eHarness.pollUntil { incoming.state.value == ShareState.AwaitingAccept },
                    )
                    ShareE2eHarness.waitForTextContains(device, "Sending to ")

                    val rc = receiver.acceptIncoming(incoming.sessionHandle, true)
                    assertTrue("acceptIncoming failed rc=$rc", rc >= 0)

                    assertTrue(
                        "receiver never completed receiving loopback file",
                        ShareE2eHarness.pollUntil {
                            incoming.receivedFiles.value.isNotEmpty() &&
                                incoming.state.value == ShareState.Completed
                        },
                    )
                    val received = incoming.receivedFiles.value.first()
                    assertEquals(srcFile.name, received.name)
                    val receivedBytes =
                        context.contentResolver
                            .openInputStream(received.uri)
                            ?.use { it.readBytes().decodeToString() }
                    assertEquals("offline-ukey2-loopback-payload", receivedBytes)
                    receivedFilesToClean = listOf(File(File(context.filesDir, "received"), received.name))

                    ShareE2eHarness.waitForText(device, ShareE2eHarness.SENT_LABEL)
                    ShareE2eHarness.waitForText(device, ShareE2eHarness.DONE_LABEL)
                    ShareE2eHarness.clickText(device, ShareE2eHarness.DONE_LABEL)

                    assertTrue(
                        "Done button did not invoke disconnect",
                        ShareE2eHarness.pollUntil { disconnects.get() == 1 },
                    )
                    ShareE2eHarness.waitForTextGone(device, ShareE2eHarness.DONE_LABEL)
                }
        } finally {
            ioScope.cancel()
            sender.release()
            receiver.release()
            srcFile.delete()
            srcDir.delete()
            receivedFilesToClean.forEach { it.delete() }
        }
    }

    @Test
    fun loopbackTransfer_rejectFailsAndPopupTransferCardShowsDismiss() {
        val context = ShareE2eHarness.instrumentation().targetContext
        val device = ShareE2eHarness.device()
        val srcDir = File(context.cacheDir, "e2e_loopback_reject").apply { mkdirs() }
        val srcFile =
            File(srcDir, "e2e_loopback_reject.txt").apply {
                writeText("rejected-transfer-payload")
            }
        val receiver = TcpTransport("RejectReceiver", ReceivedFileStore(context))
        val sender = TcpTransport("RejectSender", ReceivedFileStore(context))
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val disconnects = AtomicInteger(0)

        try {
            val port = receiver.listen()
            val senderConn = runBlocking { sender.connect("127.0.0.1", port) }
            assertTrue(
                "receiver did not accept loopback connection",
                ShareE2eHarness.pollUntil { receiver.incomingConnections.value.isNotEmpty() },
            )
            val incoming = receiver.incomingConnections.value.first()

            var uiState by mutableStateOf(
                SendUiState(
                    isScanning = false,
                    outgoingUris = listOf(Uri.fromFile(srcFile)),
                    outgoingDisplayNames = listOf(srcFile.name),
                    activeConnection = senderConn,
                ),
            )
            val actions =
                object : ShareActions {
                    override fun startScan() {}

                    override fun stopScan() {}

                    override fun connectToDevice(device: NearbyDevice) {}

                    override fun setOutgoingUris(uris: List<Uri>) {}

                    override fun clearOutgoing() {}

                    override fun disconnect(connection: Connection) {
                        disconnects.incrementAndGet()
                        uiState = uiState.copy(activeConnection = null)
                        ioScope.launch { sender.disconnect(connection) }
                    }
                }

            ioScope.launch { sender.sendFiles(senderConn, listOf(srcFile)) }

            ShareE2eHarness
                .launchCompose {
                    SharePopupContent(
                        uiState = uiState,
                        actions = actions,
                        permissionsDenied = false,
                        onDismiss = {},
                    )
                }.use {
                    ShareE2eHarness.waitForText(device, ShareE2eHarness.POPUP_TITLE)
                    assertTrue(
                        "incoming session never reached AwaitingAccept",
                        ShareE2eHarness.pollUntil { incoming.state.value == ShareState.AwaitingAccept },
                    )

                    val rc = receiver.acceptIncoming(incoming.sessionHandle, false)
                    assertTrue("reject acceptIncoming failed rc=$rc", rc >= 0)

                    assertTrue(
                        "sender connection never transitioned to Failed after reject",
                        ShareE2eHarness.pollUntil { senderConn.state.value == ShareState.Failed },
                    )
                    ShareE2eHarness.waitForText(device, ShareE2eHarness.DISMISS_LABEL)
                    ShareE2eHarness.clickText(device, ShareE2eHarness.DISMISS_LABEL)

                    assertTrue(
                        "Dismiss button did not invoke disconnect",
                        ShareE2eHarness.pollUntil { disconnects.get() == 1 },
                    )
                    ShareE2eHarness.waitForTextGone(device, ShareE2eHarness.DISMISS_LABEL)
                }
        } finally {
            ioScope.cancel()
            sender.release()
            receiver.release()
            srcFile.delete()
            srcDir.delete()
        }
    }

    private companion object {
        const val STALE_SESSION_HANDLE = 999_999L
    }
}
