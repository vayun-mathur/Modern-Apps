package com.vayunmathur.library.wearlink.conduit

import android.app.Application
import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.os.Binder
import android.os.Bundle
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.TransactionTooLargeException
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.wearlink.StreamHeader
import com.vayunmathur.library.wearlink.StreamSink
import com.vayunmathur.library.wearlink.StreamSource
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkRole
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ConduitHostAndClientTest {
    private fun appContext(): Application = ApplicationProvider.getApplicationContext()

    private fun installWatchPackage(app: Application) {
        val info =
            PackageInfo().apply {
                packageName = ConduitProtocol.WATCH_PACKAGE
            }
        shadowOf(app.packageManager).installPackage(info)
    }

    @Test
    fun `outbound queue preserves strict FIFO order, coalesces preview frames, and deletes temp files on stop`(): Unit =
        runBlocking {
            val events = mutableListOf<String>()
            val gate = CompletableDeferred<Unit>()
            val done = CompletableDeferred<Unit>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val queue =
                ConduitOutboundQueue(
                    sendMessage = { path, body, _ ->
                        if (path == "/clock/first") gate.await()
                        events.add("msg:$path:${body.decodeToString()}")
                        if (path == "/clock/last") done.complete(Unit)
                        true
                    },
                    putData = { path, body ->
                        events.add("data:$path:${body.decodeToString()}")
                        true
                    },
                    sendStreamFile = { path, _, file ->
                        events.add("stream:$path:${file.readText()}")
                        true
                    },
                )
            queue.start(scope)
            val tmpDir = Files.createTempDirectory("outbound-q").toFile()
            val streamFile = File(tmpDir, "s1.bin").apply { writeText("apk-bytes") }

            assertTrue(queue.enqueueMessage("/clock/first", "1".encodeToByteArray(), false))
            assertTrue(queue.enqueueData("/clock/state", "2".encodeToByteArray()))
            assertTrue(
                queue.enqueueMessage(
                    WearCameraProtocol.PREVIEW_FRAME_PATH,
                    "old-frame".encodeToByteArray(),
                    false,
                ),
            )
            assertTrue(
                queue.enqueueMessage(
                    WearCameraProtocol.PREVIEW_FRAME_PATH,
                    "new-frame".encodeToByteArray(),
                    false,
                ),
            )
            assertTrue(queue.enqueueStreamFile("/appstore/apk", StreamHeader(9, "sha"), streamFile))
            assertTrue(queue.enqueueMessage("/clock/last", "4".encodeToByteArray(), false))

            gate.complete(Unit)
            done.await()
            assertEquals(
                listOf(
                    "msg:/clock/first:1",
                    "msg:/camera/preview-frame:new-frame",
                    "data:/clock/state:2",
                    "stream:/appstore/apk:apk-bytes",
                    "msg:/clock/last:4",
                ),
                events,
            )
            assertFalse(streamFile.exists())

            // Stop deletes queued stream files that never ran.
            val blockedGate = CompletableDeferred<Unit>()
            val queue2 =
                ConduitOutboundQueue(
                    sendMessage = { _, _, _ ->
                        blockedGate.await()
                        true
                    },
                    putData = { _, _ -> true },
                    sendStreamFile = { _, _, _ -> true },
                )
            queue2.start(scope)
            val pendingFile = File(tmpDir, "pending.bin").apply { writeText("pending") }
            queue2.enqueueMessage("/clock/block", ByteArray(0), false)
            queue2.enqueueStreamFile("/appstore/apk2", StreamHeader(7, "sha"), pendingFile)
            queue2.stop()
            assertFalse(pendingFile.exists())
            scope.cancel()
            tmpDir.deleteRecursively()
        }

    @Test
    fun `outbound queue prioritizes latest preview frame ahead of bulk data and stream bursts`(): Unit =
        runBlocking {
            val events = mutableListOf<String>()
            val firstStarted = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val done = CompletableDeferred<Unit>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val queue =
                ConduitOutboundQueue(
                    sendMessage = { path, body, _ ->
                        if (path == "/clock/block") {
                            firstStarted.complete(Unit)
                            gate.await()
                        }
                        events.add("msg:$path:${body.decodeToString()}")
                        true
                    },
                    putData = { path, body ->
                        events.add("data:$path:${body.decodeToString()}")
                        if (path == "/notes/4") done.complete(Unit)
                        true
                    },
                    sendStreamFile = { path, _, file ->
                        events.add("stream:$path:${file.readText()}")
                        true
                    },
                )
            queue.start(scope)
            val tmpDir = Files.createTempDirectory("outbound-prio").toFile()
            val streamFile = File(tmpDir, "bulk.bin").apply { writeText("bulk-stream") }

            assertTrue(queue.enqueueMessage("/clock/block", "0".encodeToByteArray(), false))
            firstStarted.await()

            assertTrue(queue.enqueueMessage("/clock/ctrl", "c".encodeToByteArray(), false))
            assertTrue(queue.enqueueData("/notes/1", "d1".encodeToByteArray()))
            assertTrue(queue.enqueueData("/notes/2", "d2".encodeToByteArray()))
            assertTrue(queue.enqueueStreamFile("/appstore/apk", StreamHeader(11, "sha"), streamFile))
            assertTrue(
                queue.enqueueMessage(
                    WearCameraProtocol.PREVIEW_FRAME_PATH,
                    "frame-1".encodeToByteArray(),
                    true,
                ),
            )
            assertTrue(
                queue.enqueueMessage(
                    WearCameraProtocol.PREVIEW_FRAME_PATH,
                    "frame-2".encodeToByteArray(),
                    true,
                ),
            )
            assertTrue(queue.enqueueData("/notes/4", "d4".encodeToByteArray()))

            gate.complete(Unit)
            done.await()
            assertEquals(
                listOf(
                    "msg:/clock/block:0",
                    "msg:/clock/ctrl:c",
                    "msg:/camera/preview-frame:frame-2",
                    "data:/notes/1:d1",
                    "data:/notes/2:d2",
                    "stream:/appstore/apk:bulk-stream",
                    "data:/notes/4:d4",
                ),
                events,
            )
            assertFalse(streamFile.exists())
            scope.cancel()
            tmpDir.deleteRecursively()
        }

    @Test
    fun `ConduitIpc transfers large payloads over SharedMemory and ParcelFileDescriptor`() {
        val large = ByteArray(300 * 1024) { (it % 251).toByte() }
        val bundle = Bundle()
        val shm = ConduitIpc.writePayload(bundle, large, crossProcess = true)
        try {
            val decoded = ConduitIpc.readPayload(bundle, 4 * 1024 * 1024)
            assertNotNull(decoded)
            assertContentEquals(large, decoded)
        } finally {
            runCatching { shm?.close() }
        }

        // ParcelFileDescriptor readPayload round-trip (Robolectric backs pipes with a temp file,
        // so finish writing before reading).
        val pipe = ParcelFileDescriptor.createPipe()
        val sample = ByteArray(100 * 1024) { ((it * 7) % 251).toByte() }
        ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { it.write(sample) }
        val fdBundle =
            Bundle().apply {
                putParcelable(ConduitProtocol.KEY_BODY_FD, pipe[0])
            }
        val decodedFd = ConduitIpc.readPayload(fdBundle, 1024 * 1024)
        assertNotNull(decodedFd)
        assertContentEquals(sample, decodedFd)
    }

    @Test
    fun `client inbound stream ignores stale sink resumeOffset and closes sinks on disconnect and death`() {
        val app = appContext()
        installWatchPackage(app)
        val writtenOffsets = mutableListOf<Long>()
        val closedVerdicts = mutableListOf<Boolean>()
        val listener =
            object : WearLinkListener {
                override fun onStreamOpen(
                    path: String,
                    header: StreamHeader,
                ): StreamSink =
                    object : StreamSink {
                        override val resumeOffset: Long = 1024L

                        override fun write(
                            bytes: ByteArray,
                            offset: Long,
                        ) {
                            writtenOffsets.add(offset)
                        }

                        override fun close(verified: Boolean) {
                            closedVerdicts.add(verified)
                        }
                    }
            }
        val client = WearLinkClientNode(app, "appstore", listener)
        client.start()

        val openMsg =
            Message.obtain(null, ConduitProtocol.MSG_ON_STREAM_OPEN).apply {
                data =
                    Bundle().apply {
                        putLong(ConduitProtocol.KEY_STREAM_ID, 42L)
                        putString(ConduitProtocol.KEY_PATH, "/appstore/apk")
                        putLong(ConduitProtocol.KEY_TOTAL_SIZE, 10L)
                        putString(ConduitProtocol.KEY_SHA256, "abc")
                    }
            }
        client.handleConduitMessage(openMsg)

        val chunk1 =
            Message.obtain(null, ConduitProtocol.MSG_ON_STREAM_CHUNK).apply {
                data =
                    Bundle().apply {
                        putLong(ConduitProtocol.KEY_STREAM_ID, 42L)
                        putByteArray(ConduitProtocol.KEY_BODY, ByteArray(4))
                    }
            }
        val chunk2 =
            Message.obtain(null, ConduitProtocol.MSG_ON_STREAM_CHUNK).apply {
                data =
                    Bundle().apply {
                        putLong(ConduitProtocol.KEY_STREAM_ID, 42L)
                        putByteArray(ConduitProtocol.KEY_BODY, ByteArray(6))
                    }
            }
        client.handleConduitMessage(chunk1)
        client.handleConduitMessage(chunk2)

        // Chunks MUST start at offset 0 even though sink advertised resumeOffset = 1024.
        assertEquals(listOf(0L, 4L), writtenOffsets)

        // Binding death must close open inbound sinks with verified=false and set Unavailable.
        client.connection.onBindingDied(ComponentName(ConduitProtocol.WATCH_PACKAGE, "ConduitService"))
        assertEquals(listOf(false), closedVerdicts)
        assertEquals(WearLinkState.Unavailable, client.state.value)

        // Re-open another stream and confirm stop() also closes it with verified=false.
        client.handleConduitMessage(openMsg)
        client.stop()
        assertEquals(listOf(false, false), closedVerdicts)
        assertEquals(WearLinkState.Stopped, client.state.value)
    }

    @Test
    fun `client awaitBound resolves on connect, returns false when stopped, and guards late onServiceConnected`() =
        runBlocking {
            val app = appContext()
            installWatchPackage(app)
            val client = WearLinkClientNode(app, "notes", object : WearLinkListener {})
            // Not started -> returns false immediately.
            assertFalse(client.awaitBound(timeoutMs = 1_000L))

            val hostBinder = Binder()
            val component = ComponentName(ConduitProtocol.WATCH_PACKAGE, "ConduitService")
            shadowOf(app).setBindServiceCallsOnServiceConnectedDirectly(false)
            shadowOf(app).setComponentNameAndServiceForBindService(component, hostBinder)

            client.start()
            val waiter = async { client.awaitBound(timeoutMs = 2_000L) }
            client.connection.onServiceConnected(component, hostBinder)
            assertTrue(waiter.await())
            assertTrue(client.awaitBound(timeoutMs = 100L))

            // onNullBinding transitions to Unavailable and unbinds.
            client.connection.onNullBinding(component)
            assertEquals(WearLinkState.Unavailable, client.state.value)

            // Stopping rejects late onServiceConnected callbacks.
            client.stop()
            client.connection.onServiceConnected(component, hostBinder)
            assertFalse(client.awaitBound(timeoutMs = 100L))
            assertEquals(WearLinkState.Stopped, client.state.value)

            // Backoff delay schedule increases exponentially and caps at 30 s.
            assertEquals(1_000L, WearLinkClientNode.computeRebindDelayMs(0))
            assertEquals(2_000L, WearLinkClientNode.computeRebindDelayMs(1))
            assertEquals(4_000L, WearLinkClientNode.computeRebindDelayMs(2))
            assertEquals(30_000L, WearLinkClientNode.computeRebindDelayMs(10))
        }

    @Test
    fun `client sendStream transfers stream bytes over ParcelFileDescriptor pipe`(): Unit =
        runBlocking {
            val app = appContext()
            installWatchPackage(app)
            val receivedFd = CompletableDeferred<ParcelFileDescriptor>()
            val hostHandlerThread = android.os.HandlerThread("fake-host").also { it.start() }
            val hostMessenger =
                Messenger(
                    android.os.Handler(hostHandlerThread.looper) { msg ->
                        if (msg.what == ConduitProtocol.MSG_STREAM_OPEN) {
                            ConduitIpc.getBodyFd(msg.data)?.let { receivedFd.complete(it) }
                        }
                        true
                    },
                )
            val component = ComponentName(ConduitProtocol.WATCH_PACKAGE, "ConduitService")
            shadowOf(app).setBindServiceCallsOnServiceConnectedDirectly(false)
            shadowOf(app).setComponentNameAndServiceForBindService(component, hostMessenger.binder)

            val client = WearLinkClientNode(app, "appstore", object : WearLinkListener {})
            client.start()
            client.connection.onServiceConnected(component, hostMessenger.binder)
            assertTrue(client.awaitBound(2_000L))

            val payload = ByteArray(192 * 1024) { ((it * 13) % 251).toByte() }
            val source =
                object : StreamSource {
                    override val size: Long = payload.size.toLong()
                    override val sha256: String = ConduitHost.sha256Hex(payload)

                    override fun readAt(
                        offset: Long,
                        length: Int,
                    ): ByteArray = payload.copyOfRange(offset.toInt(), offset.toInt() + length)
                }
            assertTrue(client.sendStream("/appstore/test.apk", source))
            val pfd = receivedFd.await()
            val received = ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            assertContentEquals(payload, received)
            client.stop()
            hostHandlerThread.quitSafely()
        }

    @Test
    fun `host distinguishes DeadObject vs TransactionTooLarge, handles linkToDeath, and gates dataStore`() {
        val app = appContext()
        val sharedSig = Signature(byteArrayOf(0x11, 0x22, 0x33, 0x44))

        @Suppress("DEPRECATION")
        val selfInfo =
            PackageInfo().apply {
                packageName = app.packageName
                signatures = arrayOf(sharedSig)
                applicationInfo =
                    ApplicationInfo().apply {
                        packageName = app.packageName
                        uid = app.applicationInfo.uid
                    }
            }

        @Suppress("DEPRECATION")
        val peerInfo =
            PackageInfo().apply {
                packageName = "com.vayunmathur.notes"
                signatures = arrayOf(sharedSig)
                applicationInfo =
                    ApplicationInfo().apply {
                        packageName = "com.vayunmathur.notes"
                        uid = 10_123
                    }
            }
        shadowOf(app.packageManager).installPackage(selfInfo)
        shadowOf(app.packageManager).installPackage(peerInfo)
        shadowOf(app.packageManager).setPackagesForUid(10_123, "com.vayunmathur.notes")
        val host = ConduitHost(app, WearLinkRole.PHONE)
        host.start()

        // A fake remote IBinder whose transact() throws either TransactionTooLargeException
        // or DeadObjectException on demand, and captures its DeathRecipient.
        var nextError: Exception? = null
        var capturedDeathRecipient: IBinder.DeathRecipient? = null
        val remoteBinder =
            object : IBinder {
                override fun getInterfaceDescriptor(): String = "android.os.IMessenger"

                override fun pingBinder(): Boolean = true

                override fun isBinderAlive(): Boolean = true

                override fun queryLocalInterface(descriptor: String): android.os.IInterface? = null

                override fun dump(
                    fd: java.io.FileDescriptor,
                    args: Array<out String>?,
                ) = Unit

                override fun dumpAsync(
                    fd: java.io.FileDescriptor,
                    args: Array<out String>?,
                ) = Unit

                override fun transact(
                    code: Int,
                    data: Parcel,
                    reply: Parcel?,
                    flags: Int,
                ): Boolean {
                    nextError?.let { throw it }
                    return true
                }

                override fun linkToDeath(
                    recipient: IBinder.DeathRecipient,
                    flags: Int,
                ) {
                    capturedDeathRecipient = recipient
                }

                override fun unlinkToDeath(
                    recipient: IBinder.DeathRecipient,
                    flags: Int,
                ): Boolean = true
            }
        val remoteMessenger = Messenger(remoteBinder)

        // Register client using the test app's own package (same signature).
        fun makeRegisterMsg(): Message =
            Message.obtain(null, ConduitProtocol.MSG_REGISTER).apply {
                replyTo = remoteMessenger
                data =
                    Bundle().apply {
                        putString(ConduitProtocol.KEY_APP_ID, "notes")
                        putString(ConduitProtocol.KEY_CALLER_PACKAGE, app.packageName)
                    }
            }
        host.messenger.send(makeRegisterMsg())
        waitUntil { host.router.isRegistered("notes") }
        assertNotNull(capturedDeathRecipient)

        // Cross-app putData must be rejected and NOT persisted to ConduitDataStore.
        val badPut =
            Message.obtain(null, ConduitProtocol.MSG_PUT_DATA).apply {
                replyTo = remoteMessenger
                data =
                    Bundle().apply {
                        putString(ConduitProtocol.KEY_APP_ID, "notes")
                        putString(ConduitProtocol.KEY_PATH, "/clock/hijack")
                        putByteArray(ConduitProtocol.KEY_BODY, "bad".encodeToByteArray())
                    }
            }
        host.messenger.send(badPut)
        // Follow with a valid putData to synchronize with the host handler thread.
        val goodPut =
            Message.obtain(null, ConduitProtocol.MSG_PUT_DATA).apply {
                replyTo = remoteMessenger
                data =
                    Bundle().apply {
                        putString(ConduitProtocol.KEY_APP_ID, "notes")
                        putString(ConduitProtocol.KEY_PATH, "/notes/snap")
                        putByteArray(ConduitProtocol.KEY_BODY, "ok".encodeToByteArray())
                    }
            }
        host.messenger.send(goodPut)
        waitUntil { ConduitRuntime.state.value.cachedDataItems >= 1 }
        val persisted = ConduitDataStore(File(app.filesDir, "conduit-data")).load()
        assertFalse(persisted.containsKey("notes" to "/clock/hijack"))
        assertFalse(persisted.containsKey("clock" to "/clock/hijack"))
        assertEquals("ok", persisted["notes" to "/notes/snap"]?.decodeToString())

        // TransactionTooLargeException must NOT unregister the client.
        nextError = TransactionTooLargeException("full")
        assertFalse(host.router.onPeerMessage("/notes/op", "m1".encodeToByteArray()))
        assertTrue(host.router.isRegistered("notes"))

        // DeadObjectException MUST unregister the client.
        nextError = DeadObjectException("dead")
        assertFalse(host.router.onPeerMessage("/notes/op", "m2".encodeToByteArray()))
        assertFalse(host.router.isRegistered("notes"))

        // Re-register and simulate binderDied via linkToDeath recipient.
        nextError = null
        capturedDeathRecipient = null
        host.messenger.send(makeRegisterMsg())
        waitUntil { host.router.isRegistered("notes") && capturedDeathRecipient != null }
        capturedDeathRecipient!!.binderDied()
        assertFalse(host.router.isRegistered("notes"))
        assertFalse("notes" in ConduitRuntime.state.value.registeredApps)

        // verifyCaller accepts matching UID+package and rejects mismatched UID when sendingUid > 0.
        assertTrue(host.verifyCaller("com.vayunmathur.notes", sendingUid = 10_123))
        assertFalse(host.verifyCaller("com.vayunmathur.notes", sendingUid = 99_999))
        assertFalse(host.verifyCaller(app.packageName, sendingUid = 10_123))

        // stop() + start() recovers cleanly and messenger remains functional.
        host.stop()
        host.start()
        host.messenger.send(makeRegisterMsg())
        waitUntil { host.router.isRegistered("notes") }

        // Re-registering the same binder under a different appId cleans up the old appId.
        val reRegisterAsClock =
            Message.obtain(null, ConduitProtocol.MSG_REGISTER).apply {
                replyTo = remoteMessenger
                data =
                    Bundle().apply {
                        putString(ConduitProtocol.KEY_APP_ID, "clock")
                        putString(ConduitProtocol.KEY_CALLER_PACKAGE, app.packageName)
                    }
            }
        host.messenger.send(reRegisterAsClock)
        waitUntil { host.router.isRegistered("clock") && !host.router.isRegistered("notes") }
        host.stop()
    }

    @Test
    fun `outbound queue propagates CancellationException without draining remaining ops`(): Unit =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val drainedSecond = CompletableDeferred<Unit>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val queue =
                ConduitOutboundQueue(
                    sendMessage = { path, _, _ ->
                        if (path == "/clock/1") {
                            started.complete(Unit)
                            gate.await()
                        } else {
                            drainedSecond.complete(Unit)
                        }
                        true
                    },
                    putData = { _, _ -> true },
                    sendStreamFile = { _, _, _ -> true },
                )
            queue.start(scope)
            queue.enqueueMessage("/clock/1", ByteArray(0), false)
            queue.enqueueMessage("/clock/2", ByteArray(0), false)
            started.await()
            // Cancelling the scope directly (without calling queue.stop()) must cancel drainLoop
            // cleanly instead of swallowing CancellationException and draining /clock/2.
            scope.cancel()
            assertFalse(drainedSecond.isCompleted)
        }

    @Test
    fun `client aborts inbound stream on sink write error, closes displaced sink, and guards late status after stop`() {
        val app = appContext()
        installWatchPackage(app)
        val verdicts = mutableListOf<Pair<Int, Boolean>>()
        var sinkIndex = 0
        val listener =
            object : WearLinkListener {
                override fun onStreamOpen(
                    path: String,
                    header: StreamHeader,
                ): StreamSink {
                    val idx = ++sinkIndex
                    return object : StreamSink {
                        override fun write(
                            bytes: ByteArray,
                            offset: Long,
                        ) {
                            if (idx == 2) throw java.io.IOException("disk full")
                        }

                        override fun close(verified: Boolean) {
                            verdicts.add(idx to verified)
                        }
                    }
                }
            }
        val client = WearLinkClientNode(app, "appstore", listener)
        client.start()

        fun openMsg(id: Long): Message =
            Message.obtain(null, ConduitProtocol.MSG_ON_STREAM_OPEN).apply {
                data =
                    Bundle().apply {
                        putLong(ConduitProtocol.KEY_STREAM_ID, id)
                        putString(ConduitProtocol.KEY_PATH, "/appstore/apk")
                        putLong(ConduitProtocol.KEY_TOTAL_SIZE, 10L)
                        putString(ConduitProtocol.KEY_SHA256, "abc")
                    }
            }

        // Duplicate streamId must close displaced sink #1 with verified=false.
        client.handleConduitMessage(openMsg(1L))
        client.handleConduitMessage(openMsg(1L))
        assertEquals(listOf(1 to false), verdicts)

        // Sink #2 throws on write: must close immediately with verified=false,
        // and a subsequent MSG_ON_STREAM_CLOSE(verified=true) must NOT fire close(true).
        val chunk =
            Message.obtain(null, ConduitProtocol.MSG_ON_STREAM_CHUNK).apply {
                data =
                    Bundle().apply {
                        putLong(ConduitProtocol.KEY_STREAM_ID, 1L)
                        putByteArray(ConduitProtocol.KEY_BODY, byteArrayOf(1, 2, 3))
                    }
            }
        client.handleConduitMessage(chunk)
        assertEquals(listOf(1 to false, 2 to false), verdicts)

        val closeTrue =
            Message.obtain(null, ConduitProtocol.MSG_ON_STREAM_CLOSE).apply {
                data =
                    Bundle().apply {
                        putLong(ConduitProtocol.KEY_STREAM_ID, 1L)
                        putBoolean(ConduitProtocol.KEY_VERIFIED, true)
                    }
            }
        client.handleConduitMessage(closeTrue)
        assertEquals(listOf(1 to false, 2 to false), verdicts)

        // Late MSG_ON_STATUS after stop() must not overwrite WearLinkState.Stopped.
        client.stop()
        assertEquals(WearLinkState.Stopped, client.state.value)
        val lateConnected =
            Message.obtain(null, ConduitProtocol.MSG_ON_STATUS).apply {
                data =
                    Bundle().apply {
                        putString(ConduitProtocol.KEY_STATE, ConduitProtocol.STATUS_CONNECTED)
                        putString(ConduitProtocol.KEY_PEER_LABEL, "watch")
                    }
            }
        client.handleConduitMessage(lateConnected)
        assertEquals(WearLinkState.Stopped, client.state.value)
    }

    private fun waitUntil(
        timeoutMs: Long = 3_000L,
        predicate: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (predicate()) return
            Thread.sleep(10)
        }
        assertTrue(predicate(), "Timed out waiting for condition")
    }
}
