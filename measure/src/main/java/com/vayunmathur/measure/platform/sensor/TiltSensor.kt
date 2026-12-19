package com.vayunmathur.measure.platform.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import com.vayunmathur.library.log.Log
import com.vayunmathur.measure.domain.LevelMath
import com.vayunmathur.measure.domain.Tilt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Gravity-derived tilt for the bubble level.
 *
 * Uses `TYPE_GRAVITY` in preference to the raw accelerometer: the fused gravity sensor
 * has already had linear acceleration removed, so the bubble does not lurch when the
 * phone is set down. Falls back to the accelerometer where gravity is unavailable.
 *
 * `SENSOR_DELAY_UI` rather than `GAME` — a spirit level is read by eye, and the faster
 * rate only adds jitter and power draw.
 */
class TiltSensor(
    context: Context,
) : SensorEventListener {
    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    @Suppress("DEPRECATION")
    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    private val _tilt = MutableStateFlow<Tilt?>(null)
    val tilt: StateFlow<Tilt?> = _tilt

    private var sx = 0.0
    private var sy = 0.0
    private var sz = 0.0
    private var first = true
    private var running = false

    /** Calibration offsets, subtracted from every reading. */
    private var pitchOffset = 0.0
    private var rollOffset = 0.0
    private var edgeOffset = 0.0

    private var lastRawPitch = 0.0
    private var lastRawRoll = 0.0
    private var lastRawEdge = 0.0

    fun start() {
        if (running) return
        val manager = sensorManager ?: return
        val sensor =
            manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                ?: return
        val registered =
            try {
                manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
            } catch (e: SecurityException) {
                Log.status(TAG, "Tilt sensor registration refused", e)
                false
            }
        if (registered) {
            running = true
            first = true
        }
    }

    fun stop() {
        if (!running) return
        sensorManager?.let { manager ->
            runCatching { manager.unregisterListener(this) }
                .onFailure { Log.debug(TAG, "Failed to unregister tilt listener", it) }
        }
        running = false
    }

    fun setCalibration(
        pitch: Double,
        roll: Double,
        edge: Double,
    ) {
        pitchOffset = pitch
        rollOffset = roll
        edgeOffset = edge
    }

    /** Zero the level against whatever surface the device is resting on right now. */
    fun captureZero(): Triple<Double, Double, Double> {
        pitchOffset = lastRawPitch
        rollOffset = lastRawRoll
        edgeOffset = lastRawEdge
        return Triple(pitchOffset, rollOffset, edgeOffset)
    }

    fun clearCalibration() {
        pitchOffset = 0.0
        rollOffset = 0.0
        edgeOffset = 0.0
    }

    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int,
    ) {}

    override fun onSensorChanged(event: SensorEvent) {
        if (event.values.size < AXES_PER_SENSOR) return
        val x = event.values[0].toDouble()
        val y = event.values[1].toDouble()
        val z = event.values[2].toDouble()

        if (first) {
            sx = x
            sy = y
            sz = z
            first = false
        } else {
            sx += (x - sx) * ALPHA
            sy += (y - sy) * ALPHA
            sz += (z - sz) * ALPHA
        }

        val displayRot = displayRotationDeg()
        val r = LevelMath.fromGravity(sx, sy, sz, displayRot)
        lastRawPitch = r.pitchDeg
        lastRawRoll = r.rollDeg
        lastRawEdge = r.edgeAngleDeg

        _tilt.value =
            Tilt(
                pitchDeg = r.pitchDeg - pitchOffset,
                rollDeg = r.rollDeg - rollOffset,
                edgeAngleDeg = r.edgeAngleDeg - edgeOffset,
                isFlat = r.isFlat,
                orientation = r.orientation,
                uiRotationDeg = LevelMath.uiRotation(r.quadrant, displayRot),
            )
    }

    @Suppress("DEPRECATION")
    private fun displayRotationDeg(): Int =
        when (windowManager?.defaultDisplay?.rotation) {
            Surface.ROTATION_90 -> QUARTER_TURN_DEG
            Surface.ROTATION_180 -> HALF_TURN_DEG
            Surface.ROTATION_270 -> THREE_QUARTER_TURN_DEG
            else -> NO_ROTATION_DEG
        }

    private companion object {
        const val TAG = "TiltSensor"
        const val AXES_PER_SENSOR = 3
        const val ALPHA = 0.2
        const val NO_ROTATION_DEG = 0
        const val QUARTER_TURN_DEG = 90
        const val HALF_TURN_DEG = 180
        const val THREE_QUARTER_TURN_DEG = 270
    }
}
