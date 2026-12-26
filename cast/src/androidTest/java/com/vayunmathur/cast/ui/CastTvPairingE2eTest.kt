package com.vayunmathur.cast.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.cast.R
import com.vayunmathur.cast.platform.FormFactor
import com.vayunmathur.cast.platform.ReceiverController
import com.vayunmathur.cast.protocol.ControlCodec
import com.vayunmathur.cast.protocol.ControlFraming
import com.vayunmathur.cast.protocol.ControlMessage
import com.vayunmathur.cast.protocol.Hello
import com.vayunmathur.cast.protocol.MACAST_SERVICE_TYPE
import com.vayunmathur.cast.protocol.ProtocolBase64
import com.vayunmathur.cast.protocol.SealedSecret
import com.vayunmathur.cast.protocol.SecretSealing
import com.vayunmathur.cast.protocol.SessionKeys
import com.vayunmathur.cast.protocol.TvIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Cast TV pairing + failure e2e, complementing [TvFullE2eTest] (launch/ready).
 *
 * Talks the real `:cast:protocol` handshake to the receiver the app process is
 * hosting on TV form factors (discovered via NSD, falling back to the live
 * in-process loopback control port when emulator networking isolates mDNS).
 * On phone form factors (`FormFactor.isTv == false`), skips cleanly via `assumeTrue`.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class CastTvPairingE2eTest {
    @Test
    fun pairingHandshake_showsPairingCodeScreen() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val device = launchReceiver()
        val endpoint = discoverOrLoopbackReceiver()
        assumeTrue(
            "LAN_REQUIRED: receiver not discoverable over NSD ($MACAST_SERVICE_TYPE) or loopback",
            endpoint != null,
        )
        val (host, port) = endpoint!!
        Socket(InetAddress.getByName(host), port).use { socket ->
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val codec = ControlCodec()
            val output = DataOutputStream(socket.outputStream.buffered())
            val input = DataInputStream(socket.inputStream.buffered())

            send(output, codec, Hello(senderName = SENDER_NAME, senderId = SENDER_ID, paired = false))
            val identityBody = ControlFraming.read(input)
            assertNotNull("receiver never answered HELLO with TV_IDENTITY", identityBody)
            val identity = codec.decode(identityBody!!) as? TvIdentity
            assertNotNull("first receiver frame was not TV_IDENTITY", identity)

            val bundle = ProtocolBase64.decode(identity!!.publicBundle)
            assertNotNull("TV identity carried no decodable public bundle", bundle)
            val secret = SessionKeys.newSecret()
            val sealed = SecretSealing.seal(bundle!!, secret)
            send(output, codec, SealedSecret(sealed = ProtocolBase64.encode(sealed)))
            codec.useSessionKey(SessionKeys.of(secret).control)

            assertNotNull(
                "pairing title never appeared after the sealed-secret handshake",
                device.wait(Until.findObject(By.text(ctx.getString(R.string.tv_pair_title))), CONTENT_TIMEOUT_MS),
            )
            assertNotNull(
                "pairing screen does not name the requesting sender",
                device.wait(
                    Until.findObject(By.text(ctx.getString(R.string.tv_pair_from, SENDER_NAME))),
                    CONTENT_TIMEOUT_MS,
                ),
            )
            assertTrue(
                "pairing screen showed no pairing code",
                CastE2eHarness.pollUntil(CONTENT_TIMEOUT_MS) {
                    device.findObjects(By.descStartsWith(PAIRING_CODE_DESC_PREFIX)).isNotEmpty()
                },
            )
        }
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    @Test
    fun badConnect_wrongProtocolVersion_showsFailedState() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val device = launchReceiver()
        val endpoint = discoverOrLoopbackReceiver()
        assumeTrue(
            "LAN_REQUIRED: receiver not discoverable over NSD ($MACAST_SERVICE_TYPE) or loopback",
            endpoint != null,
        )
        val (host, port) = endpoint!!
        Socket(InetAddress.getByName(host), port).use { socket ->
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val codec = ControlCodec()
            val output = DataOutputStream(socket.outputStream.buffered())
            send(
                output,
                codec,
                Hello(version = UNSUPPORTED_VERSION, senderName = SENDER_NAME, senderId = SENDER_ID),
            )
            assertNotNull(
                "failed state never appeared after a wrong-version connect attempt",
                device.wait(Until.findObject(By.text(ctx.getString(R.string.tv_stream_failed))), CONTENT_TIMEOUT_MS),
            )
        }
        assertEquals(ctx.packageName, device.currentPackageName)
    }

    private fun launchReceiver(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        assumeTrue(
            "TV form factor required (FormFactor.isTv is false on phone)",
            FormFactor.isTv(targetContext),
        )
        val device = UiDevice.getInstance(instrumentation)
        CastE2eHarness.grantAll(
            instrumentation.uiAutomation,
            targetContext.packageManager,
            targetContext.packageName,
        )
        val intent =
            Intent(Intent.ACTION_MAIN)
                .setComponent(ComponentName(targetContext.packageName, MAIN_ACTIVITY_CLASS))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "receiver ready screen never appeared; the app may have crashed on launch",
            device.wait(
                Until.findObject(By.text(targetContext.getString(R.string.tv_ready_title))),
                CONTENT_TIMEOUT_MS,
            ),
        )
        return device
    }

    private fun discoverOrLoopbackReceiver(): Pair<String, Int>? {
        val port = ReceiverController.serverSocket?.localPort?.takeIf { it > 0 }
        if (port != null) return "127.0.0.1" to port
        return discoverReceiverViaNsd()
    }

    private fun discoverReceiverViaNsd(): Pair<String, Int>? {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return null
        val found = CountDownLatch(1)
        var candidate: NsdServiceInfo? = null
        val listener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (candidate == null) {
                        candidate = serviceInfo
                        found.countDown()
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

                override fun onDiscoveryStopped(serviceType: String) = Unit

                override fun onStartDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) = found.countDown()

                override fun onStopDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) = Unit
            }
        try {
            nsd.discoverServices(MACAST_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        val discovered =
            try {
                found.await(DISCOVERY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                false
            }
        try {
            nsd.stopServiceDiscovery(listener)
        } catch (_: IllegalArgumentException) {
            // Discovery already stopped.
        }
        val service = candidate?.takeIf { discovered } ?: return null
        val resolved = CountDownLatch(1)
        var endpoint: Pair<String, Int>? = null
        @Suppress("DEPRECATION")
        nsd.resolveService(
            service,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(
                    serviceInfo: NsdServiceInfo,
                    errorCode: Int,
                ) = resolved.countDown()

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.hostAddress
                    if (host != null && serviceInfo.port > 0) endpoint = host to serviceInfo.port
                    resolved.countDown()
                }
            },
        )
        try {
            resolved.await(DISCOVERY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            // Endpoint stays null; caller's assumption reports it.
        }
        return endpoint
    }

    private fun send(
        output: DataOutputStream,
        codec: ControlCodec,
        message: ControlMessage,
    ) {
        output.write(ControlFraming.encode(codec.encode(message)))
        output.flush()
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val DISCOVERY_TIMEOUT_MS = 10_000L
        private const val SOCKET_TIMEOUT_MS = 15_000
        private const val UNSUPPORTED_VERSION = 999

        private const val MAIN_ACTIVITY_CLASS = "com.vayunmathur.cast.MainActivity"
        private const val SENDER_NAME = "E2E Test Sender"
        private const val SENDER_ID = "e2e-test-sender"
        private const val PAIRING_CODE_DESC_PREFIX = "Pairing code"
    }
}
