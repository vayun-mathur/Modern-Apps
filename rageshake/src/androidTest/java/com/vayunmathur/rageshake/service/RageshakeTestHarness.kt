package com.vayunmathur.rageshake.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Binder
import android.os.DeadObjectException
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.Parcel
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.vayunmathur.library.rageshake.RageshakeContract
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal data class CapturedMessage(
    val what: Int,
    val arg1: Int,
    val arg2: Int,
    val obj: Any?,
    val hasData: Boolean,
)

internal class TestClientMessenger(
    name: String,
) : AutoCloseable {
    private val thread = HandlerThread(name).apply { start() }
    private val receivedList = CopyOnWriteArrayList<CapturedMessage>()
    private val queue = LinkedBlockingQueue<CapturedMessage>()

    private val handler =
        object : Handler(thread.looper) {
            override fun handleMessage(msg: Message) {
                val peeked = msg.peekData()
                val captured =
                    CapturedMessage(
                        what = msg.what,
                        arg1 = msg.arg1,
                        arg2 = msg.arg2,
                        obj = msg.obj,
                        hasData = peeked != null && !peeked.isEmpty,
                    )
                receivedList.add(captured)
                queue.offer(captured)
            }
        }

    val messenger: Messenger = Messenger(handler)

    val messages: List<CapturedMessage>
        get() = receivedList.toList()

    fun awaitNextMessage(timeoutMs: Long = RageshakeTestHarness.TIMEOUT_MS): CapturedMessage {
        val message = queue.poll(timeoutMs, TimeUnit.MILLISECONDS)
        assertNotNull("Expected a Messenger message within ${timeoutMs}ms", message)
        return checkNotNull(message)
    }

    fun flush(timeoutMs: Long = RageshakeTestHarness.TIMEOUT_MS) {
        val barrier = CountDownLatch(1)
        assertTrue("Failed to post flush barrier", handler.post { barrier.countDown() })
        assertTrue(
            "Client handler did not drain within ${timeoutMs}ms",
            barrier.await(timeoutMs, TimeUnit.MILLISECONDS),
        )
    }

    override fun close() {
        thread.quitSafely()
    }
}

internal class FakeClientBinder(
    private val failLinkToDeath: Boolean = false,
    private val failTransact: Boolean = false,
) : Binder() {
    @Volatile
    private var lastDeathRecipient: IBinder.DeathRecipient? = null

    private val linkCounter = AtomicInteger(0)
    private val unlinkCounter = AtomicInteger(0)
    private val transactCounter = AtomicInteger(0)

    val linkCount: Int
        get() = linkCounter.get()

    val unlinkCount: Int
        get() = unlinkCounter.get()

    val transactCount: Int
        get() = transactCounter.get()

    val messenger: Messenger = Messenger(this)

    override fun linkToDeath(
        recipient: IBinder.DeathRecipient,
        flags: Int,
    ) {
        if (failLinkToDeath) {
            throw DeadObjectException()
        }
        linkCounter.incrementAndGet()
        lastDeathRecipient = recipient
    }

    override fun unlinkToDeath(
        recipient: IBinder.DeathRecipient,
        flags: Int,
    ): Boolean {
        unlinkCounter.incrementAndGet()
        if (lastDeathRecipient === recipient) {
            lastDeathRecipient = null
        }
        return true
    }

    override fun onTransact(
        code: Int,
        data: Parcel,
        reply: Parcel?,
        flags: Int,
    ): Boolean {
        transactCounter.incrementAndGet()
        if (failTransact) {
            throw DeadObjectException()
        }
        return true
    }

    fun simulateDeath() {
        val recipient = checkNotNull(lastDeathRecipient) { "No DeathRecipient was linked" }
        recipient.binderDied()
    }
}

internal class BoundRageshakeSession(
    private val context: Context,
    private val connection: ServiceConnection,
    val serviceMessenger: Messenger,
    val service: RageshakeService,
) : AutoCloseable {
    private val unbound = AtomicBoolean(false)

    fun sendCommand(
        what: Int,
        replyTo: Messenger?,
    ) {
        val msg = Message.obtain(null, what)
        msg.replyTo = replyTo
        serviceMessenger.send(msg)
        RageshakeTestHarness.drainMainLooper()
    }

    fun register(replyTo: Messenger) = sendCommand(RageshakeContract.MSG_REGISTER, replyTo)

    fun unregister(replyTo: Messenger) = sendCommand(RageshakeContract.MSG_UNREGISTER, replyTo)

    fun clientCount(): Int = RageshakeTestHarness.readOnMain { service.registeredClientCount }

    fun isSensorRegistered(): Boolean = RageshakeTestHarness.readOnMain { service.isSensorRegistered }

    fun feedSample(
        x: Float,
        y: Float,
        z: Float,
        nowMillis: Long,
    ): Boolean = RageshakeTestHarness.readOnMain { service.onAccelerometerSample(x, y, z, nowMillis) }

    fun feedThreeFirmJolts(startMillis: Long): Boolean {
        val jolt = RageshakeTestHarness.FIRM_JOLT_MPS2
        feedSample(jolt, 0f, 0f, startMillis)
        feedSample(jolt, 0f, 0f, startMillis + RageshakeTestHarness.JOLT_STEP_MS)
        return feedSample(jolt, 0f, 0f, startMillis + 2 * RageshakeTestHarness.JOLT_STEP_MS)
    }

    fun unbind() {
        if (unbound.compareAndSet(false, true)) {
            context.unbindService(connection)
        }
    }

    override fun close() {
        unbind()
    }
}

internal object RageshakeTestHarness {
    const val TIMEOUT_MS = 10_000L
    const val GRAVITY_MPS2 = SensorManager.GRAVITY_EARTH
    const val FIRM_JOLT_MPS2 = SensorManager.GRAVITY_EARTH * 3.0f
    const val SUB_THRESHOLD_MPS2 = SensorManager.GRAVITY_EARTH * 2.0f
    const val JOLT_STEP_MS = 300L
    private const val POLL_INTERVAL_MS = 25L

    fun targetContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    fun hasDeviceAccelerometer(context: Context): Boolean {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        return manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
    }

    fun validBindIntent(context: Context): Intent =
        Intent(RageshakeContract.ACTION_RAGESHAKE_SERVICE).setPackage(context.packageName)

    fun bindService(context: Context): BoundRageshakeSession {
        val connected = CountDownLatch(1)
        var remoteBinder: IBinder? = null
        val connection =
            object : ServiceConnection {
                override fun onServiceConnected(
                    name: ComponentName,
                    service: IBinder,
                ) {
                    remoteBinder = service
                    connected.countDown()
                }

                override fun onServiceDisconnected(name: ComponentName) = Unit
            }
        val bound = context.bindService(validBindIntent(context), connection, Context.BIND_AUTO_CREATE)
        assertTrue("bindService returned false for valid rageshake intent", bound)
        assertTrue("Service did not connect within ${TIMEOUT_MS}ms", connected.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))
        drainMainLooper()
        val binder = checkNotNull(remoteBinder) { "onServiceConnected delivered null binder" }
        val instance =
            checkNotNull(readOnMain { RageshakeService.activeInstanceOrNull() }) {
                "RageshakeService active instance was null after bind"
            }
        return BoundRageshakeSession(context, connection, Messenger(binder), instance)
    }

    fun bindExpectingNullBinding(
        context: Context,
        intent: Intent,
    ) {
        val nullBinding = CountDownLatch(1)
        val connected = AtomicBoolean(false)
        val connection =
            object : ServiceConnection {
                override fun onServiceConnected(
                    name: ComponentName,
                    service: IBinder,
                ) {
                    connected.set(true)
                }

                override fun onServiceDisconnected(name: ComponentName) = Unit

                override fun onNullBinding(name: ComponentName) {
                    nullBinding.countDown()
                }
            }
        val accepted = context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        try {
            assertTrue("bindService should accept explicit service target", accepted)
            assertTrue(
                "Expected onNullBinding for invalid bind intent",
                nullBinding.await(TIMEOUT_MS, TimeUnit.MILLISECONDS),
            )
            assertFalse("Invalid bind intent must never trigger onServiceConnected", connected.get())
        } finally {
            runCatching { context.unbindService(connection) }
            awaitServiceDestroyed()
        }
    }

    fun drainMainLooper() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {}
    }

    fun <T> readOnMain(block: () -> T): T {
        var result: T? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            result = block()
        }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    fun awaitMainCondition(
        description: String,
        timeoutMs: Long = TIMEOUT_MS,
        predicate: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (readOnMain(predicate)) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        assertTrue("Condition timed out after ${timeoutMs}ms: $description", readOnMain(predicate))
    }

    fun awaitServiceDestroyed(timeoutMs: Long = TIMEOUT_MS) {
        awaitMainCondition("RageshakeService destroyed", timeoutMs) {
            RageshakeService.activeInstanceOrNull() == null
        }
    }
}
