package com.vayunmathur.rageshake.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.rageshake.RageshakeContract
import com.vayunmathur.library.rageshake.ShakePatternDetector
import com.vayunmathur.rageshake.domain.RageshakeClientRegistry
import com.vayunmathur.rageshake.intents.RageshakeServiceContract
import java.lang.ref.WeakReference

/**
 * Bound system service providing shake-to-report triggers on MAOS without
 * granting GrapheneOS's `OTHER_SENSORS` permission to client apps.
 *
 * Samples the accelerometer only while at least one client is registered and
 * emits only an empty [RageshakeContract.MSG_SHAKE] message per recognised
 * firm shake — never raw sensor samples. Dead clients are pruned automatically
 * via `Binder.DeathRecipient`.
 */
class RageshakeService :
    Service(),
    SensorEventListener {
    private data class ClientEntry(
        val messenger: Messenger,
        val deathRecipient: IBinder.DeathRecipient,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val detector = ShakePatternDetector()
    private var sensorManager: SensorManager? = null
    private var sensorRegistered = false

    private val registry =
        RageshakeClientRegistry<IBinder, ClientEntry>(
            onStartListening = { startAccelerometer() },
            onStopListening = { stopAccelerometer() },
            onRemoved = { binder, entry ->
                runCatching { binder.unlinkToDeath(entry.deathRecipient, 0) }
            },
        )

    private val incomingMessenger =
        Messenger(
            object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(msg: Message) {
                    when (val command = RageshakeServiceContract.parseMessage(msg)) {
                        is RageshakeServiceContract.Command.Register -> registerClient(command.replyTo)
                        is RageshakeServiceContract.Command.Unregister -> registry.unregister(command.replyTo.binder)
                        null -> Unit
                    }
                }
            },
        )

    internal val registeredClientCount: Int
        get() = registry.size

    internal val isSensorRegistered: Boolean
        get() = sensorRegistered

    override fun onCreate() {
        super.onCreate()
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        activeInstanceRef = WeakReference(this)
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (!RageshakeServiceContract.isValidBindIntent(intent)) return null
        return incomingMessenger.binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        registry.clear()
        return false
    }

    override fun onDestroy() {
        registry.clear()
        stopAccelerometer()
        if (activeInstanceRef?.get() === this) {
            activeInstanceRef = null
        }
        super.onDestroy()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.values.size < ACCELEROMETER_AXES) return
        onAccelerometerSample(event.values[0], event.values[1], event.values[2], System.currentTimeMillis())
    }

    internal fun onAccelerometerSample(
        x: Float,
        y: Float,
        z: Float,
        nowMillis: Long,
    ): Boolean {
        if (!detector.onSample(x, y, z, nowMillis)) return false
        Log.debug(TAG, "shake recognised; notifying ${registry.size} client(s)")
        registry.notifyAll { entry ->
            runCatching {
                entry.messenger.send(Message.obtain(null, RageshakeContract.MSG_SHAKE))
                true
            }.getOrDefault(false)
        }
        return true
    }

    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int,
    ) = Unit

    private fun registerClient(replyTo: Messenger) {
        val binder = replyTo.binder
        val deathRecipient =
            IBinder.DeathRecipient {
                mainHandler.post { registry.unregister(binder) }
            }
        val linked = runCatching { binder.linkToDeath(deathRecipient, 0) }.isSuccess
        if (!linked) return
        registry.register(binder, ClientEntry(replyTo, deathRecipient))
    }

    private fun startAccelerometer() {
        if (sensorRegistered) return
        val manager = sensorManager ?: return
        val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensorRegistered = manager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME)
        if (!sensorRegistered) {
            detector.reset()
            Log.status(TAG, "accelerometer listener registration failed")
        }
    }

    private fun stopAccelerometer() {
        if (!sensorRegistered) return
        sensorRegistered = false
        sensorManager?.unregisterListener(this)
        detector.reset()
    }

    internal companion object {
        private const val TAG = "RageshakeService"
        private const val ACCELEROMETER_AXES = 3

        @Volatile
        private var activeInstanceRef: WeakReference<RageshakeService>? = null

        internal fun activeInstanceOrNull(): RageshakeService? = activeInstanceRef?.get()
    }
}
