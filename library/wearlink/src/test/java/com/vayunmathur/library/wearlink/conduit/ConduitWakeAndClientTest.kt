package com.vayunmathur.library.wearlink.conduit

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.Messenger
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.findfamily.WearDeviceKind
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbKind
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbMessage
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearRingRequest
import com.vayunmathur.library.wearlink.maps.WearMapsProtocol
import com.vayunmathur.library.wearlink.openassistant.WearAssistantProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ConduitWakeAndClientTest {
    private fun appContext(): Application = ApplicationProvider.getApplicationContext()

    private fun installWatchPackage(app: Application) {
        val info = PackageInfo().apply { packageName = ConduitProtocol.WATCH_PACKAGE }
        shadowOf(app.packageManager).installPackage(info)
    }

    @Test
    fun `client sends MSG_REGISTER strictly before awaitBound unblocks putData`() =
        runBlocking {
            val app = appContext()
            installWatchPackage(app)
            val thread = HandlerThread("fake-conduit-order").apply { start() }
            val receivedWhats = Collections.synchronizedList(mutableListOf<Int>())
            val gotPutData = CompletableDeferred<Unit>()
            val fakeHost =
                Messenger(
                    Handler(thread.looper) { msg ->
                        receivedWhats.add(msg.what)
                        if (msg.what == ConduitProtocol.MSG_PUT_DATA) gotPutData.complete(Unit)
                        true
                    },
                )
            val client = WearLinkClientNode(app, "findfamily", object : WearLinkListener {})
            try {
                client.start()
                val publisher =
                    async {
                        assertTrue(client.awaitBound(2_000L))
                        assertTrue(client.putData("/findfamily/watch-location", "{}".encodeToByteArray()))
                    }
                client.connection.onServiceConnected(
                    ComponentName(ConduitProtocol.WATCH_PACKAGE, "ConduitService"),
                    fakeHost.binder,
                )
                publisher.await()
                withTimeout(2_000L) { gotPutData.await() }
                assertEquals(
                    listOf(ConduitProtocol.MSG_REGISTER, ConduitProtocol.MSG_PUT_DATA),
                    receivedWhats.take(2),
                )
            } finally {
                client.stop()
                thread.quitSafely()
            }
        }

    @Test
    fun `wake contract classifies urgent messages, momentary rings, and sync requests`() {
        val ringBody =
            WearFindFamilyProtocol.json
                .encodeToString(WearRingRequest(WearDeviceKind.WATCH, 1_000L, "r1"))
                .encodeToByteArray()
        assertTrue(ConduitWakeContract.isUrgentWakeMessage(WearFindFamilyProtocol.RING_PATH, ringBody))
        assertTrue(ConduitWakeContract.isMomentaryMessage(WearFindFamilyProtocol.RING_PATH, ringBody))
        assertTrue(ConduitWakeContract.isUrgentWakeMessage(WearFindFamilyProtocol.REQUEST_WATCH_LOCATION_PATH, ByteArray(0)))
        assertTrue(ConduitWakeContract.isMomentaryMessage(WearFindFamilyProtocol.REQUEST_WATCH_LOCATION_PATH, ByteArray(0)))

        val findReq =
            WearFindFamilyProtocol.json
                .encodeToString(WearDeviceUwbMessage(WearDeviceUwbKind.FIND_REQUEST, sessionId = 7))
                .encodeToByteArray()
        val findAccept =
            WearFindFamilyProtocol.json
                .encodeToString(WearDeviceUwbMessage(WearDeviceUwbKind.FIND_ACCEPT, sessionId = 7))
                .encodeToByteArray()
        assertTrue(ConduitWakeContract.isUrgentWakeMessage(WearFindFamilyProtocol.DEVICE_UWB_PATH, findReq))
        assertFalse(ConduitWakeContract.isUrgentWakeMessage(WearFindFamilyProtocol.DEVICE_UWB_PATH, findAccept))

        assertTrue(ConduitWakeContract.isUrgentWakeMessage(WearAssistantProtocol.QUERY_PATH, "{}".encodeToByteArray()))
        assertFalse(ConduitWakeContract.isUrgentWakeMessage("/notes/op", "{}".encodeToByteArray()))

        assertTrue(ConduitWakeContract.isSyncRequestMessage("/findfamily/request-sync"))
        assertTrue(ConduitWakeContract.isSyncRequestMessage("/clock/request-sync"))
        assertTrue(ConduitWakeContract.isSyncRequestMessage(WearMapsProtocol.REQUEST_REGION_PATH))
        assertFalse(ConduitWakeContract.isSyncRequestMessage("/findfamily/op"))
    }

    @Test
    fun `router never queues momentary ring messages when no client is registered`() {
        val upstream =
            object : ConduitUpstream {
                override fun sendMessage(
                    path: String,
                    body: ByteArray,
                    requireAck: Boolean,
                ) = true

                override fun putData(
                    path: String,
                    body: ByteArray,
                ) = true

                override fun sendStream(
                    path: String,
                    header: com.vayunmathur.library.wearlink.StreamHeader,
                    chunks: List<ByteArray>,
                ) = true
            }
        val router = ConduitRouter(upstream = upstream)
        assertFalse(router.onPeerMessage(WearFindFamilyProtocol.RING_PATH, "{}".encodeToByteArray()))
        val delivered = mutableListOf<String>()
        router.register(
            "findfamily",
            object : ConduitDownstream {
                override fun deliverMessage(
                    path: String,
                    body: ByteArray,
                ): Boolean {
                    delivered.add(path)
                    return true
                }

                override fun deliverData(
                    path: String,
                    body: ByteArray,
                ) = true

                override fun deliverStatus(
                    state: String,
                    peerLabel: String?,
                    reason: String?,
                ) = true

                override fun deliverStreamOpen(
                    streamId: Long,
                    path: String,
                    header: com.vayunmathur.library.wearlink.StreamHeader,
                ) = true

                override fun deliverStreamChunk(
                    streamId: Long,
                    body: ByteArray,
                ) = true

                override fun deliverStreamClose(
                    streamId: Long,
                    verified: Boolean,
                ) = true
            },
        )
        assertTrue(delivered.isEmpty(), "stale ring must not replay on late registration")
    }

    @Test
    fun `pending outbound data cache retains latest failed items and clears on matching success`() {
        val cache = PendingOutboundDataCache(maxItems = 2, maxTotalBytes = 10)
        val first = "1234".encodeToByteArray()
        val second = "5678".encodeToByteArray()
        cache.recordFailure("/findfamily/watch-location", first)
        cache.recordFailure("/findfamily/watch-location", second)
        assertEquals(1, cache.size())
        // Stale success for first body must not evict newer second failure.
        cache.recordSuccess("/findfamily/watch-location", first)
        assertEquals(1, cache.size())
        // Matching success clears it.
        cache.recordSuccess("/findfamily/watch-location", second)
        assertEquals(0, cache.size())

        cache.recordFailure("/a/1", ByteArray(4))
        cache.recordFailure("/b/1", ByteArray(4))
        cache.recordFailure("/c/1", ByteArray(4))
        assertEquals(listOf("/b/1", "/c/1"), cache.snapshot().map { it.first })
    }
}
