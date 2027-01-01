package com.vayunmathur.communicate.data.call

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.vayunmathur.library.log.Log
import java.util.concurrent.Executor

/**
 * Pure Android `Camera2` capturer targeting **both** the local self-view preview [Surface] and
 * [VideoMediaEncoder.inputSurface] simultaneously in a single [CameraCaptureSession].
 *
 * Zero `org.webrtc.*`, zero `EglBase`, zero `SurfaceTextureHelper`. Safe no-op on camera-less
 * hosts/Robolectric. Supports front/back [switchCamera], pause/resume via [setVideoEnabled], and
 * RTP CVO camera sensor orientation ([rotationDegrees]).
 */
class Camera2VideoSource(private val appContext: Context) {

    private val lock = Any()
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null

    private var previewSurface: Surface? = null
    private var encoderSurface: Surface? = null
    private var useFrontCamera = true
    private var started = false
    private var videoEnabled = true
    private var activeCameraId: String? = null

    /** Clockwise RTP Video Orientation (CVO) angle in degrees (`0`/`90`/`180`/`270`). */
    @Volatile
    var rotationDegrees: Int = 0
        private set

    /** True when the camera source is currently running and unpaused. */
    val isActive: Boolean
        get() = synchronized(lock) { started && videoEnabled && cameraDevice != null }

    /** Start capturing using the preferred camera (front-facing by default). */
    fun start() {
        synchronized(lock) {
            if (!WebRtcInit.isAndroidArtRuntime) return
            started = true
            ensureHandlerLocked()
            if (videoEnabled) {
                openCameraLocked()
            }
        }
    }

    /** Attach or clear the self-view preview [Surface] (parcelled from main process `SurfaceView`). */
    fun attachPreviewSurface(surface: Surface?) {
        synchronized(lock) {
            if (previewSurface === surface) return
            previewSurface = surface
            if (started && videoEnabled && cameraDevice != null) {
                rebuildCaptureSessionLocked()
            }
        }
    }

    /** Attach or clear the [VideoMediaEncoder.inputSurface]. */
    fun attachEncoderSurface(surface: Surface?) {
        synchronized(lock) {
            if (encoderSurface === surface) return
            encoderSurface = surface
            if (started && videoEnabled && cameraDevice != null) {
                rebuildCaptureSessionLocked()
            }
        }
    }

    /** Toggle front ↔ back camera. Safe no-op if only one or zero cameras exist. */
    fun switchCamera() {
        synchronized(lock) {
            val ids = resolveCameraIds()
            if (ids.front == null || ids.back == null) return
            useFrontCamera = !useFrontCamera
            if (started && videoEnabled && WebRtcInit.isAndroidArtRuntime) {
                closeCameraLocked()
                openCameraLocked()
            }
        }
    }

    /** Pause or resume camera capture without destroying the session. */
    fun setVideoEnabled(enabled: Boolean) {
        synchronized(lock) {
            if (videoEnabled == enabled) return
            videoEnabled = enabled
            if (!started || !WebRtcInit.isAndroidArtRuntime) return
            if (enabled) {
                ensureHandlerLocked()
                openCameraLocked()
            } else {
                closeCameraLocked()
            }
        }
    }

    /** Release the camera device, capture session, and background handler thread. */
    fun close() {
        synchronized(lock) {
            started = false
            closeCameraLocked()
            previewSurface = null
            encoderSurface = null
            handlerThread?.quitSafely()
            handlerThread = null
            handler = null
        }
    }

    private fun ensureHandlerLocked() {
        if (handler != null) return
        val thread = HandlerThread("rtc-camera2").apply { start() }
        handlerThread = thread
        handler = Handler(thread.looper)
    }

    @SuppressLint("MissingPermission")
    private fun openCameraLocked() {
        if (cameraDevice != null) return
        val cm = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val ids = resolveCameraIds()
        val chosen = (if (useFrontCamera) ids.front else ids.back) ?: ids.front ?: ids.back ?: ids.any ?: return
        activeCameraId = chosen
        rotationDegrees = querySensorCvoRotation(cm, chosen)
        val cbHandler = handler ?: return
        runCatching {
            cm.openCamera(chosen, deviceStateCallback, cbHandler)
        }.onFailure { err ->
            Log.error(TAG, "Camera2 openCamera($chosen) failed", err)
        }
    }

    private fun closeCameraLocked() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        activeCameraId = null
    }

    private fun rebuildCaptureSessionLocked() {
        val device = cameraDevice ?: return
        val cbHandler = handler ?: return
        runCatching { captureSession?.close() }
        captureSession = null

        val targets = buildList {
            previewSurface?.takeIf { it.isValid }?.let { add(it) }
            encoderSurface?.takeIf { it.isValid }?.let { add(it) }
        }
        if (targets.isEmpty()) return

        val outputs = targets.map { OutputConfiguration(it) }
        val executor = Executor { command -> cbHandler.post(command) }
        val sessionCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                synchronized(lock) {
                    if (cameraDevice !== device || !started || !videoEnabled) {
                        runCatching { session.close() }
                        return
                    }
                    captureSession = session
                    startRepeatingLocked(device, session, targets, cbHandler)
                }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                Log.error(TAG, "Camera2 capture session configure failed (targets=${targets.size})")
            }
        }

        val config = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            outputs,
            executor,
            sessionCallback,
        )
        runCatching { device.createCaptureSession(config) }.onFailure { err ->
            Log.error(TAG, "Camera2 createCaptureSession failed", err)
        }
    }

    private fun startRepeatingLocked(
        device: CameraDevice,
        session: CameraCaptureSession,
        targets: List<Surface>,
        cbHandler: Handler,
    ) {
        val template = if (encoderSurface?.isValid == true) {
            CameraDevice.TEMPLATE_RECORD
        } else {
            CameraDevice.TEMPLATE_PREVIEW
        }
        runCatching {
            val req = device.createCaptureRequest(template).apply {
                targets.forEach { addTarget(it) }
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }
            session.setRepeatingRequest(req.build(), null, cbHandler)
        }.onFailure { err ->
            Log.error(TAG, "Camera2 setRepeatingRequest failed", err)
        }
    }

    private val deviceStateCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            synchronized(lock) {
                if (!started || !videoEnabled) {
                    runCatching { camera.close() }
                    return
                }
                cameraDevice = camera
                rebuildCaptureSessionLocked()
            }
        }

        override fun onDisconnected(camera: CameraDevice) {
            synchronized(lock) {
                if (cameraDevice === camera) {
                    closeCameraLocked()
                } else {
                    runCatching { camera.close() }
                }
            }
        }

        override fun onError(camera: CameraDevice, error: Int) {
            Log.error(TAG, "Camera2 device error=$error")
            onDisconnected(camera)
        }
    }

    private data class CameraIds(val front: String?, val back: String?, val any: String?)

    private fun resolveCameraIds(): CameraIds {
        val cm = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return CameraIds(null, null, null)
        val list = runCatching { cm.cameraIdList }.getOrNull().orEmpty()
        var front: String? = null
        var back: String? = null
        for (id in list) {
            val facing = runCatching {
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            }.getOrNull()
            when (facing) {
                CameraCharacteristics.LENS_FACING_FRONT -> if (front == null) front = id
                CameraCharacteristics.LENS_FACING_BACK -> if (back == null) back = id
            }
        }
        return CameraIds(front = front, back = back, any = list.firstOrNull())
    }

    private fun querySensorCvoRotation(cm: CameraManager, cameraId: String): Int = runCatching {
        val chars = cm.getCameraCharacteristics(cameraId)
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        val facing = chars.get(CameraCharacteristics.LENS_FACING)
        computeCvoRotation(
            sensorOrientation = sensorOrientation,
            isFrontFacing = facing == CameraCharacteristics.LENS_FACING_FRONT,
        )
    }.getOrDefault(0)

    companion object {
        private const val TAG = "Camera2VideoSource"
        private const val FULL_CIRCLE_DEG = 360

        /**
         * Compute the clockwise RTP CVO (`urn:3gpp:video-orientation`) rotation in degrees
         * (`0`, `90`, `180`, `270`) from Android camera sensor orientation and display rotation.
         */
        fun computeCvoRotation(
            sensorOrientation: Int,
            isFrontFacing: Boolean,
            displayRotationDeg: Int = 0,
        ): Int {
            val raw = if (isFrontFacing) {
                (sensorOrientation + displayRotationDeg) % FULL_CIRCLE_DEG
            } else {
                (sensorOrientation - displayRotationDeg + FULL_CIRCLE_DEG) % FULL_CIRCLE_DEG
            }
            return ((raw + 45) / 90 % 4) * 90
        }
    }
}
