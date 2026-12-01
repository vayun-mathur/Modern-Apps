package com.vayunmathur.sdk.controller

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith

/**
 * Regression test: a remembered device whose key no longer matches the TV's copy must
 * fall back to the six-digit code on the same session (see
 * [ControllerPairingGate.verifyDevice]), not lose the session and repeat the same
 * failing device proof on every reconnect.
 */
@RunWith(AndroidJUnit4::class)
class ControllerPairingFallbackTest {

    private fun await(desc: String, timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out waiting for: $desc")
    }

    private class Harness(
        val hostKeys: MutableMap<String, ByteArray> = ConcurrentHashMap(),
    ) {
        val host = ControllerHost(
            gameId = "kart",
            hostId = "tv-1",
            hostName = "Test TV",
            providePublicBundle = { byteArrayOf(9, 8, 7) },
            unsealSecret = { sealed -> sealed },
            loadDeviceKey = { hostKeys[it] },
            saveDeviceKey = { id, key -> hostKeys[id] = key },
        )
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port: Int = server.localPort
        @Volatile var running = true

        init {
            Thread {
                while (running) {
                    try {
                        val socket = ControllerSocket()
                        socket.attach(server.accept())
                        host.accept(socket)
                    } catch (_: Exception) {
                        if (running) throw AssertionError("accept failed")
                    }
                }
            }.apply { isDaemon = true }.start()
        }

        fun hostInfo(): ControllerHostInfo = ControllerHostInfo(
            id = "tv-1", instanceName = "Test TV (Game Host)", friendlyName = "Test TV",
            host = "127.0.0.1", port = port,
            protocolVersion = ControllerContract.CONTROLLER_PROTOCOL_VERSION, gameId = "kart",
        )

        fun close() {
            running = false
            runCatching { server.close() }
            host.close()
        }
    }

    @Test
    fun divergentRememberedKeyFallsBackToCodeAndRepairs() {
        val tvKey = ByteArray(32) { 1 }
        val stalePhoneKey = ByteArray(32) { 2 }
        val harness = Harness()
        harness.hostKeys["phone-1"] = tvKey
        val clientKeys = ConcurrentHashMap<String, ByteArray>()
        clientKeys["tv-1"] = stalePhoneKey
        val client = ControllerClient(
            senderId = "phone-1",
            senderName = "Phone phone-1",
            sealToBundle = { _, secret -> secret },
            loadDeviceKey = { clientKeys[it] },
            saveDeviceKey = { hostId, key -> clientKeys[hostId] = key },
        )
        try {
            client.connect(harness.hostInfo())
            // The device proof cannot match, so the TV must put a code on screen and
            // the phone must ask for it instead of ending FAILED.
            await("awaiting code after device-proof mismatch") {
                client.state.value == ClientState.AWAITING_CODE
            }
            val code = assertNotNull(harness.host.pairingCode)
            assertTrue(ControllerPairCode.isWellFormed(code))

            client.proveCode(code)
            await("paired via fallback code") { client.state.value == ClientState.PAIRED }
            // Code pairing mints one fresh device key and both ends persist that same
            // key, replacing the divergent pair that caused the fallback.
            val savedOnPhone = assertNotNull(clientKeys["tv-1"])
            val savedOnTv = assertNotNull(harness.hostKeys["phone-1"])
            assertTrue(savedOnPhone.contentEquals(savedOnTv))
            assertTrue(!savedOnPhone.contentEquals(stalePhoneKey))
            assertTrue(!savedOnPhone.contentEquals(tvKey))

            client.join("Alice")
            await("joined after fallback pairing") { client.state.value == ClientState.JOINED }
            await("host seated phone") {
                harness.host.lobby.value.slots.any { it.playerId == "phone-1" }
            }
        } finally {
            client.close()
            harness.close()
        }
    }
}
