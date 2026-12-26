package com.vayunmathur.remote.ui

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.remote.data.RemotePrefs
import com.vayunmathur.remote.domain.InputMode
import com.vayunmathur.remote.domain.PairingProtocol
import com.vayunmathur.remote.domain.ProtoWire
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.SavedTv
import com.vayunmathur.remote.intents.LaunchIntentContract
import com.vayunmathur.remote.network.ClientIdentity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/**
 * Shared deterministic test harness and loopback Android TV Remote Protocol v2 servers
 * for `:remote` instrumented E2E tests.
 *
 * Uses UiDevice (UIAutomator) polling rather than Compose Espresso rules because Compose's
 * Espresso idle-sync reflects on hidden InputManager APIs absent on current Android releases.
 * All network interactions run over loopback `127.0.0.1` mTLS sockets so every user action
 * and wire state is exercised deterministically and 100% offline.
 */
internal object RemoteE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val WIRE_TIMEOUT_MS = 10_000L
    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    const val FIXED_CONNECTED_AT_PRIMARY_MS = 1_700_000_060_000L
    const val FIXED_CONNECTED_AT_SECONDARY_MS = 1_700_000_000_000L

    private const val POLL_MS = 150L
    private const val NANOS_PER_MS = 1_000_000L
    private const val MAX_SCROLLS = 5
    private const val SCROLL_STEPS = 12
    private const val SCROLL_SETTLE_MS = 300L
    private const val PAIR_PORT_BASE = 38_466
    private const val PAIR_PORT_ATTEMPTS = 80
    private val FIXED_PAIRING_NONCE = byteArrayOf(0x4B, 0x2C)

    private val loopbackAddress: InetAddress = InetAddress.getByName("127.0.0.1")

    val phoneIdentity: ClientIdentity by lazy { ClientIdentity.generate("E2E Pixel Phone") }
    val primaryTvIdentity: ClientIdentity by lazy { ClientIdentity.generate("E2E Living Room TV") }
    val rotatedTvIdentity: ClientIdentity by lazy { ClientIdentity.generate("E2E Rotated TV") }

    val primaryTvCertSha256: String by lazy { ClientIdentity.sha256Hex(primaryTvIdentity.certificate) }
    val rotatedTvCertSha256: String by lazy { ClientIdentity.sha256Hex(rotatedTvIdentity.certificate) }

    val primaryPairingSecret: PairingFixtureSecret by lazy {
        computePairingSecret(phoneIdentity, primaryTvIdentity)
    }

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun targetContext(): Context = instrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun grantAllRequestedPermissions() {
        val inst = instrumentation()
        val context = inst.targetContext
        val pkg = context.packageName
        val info =
            try {
                context.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                inst.uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
                // Not headlessly grantable on this API level; assertions handle runtime state.
            } catch (_: IOException) {
                // Shell pipe failed; assertions below report any blocked gate.
            }
        }
    }

    /** Clears all saved TVs and resets UI preferences while preserving the deterministic client key. */
    fun resetRemotePrefs(
        inputMode: InputMode = InputMode.DPAD,
        hardwareVolumeKeys: Boolean = true,
    ) {
        val prefs = RemotePrefs(targetContext())
        runBlocking {
            val existing = prefs.readStartupSnapshot().savedTvs
            for (tv in existing) {
                prefs.removeSavedTv(tv.id)
            }
            prefs.setLastDeviceId(null)
            prefs.setInputMode(inputMode)
            prefs.setHardwareVolumeKeys(hardwareVolumeKeys)
            prefs.saveClientIdentity(phoneIdentity.toStored())
        }
    }

    /** Seeds deterministic [SavedTv] records and UI preferences into [RemotePrefs]. */
    fun seedSavedTvs(
        tvs: List<SavedTv>,
        lastDeviceId: String? = tvs.firstOrNull()?.id,
        inputMode: InputMode = InputMode.DPAD,
        hardwareVolumeKeys: Boolean = true,
    ) {
        resetRemotePrefs(inputMode = inputMode, hardwareVolumeKeys = hardwareVolumeKeys)
        val prefs = RemotePrefs(targetContext())
        runBlocking {
            for (tv in tvs) {
                prefs.upsertSavedTv(tv)
            }
            prefs.setLastDeviceId(lastDeviceId)
        }
    }

    fun readSavedTvs(): List<SavedTv> = runBlocking { RemotePrefs(targetContext()).readStartupSnapshot().savedTvs }

    fun launchApp(
        deviceIdExtra: String? = null,
        waitForSelector: BySelector = By.text("TV Remote"),
    ): UiDevice {
        grantAllRequestedPermissions()
        val context = targetContext()
        val pkg = context.packageName
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (deviceIdExtra != null) {
            intent.putExtra(LaunchIntentContract.EXTRA_DEVICE_ID, deviceIdExtra)
        }
        context.startActivity(intent)
        val uiDevice = device()
        assertNotNull(
            "expected screen matching $waitForSelector never appeared after launch",
            uiDevice.wait(Until.findObject(waitForSelector), CONTENT_TIMEOUT_MS),
        )
        return uiDevice
    }

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { instrumentation().uiAutomation.clearCache() }
        }
    }

    /**
     * Resolves the clickable ancestor container for a Compose Material3 button/icon-button node
     * and returns its `enabled` state, since Material3 places `enabled=false` on the outer
     * clickable container rather than inner `TextView` or `contentDescription` children.
     */
    fun isControlEnabled(
        device: UiDevice,
        selector: BySelector,
    ): Boolean? {
        clearA11yCache()
        return try {
            val node = device.findObject(selector) ?: return null
            var current: UiObject2? = node
            while (current != null && !current.isClickable) {
                current = current.parent
            }
            (current ?: node).isEnabled
        } catch (_: StaleObjectException) {
            null
        }
    }

    fun pollUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            clearA11yCache()
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        clearA11yCache()
        return condition()
    }

    fun scrollToObject(
        device: UiDevice,
        selector: BySelector,
    ): UiObject2? {
        repeat(MAX_SCROLLS) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            device.swipe(
                device.displayWidth / 2,
                device.displayHeight * 3 / 4,
                device.displayWidth / 2,
                device.displayHeight / 4,
                SCROLL_STEPS,
            )
            Thread.sleep(SCROLL_SETTLE_MS)
        }
        clearA11yCache()
        return device.findObject(selector)
    }

    fun setFieldText(
        field: UiObject2,
        text: String,
    ) {
        field.click()
        field.setText(text)
    }

    /** Returns a loopback port that is closed so TCP connects fail immediately with ECONNREFUSED. */
    fun allocateRefusedLoopbackPort(): Int = ServerSocket(0, 1, loopbackAddress).use { it.localPort }

    /**
     * Binds two contiguous loopback SSL server sockets `(remotePort, remotePort + 1)` so
     * [com.vayunmathur.remote.domain.HostValidation.pairingPortFor] hits the pairing server.
     */
    fun openContiguousLoopbackSockets(
        tvIdentity: ClientIdentity,
        remoteNeedsClientAuth: Boolean = true,
    ): Pair<SSLServerSocket, SSLServerSocket> {
        val ctx = tvIdentity.sslContext(ClientIdentity.pairingTrustManager {})
        for (offset in 0 until PAIR_PORT_ATTEMPTS) {
            val remotePort = PAIR_PORT_BASE + offset * 2
            val pairingPort = remotePort + 1
            var remoteSocket: SSLServerSocket? = null
            var pairingSocket: SSLServerSocket? = null
            try {
                remoteSocket =
                    (ctx.serverSocketFactory.createServerSocket(remotePort, 4, loopbackAddress) as SSLServerSocket)
                        .apply {
                            reuseAddress = true
                            if (remoteNeedsClientAuth) needClientAuth = true else wantClientAuth = true
                        }
                pairingSocket =
                    (ctx.serverSocketFactory.createServerSocket(pairingPort, 4, loopbackAddress) as SSLServerSocket)
                        .apply {
                            reuseAddress = true
                            wantClientAuth = true
                        }
                return remoteSocket to pairingSocket
            } catch (_: BindException) {
                runCatching { pairingSocket?.close() }
                runCatching { remoteSocket?.close() }
            }
        }
        throw AssertionError("could not allocate contiguous loopback TLS port pair")
    }

    fun openStandaloneLoopbackSocket(
        tvIdentity: ClientIdentity,
        needClientAuth: Boolean = true,
    ): SSLServerSocket {
        val ctx = tvIdentity.sslContext(ClientIdentity.pairingTrustManager {})
        return (ctx.serverSocketFactory.createServerSocket(0, 4, loopbackAddress) as SSLServerSocket).apply {
            reuseAddress = true
            if (needClientAuth) this.needClientAuth = true else this.wantClientAuth = true
        }
    }

    fun wrongHexCodeFor(validCode: String): String {
        val flipped = if (validCode.first() == '0') '1' else '0'
        return flipped + validCode.drop(1)
    }

    private fun computePairingSecret(
        phone: ClientIdentity,
        tv: ClientIdentity,
    ): PairingFixtureSecret {
        val phonePub = phone.certificate.publicKey as RSAPublicKey
        val tvPub = tv.certificate.publicKey as RSAPublicKey
        val digest =
            MessageDigest.getInstance("SHA-256").run {
                update(PairingProtocol.run { phonePub.modulus.toUnsignedBytes() })
                update(PairingProtocol.run { phonePub.publicExponent.toUnsignedBytes() })
                update(PairingProtocol.run { tvPub.modulus.toUnsignedBytes() })
                update(PairingProtocol.run { tvPub.publicExponent.toUnsignedBytes() })
                update(FIXED_PAIRING_NONCE)
                digest()
            }
        val code =
            "%02X%02X%02X".format(
                Locale.US,
                digest[0].toInt() and 0xFF,
                FIXED_PAIRING_NONCE[0].toInt() and 0xFF,
                FIXED_PAIRING_NONCE[1].toInt() and 0xFF,
            )
        return PairingFixtureSecret(digest = digest, code = code)
    }
}

internal data class PairingFixtureSecret(
    val digest: ByteArray,
    val code: String,
)

/** Loopback mTLS Android TV pairing server speaking port-6467 protocol v2. */
internal class LoopbackPairingServer(
    private val serverSocket: SSLServerSocket,
    private val serverName: String = "Living Room TV",
    private val expectedDigest: ByteArray = RemoteE2eHarness.primaryPairingSecret.digest,
) : Closeable {
    private val running = AtomicBoolean(true)
    val port: Int = serverSocket.localPort
    private val worker: Thread =
        thread(isDaemon = true, name = "e2e-pairing-server-$port") {
            while (running.get() && !serverSocket.isClosed) {
                val client =
                    try {
                        serverSocket.accept() as SSLSocket
                    } catch (_: IOException) {
                        break
                    }
                handleClient(client)
            }
        }

    private fun handleClient(socket: SSLSocket) {
        runCatching {
            socket.use { sock ->
                sock.soTimeout = SOCKET_TIMEOUT_MS
                val inp = sock.inputStream
                val out = sock.outputStream
                ProtoWire.readFrame(inp) ?: return
                writePairing(out, PairingProtocol.Payload.PairingRequestAck(serverName))
                val optFrame = ProtoWire.readFrame(inp) ?: return
                val opt = PairingProtocol.decode(optFrame)
                ProtoWire.writeFrame(out, PairingProtocol.encode(opt))
                ProtoWire.readFrame(inp) ?: return
                writePairing(out, PairingProtocol.Payload.PairingConfigurationAck)
                while (running.get() && !sock.isClosed) {
                    val secFrame = ProtoWire.readFrame(inp) ?: break
                    val sec = PairingProtocol.decode(secFrame)
                    val received = (sec.payload as? PairingProtocol.Payload.PairingSecret)?.secret ?: break
                    val ok = received.contentEquals(expectedDigest)
                    val status = if (ok) PairingProtocol.STATUS_OK else PairingProtocol.STATUS_BAD_SECRET
                    writePairing(out, PairingProtocol.Payload.PairingSecretAck(expectedDigest), status)
                    if (ok) break
                }
            }
        }
    }

    private fun writePairing(
        out: OutputStream,
        payload: PairingProtocol.Payload,
        status: Int = PairingProtocol.STATUS_OK,
    ) {
        ProtoWire.writeFrame(out, PairingProtocol.encode(PairingProtocol.Message(status = status, payload = payload)))
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket.close() }
        runCatching { worker.join(2_000) }
    }

    private companion object {
        const val SOCKET_TIMEOUT_MS = 15_000
    }
}

/** Loopback mTLS Android TV remote control server speaking port-6466 protocol v2. */
internal class LoopbackRemoteServer(
    private val serverSocket: SSLServerSocket,
    private val initialPoweredOn: Boolean = true,
    private val initialVolumeLevel: Int = 12,
    private val initialVolumeMax: Int = 25,
    private val initialVolumeMuted: Boolean = false,
    private val initialAppPackage: String = "com.google.android.youtube.tv",
    private val initialImeCounter: Int = 3,
    private val initialFieldLabel: String = "Search",
) : Closeable {
    private val running = AtomicBoolean(true)
    private val writeLock = Any()
    private val activeOutput = AtomicReference<OutputStream?>(null)
    private val activeSocket = AtomicReference<SSLSocket?>(null)
    private val handshakeLatch = CountDownLatch(1)

    val port: Int = serverSocket.localPort
    val receivedMessages = CopyOnWriteArrayList<RemoteProtocol.Message>()

    private val worker: Thread =
        thread(isDaemon = true, name = "e2e-remote-server-$port") {
            while (running.get() && !serverSocket.isClosed) {
                val client =
                    try {
                        serverSocket.accept() as SSLSocket
                    } catch (_: IOException) {
                        break
                    }
                handleClient(client)
            }
        }

    fun awaitConnected(timeoutMs: Long = RemoteE2eHarness.CONTENT_TIMEOUT_MS): Boolean =
        handshakeLatch.await(timeoutMs, TimeUnit.MILLISECONDS)

    fun awaitMessage(
        timeoutMs: Long = RemoteE2eHarness.WIRE_TIMEOUT_MS,
        predicate: (RemoteProtocol.Message) -> Boolean,
    ): Boolean = RemoteE2eHarness.pollUntil(timeoutMs) { receivedMessages.any(predicate) }

    fun sendPower(poweredOn: Boolean) {
        sendLive(RemoteProtocol.Message.Start(poweredOn))
    }

    fun sendVolume(
        level: Int,
        max: Int,
        muted: Boolean,
    ) {
        sendLive(RemoteProtocol.Message.SetVolumeLevel("TV", max, level, muted))
    }

    fun sendImeUpdate(
        imeCounter: Int,
        appPackage: String,
        label: String,
        value: String = "",
        fieldCounter: Int = 1,
    ) {
        sendLive(
            RemoteProtocol.Message.ImeKeyInject(
                imeCounter = imeCounter,
                appPackage = appPackage,
                textFieldStatus =
                    RemoteProtocol.TextFieldStatus(
                        counterField = fieldCounter,
                        value = value,
                        label = label,
                    ),
            ),
        )
    }

    private fun handleClient(socket: SSLSocket) {
        activeSocket.set(socket)
        var outRef: OutputStream? = null
        runCatching {
            socket.use { sock ->
                sock.soTimeout = SOCKET_TIMEOUT_MS
                sock.startHandshake()
                val inp = sock.inputStream
                val out = sock.outputStream
                outRef = out
                activeOutput.set(out)
                sendFrame(
                    out,
                    RemoteProtocol.Message.Configure(
                        RemoteProtocol.SUPPORTED_FEATURES,
                        RemoteProtocol.DeviceInfo("Chromecast", "Google"),
                    ),
                )
                ProtoWire.readFrame(inp) ?: return
                sendFrame(out, RemoteProtocol.Message.SetActive(RemoteProtocol.SUPPORTED_FEATURES))
                ProtoWire.readFrame(inp) ?: return
                sendInitialStatus(out)
                handshakeLatch.countDown()
                while (running.get() && !sock.isClosed) {
                    val frame = ProtoWire.readFrame(inp) ?: break
                    receivedMessages += RemoteProtocol.decode(frame)
                }
            }
        }
        if (outRef != null) activeOutput.compareAndSet(outRef, null)
        activeSocket.compareAndSet(socket, null)
    }

    private fun sendInitialStatus(out: OutputStream) {
        sendFrame(out, RemoteProtocol.Message.Start(initialPoweredOn))
        sendFrame(
            out,
            RemoteProtocol.Message.SetVolumeLevel(
                playerModel = "TV",
                volumeMax = initialVolumeMax,
                volumeLevel = initialVolumeLevel,
                volumeMuted = initialVolumeMuted,
            ),
        )
        if (initialAppPackage.isNotEmpty() || initialImeCounter > 0) {
            sendFrame(
                out,
                RemoteProtocol.Message.ImeKeyInject(
                    imeCounter = initialImeCounter,
                    appPackage = initialAppPackage,
                    textFieldStatus =
                        RemoteProtocol.TextFieldStatus(
                            counterField = 1,
                            value = "",
                            label = initialFieldLabel,
                        ),
                ),
            )
        }
        sendFrame(out, RemoteProtocol.Message.PingRequest(val1 = 77))
    }

    private fun sendLive(message: RemoteProtocol.Message) {
        val out = activeOutput.get() ?: return
        runCatching { sendFrame(out, message) }
    }

    private fun sendFrame(
        out: OutputStream,
        message: RemoteProtocol.Message,
    ) {
        synchronized(writeLock) {
            ProtoWire.writeFrame(out, RemoteProtocol.encode(message))
        }
    }

    override fun close() {
        running.set(false)
        runCatching { activeSocket.getAndSet(null)?.close() }
        runCatching { serverSocket.close() }
        runCatching { worker.join(2_000) }
    }

    private companion object {
        const val SOCKET_TIMEOUT_MS = 30_000
    }
}
