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
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

/** Discovery bounds: duplicate resolves are de-duplicated and stale TVs expire. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiscoveryReliabilityTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val nsd: NsdManager get() = context.getSystemService(NsdManager::class.java)
    private val shadow: ShadowNsdManager get() = Shadows.shadowOf(nsd)

    @Before fun reset() = ShadowNsdManager.reset()
    @After fun cleanup() = ShadowNsdManager.reset()

    private fun info(name: String): NsdServiceInfo = NsdServiceInfo().apply {
        serviceName = name
        serviceType = MACAST_SERVICE_TYPE
        setPort(41_000)
        setHost(InetAddress.getByName("192.168.1.50"))
        setAttribute("fn", "Living Room TV")
        setAttribute("id", "tv-1")
        setAttribute("pv", "9")
    }

    private suspend fun listenerFor(manager: CastDiscoveryManager): Pair<NsdManager.DiscoveryListener, Job> {
        val job = CoroutineScope(Dispatchers.IO).async { manager.discover().collect { } }
        val deadline = System.currentTimeMillis() + 5_000
        while (true) {
            val listeners = shadow.getDiscoveryListeners(MACAST_SERVICE_TYPE) ?: emptyList()
            if (listeners.isNotEmpty()) return listeners.first() to job
            if (System.currentTimeMillis() > deadline) throw AssertionError("no discovery listener")
            delay(20)
        }
    }

    @Test
    fun `duplicate found events resolve once and stale devices expire`() = runBlocking {
        var now = 1_000L
        val manager = CastDiscoveryManager(context)
        manager.clock = { now }
        val (listener, job) = listenerFor(manager)
        val found = info("Living Room TV (instance)")
        listener.onServiceFound(found)
        listener.onServiceFound(found)
        listener.onServiceFound(found)
        val resolvers = shadow.getResolveListeners(found) ?: emptyList()
        assertEquals(1, resolvers.size, "duplicate resolves leaked listeners: $resolvers")
        resolvers.forEach { it.onServiceResolved(info("Living Room TV (instance)")) }
        assertEquals(1, manager.devices.value.size)

        // Re-resolve is allowed again once the previous one completed.
        listener.onServiceFound(found)
        assertEquals(2, (shadow.getResolveListeners(found) ?: emptyList()).size)

        // A TV that stops re-announcing is evicted at the stale bound.
        now += DEVICE_STALE_MS + 1
        assertTrue(manager.pruneStale().isEmpty())
        assertTrue(manager.devices.value.isEmpty())

        // Resolve failure with a blank/different NsdServiceInfo name still releases the claimed slot.
        listener.onServiceFound(found)
        assertEquals(1, manager.pendingResolveCount)
        val afterFail = shadow.getResolveListeners(found) ?: emptyList()
        afterFail.last().onResolveFailed(NsdServiceInfo(), NsdManager.FAILURE_INTERNAL_ERROR)
        assertEquals(0, manager.pendingResolveCount)

        job.cancel()
        Unit
    }
}
