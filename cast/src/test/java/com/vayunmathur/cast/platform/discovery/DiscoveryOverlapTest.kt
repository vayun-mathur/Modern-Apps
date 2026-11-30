package com.vayunmathur.cast.platform.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.cast.protocol.MACAST_SERVICE_TYPE
import java.net.InetAddress
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNsdManager

/**
 * Two collections of the same manager's browse at once — the Cast screen's
 * scan, the Quick Settings tile's one-shot resolve and the remote-display
 * provider's browse are three collectors of the one shared manager, and they
 * overlap in one process. Cancelling one must stop only its own browse.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiscoveryOverlapTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val nsd: NsdManager get() = context.getSystemService(NsdManager::class.java)
    private val shadow: ShadowNsdManager get() = Shadows.shadowOf(nsd)

    @Before fun reset() {
        ShadowNsdManager.reset()
    }

    @After fun cleanup() {
        ShadowNsdManager.reset()
    }

    private fun listeners(): List<NsdManager.DiscoveryListener> =
        shadow.getDiscoveryListeners(MACAST_SERVICE_TYPE) ?: emptyList()

    private suspend fun awaitListeners(count: Int): List<NsdManager.DiscoveryListener> {
        awaitCondition({ "expected $count discovery listeners, saw ${listeners().size}" }) {
            listeners().size == count
        }
        return listeners()
    }

    // Per-listener registration, not the by-type list: Robolectric's shadow
    // drops the whole by-type list on any one stop, while the map behind
    // getDiscoveryListenerServiceType is removed per listener as on a device.
    private fun isRegistered(listener: NsdManager.DiscoveryListener): Boolean =
        shadow.getDiscoveryListenerServiceType(listener) == MACAST_SERVICE_TYPE

    private suspend fun awaitCondition(message: () -> String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (true) {
            if (condition()) return
            if (System.currentTimeMillis() > deadline) throw AssertionError(message())
            delay(20)
        }
    }

    private fun serviceInfo(name: String): NsdServiceInfo = NsdServiceInfo().apply {
        serviceName = name
        serviceType = MACAST_SERVICE_TYPE
        setPort(41_000)
        setHost(InetAddress.getByName("192.168.1.50"))
        setAttribute("fn", "Living Room TV")
        setAttribute("id", "tv-uuid-1")
        setAttribute("pv", "9")
    }

    @Test
    fun `cancelling one collector leaves the other browse running`() = runBlocking {
        val manager = CastDiscoveryManager(context)
        val scope = CoroutineScope(Dispatchers.IO)
        val first: Job = scope.async { manager.discover().collect { } }
        val firstListeners = awaitListeners(1)

        val second: Job = scope.async { manager.discover().collect { } }
        val both = awaitListeners(2)
        val secondListener = both.first { it !== firstListeners[0] }

        // Cancelling the first collection must unregister only its listener.
        first.cancel()
        awaitCondition({ "first listener still registered after its cancel" }) {
            !isRegistered(firstListeners[0])
        }
        assertEquals(true, isRegistered(secondListener))

        // And the surviving browse still delivers devices.
        secondListener.onServiceFound(serviceInfo("Living Room TV (instance)"))
        val resolvers = shadow.getResolveListeners(serviceInfo("Living Room TV (instance)"))
            ?: emptyList()
        assertTrue(resolvers.isNotEmpty(), "surviving browse should still resolve")
        resolvers.forEach { it.onServiceResolved(serviceInfo("Living Room TV (instance)")) }
        assertEquals(listOf("tv-uuid-1"), manager.devices.value.map { it.id })

        second.cancel()
        awaitCondition({ "second listener still registered after its cancel" }) {
            !isRegistered(secondListener)
        }
        Unit
    }
}
