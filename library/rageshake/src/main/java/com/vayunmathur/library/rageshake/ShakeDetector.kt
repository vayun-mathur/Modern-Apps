package com.vayunmathur.library.rageshake

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/**
 * Shake-gesture detection for rageshake reports: the pure pattern matcher
 * ([ShakePatternDetector]) plus the Android accelerometer binding
 * ([ShakeSensor]).
 *
 * The pattern is deliberately hard to hit by accident: a *jolt* is a sample
 * whose acceleration magnitude exceeds [ShakePatternDetector.JOLT_THRESHOLD_G]
 * (gravity included, so a resting device sits at 1g), jolts must be at least
 * [ShakePatternDetector.MIN_JOLT_GAP_MS] apart (one physical shake swings
 * through the threshold several times — the gap counts each swing once), and
 * [ShakePatternDetector.REQUIRED_JOLTS] jolts must land inside
 * [ShakePatternDetector.WINDOW_MS]. After a trigger the detector cools down
 * for [ShakePatternDetector.COOLDOWN_MS] so the report dialog is never
 * re-raised by the tail of the same shake.
 */
class ShakePatternDetector {
    private var firstJoltMillis = Long.MIN_VALUE
    private var lastJoltMillis = Long.MIN_VALUE
    private var joltCount = 0
    private var cooldownUntilMillis = Long.MIN_VALUE

    /**
     * Feed one accelerometer sample (m/s², gravity included). Returns true
     * exactly once per recognised shake, on the completing sample.
     */
    fun onSample(
        x: Float,
        y: Float,
        z: Float,
        timestampMillis: Long,
    ): Boolean {
        if (timestampMillis < cooldownUntilMillis) return false
        val gForce = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        if (gForce < JOLT_THRESHOLD_G) return false
        if (lastJoltMillis != Long.MIN_VALUE && timestampMillis - lastJoltMillis < MIN_JOLT_GAP_MS) {
            return false
        }
        if (firstJoltMillis == Long.MIN_VALUE || timestampMillis - firstJoltMillis > WINDOW_MS) {
            firstJoltMillis = timestampMillis
            joltCount = 0
        }
        lastJoltMillis = timestampMillis
        joltCount++
        if (joltCount < REQUIRED_JOLTS) return false
        reset()
        cooldownUntilMillis = timestampMillis + COOLDOWN_MS
        return true
    }

    /** Drop any in-progress pattern (e.g. the host left the foreground). */
    fun reset() {
        firstJoltMillis = Long.MIN_VALUE
        lastJoltMillis = Long.MIN_VALUE
        joltCount = 0
    }

    companion object {
        const val JOLT_THRESHOLD_G = 2.5f
        const val MIN_JOLT_GAP_MS = 200L
        const val WINDOW_MS = 1_500L
        const val REQUIRED_JOLTS = 3
        const val COOLDOWN_MS = 3_000L
    }
}

/**
 * Shake-gesture binding for [ShakePatternDetector].
 *
 * Registration is explicit ([start]/[stop]) so the host (the shared activity
 * shell in `:library:ui`) only listens while resumed. On MAOS, where apps opt
 * out of GrapheneOS's `OTHER_SENSORS` permission, [start] binds to the
 * preinstalled headless rageshake system app via [SystemRageshakeClient] and
 * never touches [SensorManager]. On non-MAOS devices where that system service
 * is absent, it falls back to the local accelerometer; a device with no
 * accelerometer makes [start] return false and shake reporting simply never
 * triggers.
 */
class ShakeSensor(
    context: Context,
    private val onShake: () -> Unit,
) : SensorEventListener {
    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val systemClient = SystemRageshakeClient(appContext, onShake)
    private val detector = ShakePatternDetector()
    private var usingSystemService = false
    private var registered = false

    /** Start listening (system service on MAOS, else local accelerometer). */
    fun start(): Boolean {
        if (usingSystemService || registered) return true
        if (systemClient.start()) {
            usingSystemService = true
            return true
        }
        val manager = sensorManager ?: return false
        val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return false
        registered = manager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME)
        if (!registered) detector.reset()
        return registered
    }

    /** Stop listening and drop any half-finished pattern. */
    fun stop() {
        if (usingSystemService) {
            usingSystemService = false
            systemClient.stop()
        }
        if (!registered) return
        registered = false
        sensorManager?.unregisterListener(this)
        detector.reset()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.values.size < ACCELEROMETER_AXES) return
        val nowMillis = System.currentTimeMillis()
        if (detector.onSample(event.values[0], event.values[1], event.values[2], nowMillis)) {
            onShake()
        }
    }

    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int,
    ) = Unit

    private companion object {
        const val ACCELEROMETER_AXES = 3
    }
}
