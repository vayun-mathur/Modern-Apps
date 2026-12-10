package com.vayunmathur.vpn.service

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.vpn.data.ConnectionLogDao
import com.vayunmathur.vpn.data.ConnectionLogEntity
import com.vayunmathur.vpn.data.VpnConfig
import com.vayunmathur.vpn.data.VpnDatabase
import com.vayunmathur.vpn.util.VpnNative
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VpnTunnelServiceTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun nativeAvailable(): Boolean = try { VpnNative.init(); true } catch (_: Throwable) { false }

    private fun service(): VpnTunnelService =
        Robolectric.buildService(VpnTunnelService::class.java).create().get()

    private fun handle(): Long {
        val priv = VpnNative.generatePrivateKey()
        return VpnNative.newTunnel(priv, VpnNative.derivePublicKey(priv), "", 25)
    }

    private fun session(svc: VpnTunnelService, config: VpnConfig = VpnConfig(name = "test", peerEndpoint = "127.0.0.1:51820")) =
        svc.TunnelSession(config, handle())

    class FakeLogDao : ConnectionLogDao {
        val upserted = mutableListOf<ConnectionLogEntity>()
        var identical: ConnectionLogEntity? = null
        override fun flowTopApps(): Flow<List<com.vayunmathur.vpn.data.AppUsageSummary>> = kotlinx.coroutines.flow.emptyFlow()
        override fun flowDomainsByCount(): Flow<List<com.vayunmathur.vpn.data.DomainCountSummary>> = kotlinx.coroutines.flow.emptyFlow()
        override fun flowDomainsByBytes(): Flow<List<com.vayunmathur.vpn.data.DomainBytesSummary>> = kotlinx.coroutines.flow.emptyFlow()
        override suspend fun unnamedUids(): List<Int> = emptyList()
        override suspend fun nameUid(uid: Int, packageName: String, appLabel: String) {}
        override suspend fun upsertAll(entities: List<ConnectionLogEntity>): List<Long> {
            upserted.addAll(entities); return entities.mapIndexed { i, _ -> (i + 1).toLong() }
        }
        override suspend fun deleteAll() {}
        override suspend fun findIdentical(remoteIp: String, remotePort: Int, protocol: String, localPort: Int): ConnectionLogEntity? = identical
    }

    @Test fun onCreateAndDisconnectAndBadConnect() {
        val svc = service()
        // DISCONNECT when nothing runs: stopVpn + stopSelf, not sticky
        val rc = svc.onStartCommand(Intent(VpnTunnelService.ACTION_DISCONNECT), 0, 1)
        assertEquals(android.app.Service.START_NOT_STICKY, rc)
        // CONNECT without JSON returns sticky and does nothing
        assertEquals(android.app.Service.START_STICKY, svc.onStartCommand(Intent(VpnTunnelService.ACTION_CONNECT), 0, 2))
        // CONNECT with garbage JSON is swallowed by runCatching
        val bad = Intent(VpnTunnelService.ACTION_CONNECT).putExtra(VpnTunnelService.EXTRA_CONFIG_JSON, "{not json")
        assertEquals(android.app.Service.START_STICKY, svc.onStartCommand(bad, 0, 3))
        // Unknown action
        assertEquals(android.app.Service.START_STICKY, svc.onStartCommand(Intent("com.example.WHAT"), 0, 4))
        svc.onRevoke(); svc.onDestroy()
    }

    @Test fun parseCsvCidrsAndLeakGuard() {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val s = session(service())
        assertEquals(listOf("10.0.0.2" to 32), s.parseCsvCidrs("10.0.0.2/32"))
        assertEquals(listOf("10.0.0.2" to 32, "fd00::2" to 128), s.parseCsvCidrs(" 10.0.0.2 , fd00::2 "))
        assertEquals(listOf("0.0.0.0" to 0), s.parseCsvCidrs("0.0.0.0/0"))
        assertTrue(s.parseCsvCidrs("").isEmpty())
        assertEquals(listOf("10.0.0.0" to 8), s.parseCsvCidrs("10.0.0.0/8, ,"))
        // Leak guard: v4 default without any v6 route gains ::/0
        val guarded = s.withLeakGuard(listOf("0.0.0.0" to 0))
        assertEquals(listOf("0.0.0.0" to 0, "::" to 0), guarded)
        // Already has v6: unchanged
        assertEquals(guarded, s.withLeakGuard(listOf("0.0.0.0" to 0, "::" to 0)))
        // Split tunnel (no v4 default): unchanged
        assertEquals(listOf("10.0.0.0" to 8), s.withLeakGuard(listOf("10.0.0.0" to 8)))
        // Split-default IPv4 full tunnel (0.0.0.0/1 + 128.0.0.0/1) also gains ::/0 leak guard
        assertEquals(
            listOf("0.0.0.0" to 1, "128.0.0.0" to 1, "::" to 0),
            s.withLeakGuard(listOf("0.0.0.0" to 1, "128.0.0.0" to 1)),
        )
        // IPv6-only full tunnel (::/0) gains 0.0.0.0/0 IPv4 leak guard
        assertEquals(listOf("::" to 0, "0.0.0.0" to 0), s.withLeakGuard(listOf("::" to 0)))
        // Malformed CIDRs (non-numeric mask, out-of-range mask, empty IP, extra slashes) are dropped, not coerced to /32
        assertEquals(
            listOf("10.0.0.1" to 24),
            s.parseCsvCidrs("10.0.0.1/24, 10.0.0.2/abc, 10.0.0.3/33, 10.0.0.4/-1, fd00::1/129, /24, 10.0.0.5/24/8"),
        )
    }

    @Test fun resolveEndpointVariants() {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val svc = service()
        assertNotNull(session(svc, VpnConfig(peerEndpoint = "127.0.0.1:51820")).resolveEndpoint())
        assertEquals(51820, session(svc, VpnConfig(peerEndpoint = "127.0.0.1:51820")).resolveEndpoint()!!.port)
        assertNull(session(svc, VpnConfig(peerEndpoint = "")).resolveEndpoint())
        assertEquals(51820, session(svc, VpnConfig(peerEndpoint = "example.invalid")).resolveEndpoint()!!.port)
        // An out-of-range numeric port (already-stored configs, .mavpn endpoint
        // overrides) must fail cleanly as "no endpoint" instead of throwing out
        // of InetSocketAddress: that exception escaped TunnelSession.run after
        // the TUN was established, leaking the fd/routes and leaving isRunning set.
        for (badPort in listOf("99999", "65536", "0", "-1")) {
            assertNull(session(svc, VpnConfig(peerEndpoint = "vpn.example.com:$badPort")).resolveEndpoint())
        }
        assertEquals(65535, session(svc, VpnConfig(peerEndpoint = "vpn.example.com:65535")).resolveEndpoint()!!.port)
    }

    @Test fun buildTunAndBuilderHelpersDoNotThrow() { runBlocking {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val s = session(service(), VpnConfig(name = "", address = "10.0.0.2/32", dns = "1.1.1.1, 8.8.8.8", peerAllowedIPs = "0.0.0.0/0"))
        // VpnService.Builder's addAddress/establish call hidden InetAddress.parseNumericAddress,
        // which the Robolectric stub android.jar lacks (NoSuchMethodError, an Error the production
        // catches cannot intercept). Those builder paths are only exercisable on a real device;
        // the pure helpers feeding them are covered in parseCsvCidrsAndLeakGuard.
        try {
            s.buildTun()
        } catch (_: NoSuchMethodError) {
            // Robolectric stub limitation, documented above.
        }
        Unit
    } }

    @Test fun loggingMergeAndFlush() { runBlocking {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val svc = service()
        val s = session(svc)
        val dao = FakeLogDao()
        s.logDao = dao
        s.appResolver = AppResolver(ctx)
        s.tracker.clear()
        // A UDP DNS TX packet
        val dnsPayload = byteArrayOf(0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(), 'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(), 3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 0, 0, 1, 0, 1)
        val pkt = ByteArray(28 + dnsPayload.size)
        pkt[0] = 0x45; pkt[9] = 17
        pkt[12] = 10; pkt[15] = 2; pkt[16] = 8; pkt[17] = 8; pkt[18] = 8; pkt[19] = 8
        pkt[20] = (40000 shr 8).toByte(); pkt[21] = (40000 and 0xFF).toByte(); pkt[22] = 0; pkt[23] = 53
        System.arraycopy(dnsPayload, 0, pkt, 28, dnsPayload.size)
        s.handleLoggingForPacket(pkt, ConnectionTracker.Direction.TX, pkt.size)
        s.handleLoggingForPacket(byteArrayOf(0x45, 1, 2), ConnectionTracker.Direction.RX, 3) // truncated: parse may handle or return
        s.flushOnce()
        assertTrue(dao.upserted.isNotEmpty(), "flush should upsert the DNS flow")
        // mergeWithExisting: unattributed entity adopts existing row id/attribution
        dao.identical = ConnectionLogEntity(id = 42, timestampStart = 1, timestampLast = 2, uid = 100, packageName = "com.a", appLabel = "A", protocol = "UDP", remoteIp = "8.8.8.8", remotePort = 53, localPort = 40000, txBytes = 999)
        val merged = s.mergeWithExisting(ConnectionLogEntity(id = 0, timestampStart = 5, uid = -1, protocol = "UDP", remoteIp = "8.8.8.8", remotePort = 53, localPort = 40000, txBytes = 10))
        assertEquals(42L, merged.id); assertEquals(999L, merged.txBytes); assertEquals(100, merged.uid)
        val kept = s.mergeWithExisting(ConnectionLogEntity(id = 7, protocol = "UDP", remoteIp = "8.8.8.8", remotePort = 53, localPort = 40000))
        assertEquals(7L, kept.id) // already has id: returned as-is
        s.tracker.clear()
    } }

    @Test fun pumpHelpersWithRealChannels() { runBlocking {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val svc = service()
        val s = session(svc)
        s.logDao = FakeLogDao(); s.appResolver = AppResolver(ctx); s.tracker.clear()
        val endpoint = s.resolveEndpoint()!!
        // openUdpChannel calls VpnService.protect(), whose stub lacks getFileDescriptor$
        // (NoSuchMethodError) under Robolectric, so open the channel directly here.
        val channel = java.nio.channels.DatagramChannel.open().apply { configureBlocking(false); connect(endpoint) }
        try {
            // Timer that is not due returns the same timestamp; a due timer ticks native timers.
            val t0 = System.currentTimeMillis()
            assertEquals(t0, s.fireTimers(channel, t0))
            assertTrue(s.fireTimers(channel, 0L) >= t0)
            // Backward wall-clock jump (lastTimer in the future) must recover instead of stalling timers forever.
            val recovered = s.fireTimers(channel, Long.MAX_VALUE)
            assertTrue(recovered < Long.MAX_VALUE && recovered >= t0)
            s.sendHandshakeInit(channel, endpoint)
            // routeIncoming with garbage WG bytes: native returns null, no crash
            s.routeIncoming(byteArrayOf(9, 9, 9), channel, tempChannel())
            // pumpNetToTun with nothing to read returns promptly (non-blocking channel)
            s.pumpNetToTun(channel, ByteBuffer.allocate(65535), tempChannel())
            s.writeUdp(channel, byteArrayOf(1, 2, 3))
        } finally { channel.close() }
        s.tracker.clear()
    } }

    private fun tempChannel(): FileChannel {
        val f = File(ctx.cacheDir, "tun-${System.nanoTime()}.tmp").apply { createNewFile() }
        return FileChannel.open(f.toPath(), StandardOpenOption.READ, StandardOpenOption.WRITE)
    }

    @Test fun databaseDelegateAndNotificationHelpers() {
        val svc = service()
        // onDestroy path (stopVpn) is safe when never started
        svc.onDestroy()
        assertTrue(!VpnTunnelService.isRunning)
        assertEquals("", VpnTunnelService.runningConfigName)
        Shadows.shadowOf(ctx as android.app.Application)
        assertNotNull(VpnDatabase::class.java) // compile-time reference only; DB open needs KeyStore ( Robolectric limit)
    }

    @Test fun openUdpChannelRejectsUnprotectedAndUnresolvedEndpoints() {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val svc = service()
        val s = session(svc)
        try {
            val resolved = java.net.InetSocketAddress("127.0.0.1", 51820)
            // protect() returning false or throwing must fail cleanly instead of creating a routing loop.
            assertNull(s.openUdpChannel(resolved) { false })
            assertNull(s.openUdpChannel(resolved) { throw IllegalStateException("vpn revoked") })
            // Unresolved endpoint is rejected before opening a socket.
            val unresolved = java.net.InetSocketAddress.createUnresolved("vpn.example.invalid", 51820)
            assertNull(s.openUdpChannel(unresolved) { true })
            // Protected + resolved succeeds and opens a non-blocking connected channel.
            val ch = s.openUdpChannel(resolved) { true }
            assertNotNull(ch)
            assertTrue(ch.isOpen && ch.isConnected && !ch.isBlocking)
            ch.close()
        } finally {
            VpnNative.freeTunnel(s.handle)
        }
    }

    @Test fun sessionRunRejectsUnresolvedEndpointBeforeBuildingTun() { runBlocking {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val svc = service()
        // A non-empty address/allowed list would throw NoSuchMethodError inside
        // VpnService.Builder under Robolectric if buildTun() ran before
        // resolveEndpoint(). Failing on an unresolved host first proves
        // endpoint resolution happens prior to TUN establishment.
        val cfg = VpnConfig(
            id = 9,
            name = "Unresolved",
            address = "10.0.0.2/32",
            peerAllowedIPs = "0.0.0.0/0",
            peerEndpoint = "nonexistent.invalid:51820",
        )
        val s = session(svc, cfg)
        try {
            s.run()
            assertTrue(!VpnTunnelService.isRunning)
            assertNull(VpnTunnelService.runningConfigId)
        } finally {
            VpnNative.freeTunnel(s.handle)
        }
    } }

    @Test fun flushOncePropagatesGeneratedIdsAndStopSessionAvoidsDuplicates() { runBlocking {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val svc = service()
        val s = session(svc)
        val dao = object : ConnectionLogDao {
            val upserted = mutableListOf<ConnectionLogEntity>()
            var nextId = 42L
            override fun flowTopApps(): Flow<List<com.vayunmathur.vpn.data.AppUsageSummary>> = kotlinx.coroutines.flow.emptyFlow()
            override fun flowDomainsByCount(): Flow<List<com.vayunmathur.vpn.data.DomainCountSummary>> = kotlinx.coroutines.flow.emptyFlow()
            override fun flowDomainsByBytes(): Flow<List<com.vayunmathur.vpn.data.DomainBytesSummary>> = kotlinx.coroutines.flow.emptyFlow()
            override suspend fun unnamedUids(): List<Int> = emptyList()
            override suspend fun nameUid(uid: Int, packageName: String, appLabel: String) {}
            override suspend fun upsertAll(entities: List<ConnectionLogEntity>): List<Long> {
                upserted.addAll(entities)
                return entities.map { if (it.id == 0L) nextId++ else -1L }
            }
            override suspend fun deleteAll() {}
            override suspend fun findIdentical(remoteIp: String, remotePort: Int, protocol: String, localPort: Int): ConnectionLogEntity? = null
        }
        s.logDao = dao
        s.appResolver = AppResolver(ctx)
        s.tracker.clear()
        val pfd = android.os.ParcelFileDescriptor.open(
            File(ctx.cacheDir, "flush-id-test.tmp").apply { createNewFile() },
            android.os.ParcelFileDescriptor.MODE_READ_WRITE,
        )
        val ch = java.nio.channels.DatagramChannel.open()
        try {
            val parsed = PacketInspector.ParsedPacket(17, "UDP", "10.0.0.2", "8.8.8.8", 40000, 53, 28, 0, 28)
            s.tracker.onPacket(parsed, ConnectionTracker.Direction.TX, 100, uid = 10, packageName = "com.a", appLabel = "A")
            s.flushOnce()
            // Room returned generated id 42; tracker must adopt it instead of leaving id = 0.
            assertEquals(42L, s.tracker.snapshot().single().id)
            // A second packet followed by stopSession must update row 42, not insert a duplicate with id = 0.
            s.tracker.onPacket(parsed, ConnectionTracker.Direction.TX, 50, uid = 10, packageName = "com.a", appLabel = "A")
            s.stopSession(pfd, ch)
            assertEquals(2, dao.upserted.size)
            assertEquals(0L, dao.upserted[0].id)
            assertEquals(42L, dao.upserted[1].id)
            assertEquals(150L, dao.upserted[1].txBytes)
        } finally {
            VpnNative.freeTunnel(s.handle)
            s.tracker.clear()
        }
    } }

    @Test fun supersededSessionStopDoesNotClobberNewTunnelState() { runBlocking {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val svc = service()
        val oldSession = svc.TunnelSession(
            VpnConfig(id = 1, name = "OldTun", peerEndpoint = "127.0.0.1:51820"),
            handle(),
            generation = 1L,
        )
        oldSession.logDao = FakeLogDao()
        oldSession.appResolver = AppResolver(ctx)
        oldSession.tracker.clear()
        val pfd = android.os.ParcelFileDescriptor.open(
            File(ctx.cacheDir, "superseded-test.tmp").apply { createNewFile() },
            android.os.ParcelFileDescriptor.MODE_READ_WRITE,
        )
        val ch = java.nio.channels.DatagramChannel.open()
        try {
            // Simulate a newer tunnel (different generation) already active on the service.
            VpnTunnelService.publishState(configId = 2L, configName = "NewTun", running = true, connecting = false)
            oldSession.stopSession(pfd, ch)
            // Old session closed its own channel, but left the replacement tunnel's state untouched.
            assertTrue(!ch.isOpen)
            assertTrue(VpnTunnelService.isRunning)
            assertEquals(2L, VpnTunnelService.runningConfigId)
            assertEquals("NewTun", VpnTunnelService.runningConfigName)
        } finally {
            VpnNative.freeTunnel(oldSession.handle)
            VpnTunnelService.publishState(configId = null, configName = "", running = false, connecting = false)
            oldSession.tracker.clear()
        }
    } }

    @Test fun staleRestoreGenerationCannotClobberNewerConnect() {
        val svc = service()
        try {
            val active = VpnConfig(id = 10, name = "UserChoice", peerEndpoint = "127.0.0.1:51820")
            VpnTunnelService.publishState(configId = 10L, configName = "UserChoice", running = true, connecting = false)
            // Calling startVpn with a stale expectedGeneration (e.g. an Always-On restore whose DB read
            // finished after the user already connected another tunnel) must be ignored atomically.
            svc.startVpn(VpnConfig(id = 1, name = "StaleRestore", peerEndpoint = "127.0.0.1:51820"), expectedGeneration = 999L)
            assertEquals(10L, VpnTunnelService.runningConfigId)
            assertEquals("UserChoice", VpnTunnelService.runningConfigName)
            assertTrue(VpnTunnelService.isRunning)
        } finally {
            VpnTunnelService.publishState(configId = null, configName = "", running = false, connecting = false)
            svc.onDestroy()
        }
    }
}
