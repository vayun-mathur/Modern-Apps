package com.vayunmathur.cast.tv.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.cast.protocol.ControlCodec
import com.vayunmathur.cast.protocol.ControlFraming
import com.vayunmathur.cast.protocol.Hello
import com.vayunmathur.cast.protocol.MACAST_SERVICE_TYPE
import com.vayunmathur.cast.protocol.ProtocolBase64
import com.vayunmathur.cast.protocol.SealedSecret
import com.vayunmathur.cast.protocol.SecretSealing
import com.vayunmathur.cast.protocol.SessionKeys
import com.vayunmathur.cast.protocol.TvIdentity
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cast TV pairing + failure e2e, complementing FullE2eTest (launch/ready).
 *
 * Both tests talk the real :cast:protocol handshake to the receiver the
 * app process is advertising, discovered over NSD on the same LAN —
 * nothing is faked on the TV side:
 * - Pairing: HELLO (current version) -> TV_IDENTITY -> SEALED_SECRET
 *   (session secret sealed to the TV's ML-KEM bundle via
 *   [SecretSealing], exactly as the phone sender does) drives the
 *   receiver into its Pairing phase, and the pairing-code screen is
 *   asserted on the UI ("Enter this code on your phone", the sender
 *   name, a shown code). The proof is never sent: without a human
 *   reading the code the session cannot complete, and the socket is
 *   closed with the pairing screen as the asserted end state.
 * - Failed: HELLO with an unsupported protocol version is refused by
 *   the handshake, which puts ReceiverPhase.Failed(Handshake) on
 *   screen ("Stream stopped") — a real bad connect attempt, not a
 *   state injected into the UI.
 *
 * LAN_REQUIRED (explicit): both tests need mDNS discovery of the
 * receiver on a real network. Where NSD finds nothing (isolated
 * emulator networking), the test is skipped by assumption with that
 * reason instead of passing silently.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync
 * reflects on hidden InputManager APIs that no longer exist on current
 * releases. Text polling works for TV Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class CastTvPairingE2eTest {

    @Test
    fun pairingHandshake_showsPairingCodeScreen() {
        val device = launchReceiver()
        val endpoint = discoverReceiver()
        assumeTrue(
            "LAN_REQUIRED: receiver not discoverable over NSD ($MACAST_SERVICE_TYPE); " +
                "pairing needs the sender and receiver on one LAN",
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

            // Seal a fresh session secret to the TV's bundle and send it:
            // past this point the receiver offers pairing and shows the code.
            val bundle = ProtocolBase64.decode(identity!!.publicBundle)
            assertNotNull("TV identity carried no decodable public bundle", bundle)
            val secret = SessionKeys.newSecret()
            val sealed = SecretSealing.seal(bundle!!, secret)
            send(output, codec, SealedSecret(sealed = ProtocolBase64.encode(sealed)))
            codec.useSessionKey(SessionKeys.of(secret).control)

            assertNotNull(
                "pairing title never appeared after the sealed-secret handshake",
                device.wait(Until.findObject(By.text(PAIR_TITLE)), CONTENT_TIMEOUT_MS),
            )
            assertNotNull(
                "pairing screen does not name the requesting sender",
                device.wait(Until.findObject(By.text(PAIR_FROM)), CONTENT_TIMEOUT_MS),
            )
            // The code itself: its accessibility description speaks the digits.
            assertTrue(
                "pairing screen showed no pairing code",
                pollUntil(CONTENT_TIMEOUT_MS) {
                    device.findObjects(By.descStartsWith(PAIRING_CODE_DESC_PREFIX)).isNotEmpty()
                },
            )
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun badConnect_wrongProtocolVersion_showsFailedState() {
        val device = launchReceiver()
        val endpoint = discoverReceiver()
        assumeTrue(
            "LAN_REQUIRED: receiver not discoverable over NSD ($MACAST_SERVICE_TYPE); " +
                "a bad connect attempt needs the sender and receiver on one LAN",
            endpoint != null,
        )
        val (host, port) = endpoint!!
        Socket(InetAddress.getByName(host), port).use { socket ->
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val codec = ControlCodec()
            val output = DataOutputStream(socket.outputStream.buffered())
            // Unsupported version: the receiver refuses the greeting and
            // surfaces Failed(Handshake) instead of ever pairing.
            send(
                output,
                codec,
                Hello(version = UNSUPPORTED_VERSION, senderName = SENDER_NAME, senderId = SENDER_ID),
            )
            assertNotNull(
                "failed state never appeared after a wrong-version connect attempt",
                device.wait(Until.findObject(By.text(STREAM_FAILED)), CONTENT_TIMEOUT_MS),
            )
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchReceiver(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        grantAllRequestedPermissions(
            instrumentation.uiAutomation,
            targetContext.packageManager,
            targetContext.packageName,
        )
        // Leanback-only launcher entry: address the exported host explicitly.
        val intent = Intent(Intent.ACTION_MAIN)
            .setComponent(ComponentName(targetContext.packageName, MAIN_ACTIVITY_CLASS))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "receiver ready screen never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(READY_TITLE)), CONTENT_TIMEOUT_MS),
        )
        return device
    }

    /** NSD-discovers this receiver and resolves its control endpoint, or null. */
    private fun discoverReceiver(): Pair<String, Int>? {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return null
        val found = CountDownLatch(1)
        var candidate: NsdServiceInfo? = null
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (candidate == null) {
                    candidate = serviceInfo
                    found.countDown()
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = found.countDown()
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        try {
            nsd.discoverServices(MACAST_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: IllegalArgumentException) {
            return null
        } catch (e: SecurityException) {
            return null
        }
        val discovered = try {
            found.await(DISCOVERY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            false
        }
        try {
            nsd.stopServiceDiscovery(listener)
        } catch (e: IllegalArgumentException) {
            // Discovery already stopped; resolution below reports the outcome.
        }
        val service = candidate?.takeIf { discovered } ?: return null
        val resolved = CountDownLatch(1)
        var endpoint: Pair<String, Int>? = null
        @Suppress("DEPRECATION")
        nsd.resolveService(
            service,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = resolved.countDown()
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.hostAddress
                    if (host != null && serviceInfo.port > 0) endpoint = host to serviceInfo.port
                    resolved.countDown()
                }
            },
        )
        try {
            resolved.await(DISCOVERY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            // Endpoint stays null; the caller's LAN_REQUIRED assumption reports it.
        }
        return endpoint
    }

    private fun send(output: DataOutputStream, codec: ControlCodec, message: com.vayunmathur.cast.protocol.ControlMessage) {
        output.write(ControlFraming.encode(codec.encode(message)))
        output.flush()
    }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not headlessly grantable; the content assertions report it.
            } catch (ignored: IOException) {
                // Shell pipe failed; the content assertions report it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val DISCOVERY_TIMEOUT_MS = 20_000L
        private const val SOCKET_TIMEOUT_MS = 15_000
        private const val POLL_MS = 250L
        private const val NANOS_PER_MS = 1_000_000L
        private const val UNSUPPORTED_VERSION = 999

        private const val MAIN_ACTIVITY_CLASS = "com.vayunmathur.cast.tv.MainActivity"
        private const val SENDER_NAME = "E2E Test Sender"
        private const val SENDER_ID = "e2e-test-sender"

        private const val READY_TITLE = "Ready to receive"
        private const val PAIR_TITLE = "Enter this code on your phone"
        private const val PAIR_FROM = "$SENDER_NAME wants to connect"
        private const val PAIRING_CODE_DESC_PREFIX = "Pairing code"
        private const val STREAM_FAILED = "Stream stopped"
    }
}
