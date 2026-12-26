package com.vayunmathur.cast.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.cast.platform.CastController
import com.vayunmathur.cast.platform.ReceiverController
import com.vayunmathur.cast.platform.ReceiverUiState
import com.vayunmathur.cast.protocol.AudioCodec
import com.vayunmathur.cast.protocol.Bye
import com.vayunmathur.cast.protocol.CodecLimits
import com.vayunmathur.cast.protocol.ContentReady
import com.vayunmathur.cast.protocol.ContentSession
import com.vayunmathur.cast.protocol.ControlCodec
import com.vayunmathur.cast.protocol.ControlFraming
import com.vayunmathur.cast.protocol.ControlMessage
import com.vayunmathur.cast.protocol.DecoderLimits
import com.vayunmathur.cast.protocol.DisplayMode
import com.vayunmathur.cast.protocol.Hello
import com.vayunmathur.cast.protocol.PROTOCOL_VERSION
import com.vayunmathur.cast.protocol.PairFailed
import com.vayunmathur.cast.protocol.PairOk
import com.vayunmathur.cast.protocol.PairProof
import com.vayunmathur.cast.protocol.PairRequired
import com.vayunmathur.cast.protocol.PairResult
import com.vayunmathur.cast.protocol.PairingGate
import com.vayunmathur.cast.protocol.Ping
import com.vayunmathur.cast.protocol.ProtocolBase64
import com.vayunmathur.cast.protocol.SealedSecret
import com.vayunmathur.cast.protocol.SecretSealing
import com.vayunmathur.cast.protocol.SessionKeys
import com.vayunmathur.cast.protocol.StreamConfig
import com.vayunmathur.cast.protocol.StreamReady
import com.vayunmathur.cast.protocol.Transcript
import com.vayunmathur.cast.protocol.TvIdentity
import com.vayunmathur.cast.protocol.VideoCodec
import com.vayunmathur.e2ee.E2eeKeyStore
import com.vayunmathur.e2ee.PqcIdentity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Shared deterministic helpers and loopback TV peer for `:cast` instrumented E2E tests. */
internal object CastE2eHarness {
    const val CONTENT_TIMEOUT_MS = 20_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val REFRESH_DESC = "Refresh"

    private const val POLL_MS = 200L
    private const val NANOS_PER_MS = 1_000_000L

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun grantAllPermissions(instrumentation: Instrumentation) {
        val ctx = instrumentation.targetContext
        grantAll(instrumentation.uiAutomation, ctx.packageManager, ctx.packageName)
    }

    fun grantAll(
        ua: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info =
            try {
                pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
                // Not headlessly grantable; content assertions report any real gate.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions report any real gate.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                ua.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this platform release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    fun resetCastState(context: Context) {
        runBlocking {
            CastController.connectJob?.cancel()
            CastController.connectJob = null
            CastController.teardown()
            CastController.onContentSessionEnded = null
            CastController.onPlaybackCommand = null
            CastController.onTvPlaybackState = null
            CastController.contentAppLabel = ""
            CastController.pendingMirror = true
        }
        val discovery = CastController.discovery(context)
        discovery.clear()
        discovery.localNetworkBlockedMutable.value = false
        ReceiverController.stop()
        ReceiverController.forgetPlayback()
        ReceiverController.mutableState.value = ReceiverUiState()
    }

    fun launchMain(instrumentation: Instrumentation): UiDevice {
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            pollObject(device, By.text(PERMISSION_GATE_TITLE), GATE_TIMEOUT_MS),
        )
        return device
    }

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    /**
     * Material3 `Button`/`IconButton` puts `enabled=false` on the clickable ancestor container,
     * not the inner `TextView` or `contentDescription` icon child.
     */
    fun isControlEnabled(node: UiObject2): Boolean {
        var current: UiObject2? = node
        while (current != null) {
            if (!current.isEnabled) return false
            if (current.isClickable) return true
            current = current.parent
        }
        return node.isEnabled
    }

    private fun pollObject(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long,
    ): UiObject2? {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (true) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            if (System.nanoTime() >= deadline) return null
            Thread.sleep(POLL_MS)
        }
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val found = pollObject(device, By.text(text), timeoutMs)
        assertNotNull("never appeared: $text", found)
        return found!!
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val found = pollObject(device, By.desc(desc), timeoutMs)
        assertNotNull("never appeared (desc): $desc", found)
        return found!!
    }

    fun waitAny(
        device: UiDevice,
        vararg texts: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): String {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            clearA11yCache()
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            for (t in texts) device.findObject(By.textContains(t))?.let { return t }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun waitGone(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val gone = pollUntil(timeoutMs) { device.findObject(By.text(text)) == null }
        assertTrue("still visible after ${timeoutMs}ms: $text", gone)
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

    fun setPairCode(
        device: UiDevice,
        code: String,
    ) {
        val fields = device.findObjects(By.clazz("android.widget.EditText"))
        assertTrue("pairing card showed no code input field", fields.isNotEmpty())
        val field = fields.first()
        field.click()
        field.setText(code)
    }

    fun closedLoopbackPort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
}

private class InMemoryE2eeKeyStore : E2eeKeyStore {
    private val map = HashMap<String, ByteArray>()

    override suspend fun getBytes(name: String): ByteArray? = map[name]

    override suspend fun setBytes(
        name: String,
        value: ByteArray,
        onlyIfAbsent: Boolean,
    ) {
        if (!onlyIfAbsent || name !in map) map[name] = value
    }
}

/**
 * Deterministic loopback TV receiver speaking the real `:cast:protocol` E2EE handshake
 * (ML-KEM `PqcIdentity` + AES-256-GCM `ControlCodec` + `PairingGate`) over `127.0.0.1`.
 */
internal class LoopbackTvPeer(
    val receiverId: String,
    val receiverName: String = "Living Room TV",
    val version: Int = PROTOCOL_VERSION,
    codes: List<String> = listOf(DEFAULT_CODE, ROTATED_CODE),
    private val identityOverride: ControlMessage? = null,
) {
    private val codeSequence = codes
    private val codeIndex = AtomicInteger(0)
    private val identity: PqcIdentity =
        runBlocking {
            PqcIdentity.loadOrCreate(InMemoryE2eeKeyStore(), "e2eTv")
        }

    private fun newGate(): PairingGate =
        PairingGate {
            val idx = codeIndex.getAndIncrement()
            codeSequence[idx.coerceAtMost(codeSequence.lastIndex)]
        }

    val received = CopyOnWriteArrayList<ControlMessage>()

    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort

    @Volatile private var closed = false

    @Volatile private var activeSocket: Socket? = null

    @Volatile private var rememberedKey: ByteArray? = null

    private val worker = thread(name = "e2e-loopback-tv", isDaemon = true) { acceptLoop() }

    private fun acceptLoop() {
        while (!closed) {
            val client =
                try {
                    server.accept()
                } catch (_: IOException) {
                    return
                }
            activeSocket = client
            try {
                handleClient(client)
            } catch (_: IOException) {
                // Ordinary client disconnect or test teardown.
            } finally {
                runCatching { client.close() }
                if (activeSocket === client) activeSocket = null
            }
        }
    }

    private fun handleClient(client: Socket) {
        val codec = ControlCodec()
        val input = DataInputStream(client.inputStream.buffered())
        val output = DataOutputStream(client.outputStream.buffered())
        val transcript = Transcript()

        val helloBody = ControlFraming.read(input) ?: return
        val hello = codec.decode(helloBody) as? Hello ?: return
        received += hello
        transcript.add(helloBody)

        val limits =
            DecoderLimits(
                videoCodecs =
                    listOf(
                        CodecLimits(VideoCodec.Hevc, 1920, 1080, 60, 12_000_000),
                        CodecLimits(VideoCodec.Av1, 1920, 1080, 60, 12_000_000),
                    ),
                audioCodecs = listOf(AudioCodec.Opus),
            )
        val identityMessage =
            identityOverride ?: TvIdentity(
                version = version,
                receiverName = receiverName,
                receiverId = receiverId,
                publicBundle = ProtocolBase64.encode(identity.publicBundle),
                limits = limits,
                displayModes = listOf(DisplayMode(1920, 1080, 60f)),
            )
        transcript.add(send(output, codec, identityMessage))
        if (identityOverride != null) {
            while (ControlFraming.read(input) != null) Unit
            return
        }

        val sealedBody = ControlFraming.read(input) ?: return
        val sealed = codec.decode(sealedBody) as? SealedSecret ?: return
        received += sealed
        transcript.add(sealedBody)
        val secret =
            SecretSealing.open(
                identity,
                ProtocolBase64.decode(sealed.sealed) ?: return,
            ) ?: return
        val keys = SessionKeys.of(secret)
        codec.useSessionKey(keys.control)
        val frozen = transcript.value()

        val storedKey = rememberedKey
        var needCode = !(hello.paired && storedKey != null)
        var gate: PairingGate? = null
        if (needCode) {
            val activeGate = newGate().also { gate = it }
            send(output, codec, PairRequired(code = true, attemptsLeft = activeGate.attemptsLeft))
        } else {
            send(output, codec, PairRequired(code = false))
        }

        while (!closed) {
            val body = ControlFraming.read(input) ?: return
            val message = codec.decode(body) ?: return
            received += message
            when (message) {
                is PairProof -> {
                    val bytes = ProtocolBase64.decode(message.proof) ?: ByteArray(0)
                    if (needCode) {
                        val activeGate = gate ?: newGate().also { gate = it }
                        when (val result = activeGate.verifyCode(keys, frozen, bytes)) {
                            is PairResult.Ok -> {
                                rememberedKey = result.deviceKey
                                send(output, codec, PairOk(result.deviceKey?.let { ProtocolBase64.encode(it) }))
                            }
                            is PairResult.Wrong ->
                                send(output, codec, PairFailed(result.attemptsLeft, result.codeChanged))
                        }
                    } else {
                        val key = storedKey ?: ByteArray(0)
                        val activeGate = gate ?: newGate().also { gate = it }
                        when (activeGate.verifyDevice(keys, frozen, key, bytes)) {
                            is PairResult.Ok -> send(output, codec, PairOk(null))
                            is PairResult.Wrong -> {
                                needCode = true
                                val freshGate = newGate().also { gate = it }
                                send(output, codec, PairRequired(code = true, attemptsLeft = freshGate.attemptsLeft))
                            }
                        }
                    }
                }
                is StreamConfig ->
                    send(output, codec, StreamReady(udpPort = STREAM_PORT, audioSsrc = 111L, videoSsrc = 222L))
                is ContentSession ->
                    send(output, codec, ContentReady(true, ""))
                is Ping -> send(output, codec, Ping)
                is Bye -> return
                else -> Unit
            }
        }
    }

    private fun send(
        output: DataOutputStream,
        codec: ControlCodec,
        message: ControlMessage,
    ): ByteArray {
        val body = codec.encode(message)
        synchronized(output) {
            output.write(ControlFraming.encode(body))
            output.flush()
        }
        return body
    }

    fun close() {
        closed = true
        runCatching { activeSocket?.close() }
        runCatching { server.close() }
        worker.join(2_000)
    }

    companion object {
        const val DEFAULT_CODE = "482915"
        const val ROTATED_CODE = "739104"
        private const val STREAM_PORT = 45_678
    }
}
