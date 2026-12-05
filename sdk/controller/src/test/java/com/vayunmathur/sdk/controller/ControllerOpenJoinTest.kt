package com.vayunmathur.sdk.controller

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith

/**
 * The open LAN flow: a host that broadcasts itself as open takes a seat for
 * any phone that connects — no pairing code, no host approval — while a host
 * that did not opt in still runs the code flow.
 */
@RunWith(AndroidJUnit4::class)
class ControllerOpenJoinTest {

    private fun await(desc: String, timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out waiting for: $desc")
    }

    private class Harness(openJoin: Boolean) {
        val host = ControllerHost(
            gameId = "kart",
            hostId = "tv-open",
            hostName = "Open TV",
            providePublicBundle = { byteArrayOf(9, 8, 7) },
            unsealSecret = { sealed -> sealed },
            loadDeviceKey = { null },
            saveDeviceKey = { _, _ -> },
            openJoin = openJoin,
        )
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port: Int = server.localPort
        @Volatile var running = true
        private val thread = Thread {
            while (running) {
                try {
                    val accepted = server.accept()
                    val socket = ControllerSocket()
                    socket.attach(accepted)
                    host.accept(socket)
                } catch (_: Exception) {
                    if (running) throw AssertionError("accept failed")
                }
            }
        }.apply { isDaemon = true; start() }

        fun hostInfo(openJoin: Boolean): ControllerHostInfo = ControllerHostInfo(
            id = "tv-open", instanceName = "Open TV (Game Host)", friendlyName = "Open TV",
            host = "127.0.0.1", port = port,
            protocolVersion = ControllerContract.CONTROLLER_PROTOCOL_VERSION, gameId = "kart",
            openJoin = openJoin,
        )

        fun close() {
            running = false
            runCatching { server.close() }
            host.close()
        }
    }

    private fun newClient(id: String): ControllerClient = ControllerClient(
        senderId = id,
        senderName = "Phone $id",
        sealToBundle = { _, secret -> secret },
        loadDeviceKey = { null },
        saveDeviceKey = { _, _ -> },
    )

    @Test
    fun openHostJoinsWithoutAnyCode() {
        val harness = Harness(openJoin = true)
        val client = newClient("phone-open")
        try {
            client.connect(harness.hostInfo(openJoin = true))
            // Straight to PAIRED: no AWAITING_CODE stop, nothing on the host screen.
            await("paired without code") { client.state.value == ClientState.PAIRED }
            assertNull(harness.host.pairingCode)

            client.join("Racer")
            await("joined") { client.state.value == ClientState.JOINED }
            await("host seated phone") {
                harness.host.lobby.value.slots.any { it.playerId == "phone-open" }
            }
            client.sendInput(buttons = ControllerButton.A.bit)
            await("host input") { harness.host.inputs.value.containsKey("phone-open") }

            client.leave()
            await("idle after leave") { client.state.value == ClientState.IDLE }
            await("host freed seat") {
                harness.host.lobby.value.slots.none { it.playerId == "phone-open" }
            }
        } finally {
            client.close()
            harness.close()
        }
    }

    @Test
    fun openHostStillRefusesJoinsWhileRacing() {
        val harness = Harness(openJoin = true)
        val client = newClient("phone-late")
        try {
            harness.host.startRace()
            client.connect(harness.hostInfo(openJoin = true))
            await("paired without code") { client.state.value == ClientState.PAIRED }
            client.join("Late")
            await("join refused") { client.state.value == ClientState.IDLE }
            assertTrue(harness.host.lobby.value.slots.none { it.playerId == "phone-late" })
        } finally {
            client.close()
            harness.close()
        }
    }

    @Test
    fun codedHostStillStopsAtTheCodeForAnOpenSeekingClient() {
        // The generic pad flow is untouched: a host that never opted into open
        // play still puts a code on screen and waits for it.
        val harness = Harness(openJoin = false)
        val client = newClient("phone-coded")
        try {
            client.connect(harness.hostInfo(openJoin = false))
            await("awaiting code") { client.state.value == ClientState.AWAITING_CODE }
            assertTrue(ControllerPairCode.isWellFormed(harness.host.pairingCode ?: ""))
        } finally {
            client.close()
            harness.close()
        }
    }
}
