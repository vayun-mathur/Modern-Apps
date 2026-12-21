package com.vayunmathur.camera.platform

import android.view.Surface
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.platform.camera2.FrameSize
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** Lifecycle phase of one Camera2 video recording take. */
internal enum class RecordingPhase {
    IDLE,
    AWAITING_SURFACE,
    STARTING,
    RECORDING,
    STOPPING,
}

/**
 * Mutable Camera2 recording state owned by [CameraViewModel]: the live
 * video engine (normal/timelapse/cinematic) and the slo-mo control, plus
 * the staged-file and preview-geometry bookkeeping the recording flow needs.
 */
internal class Camera2RecordingState {
    /** Live Camera2 recording engine (video modes); null when not recording. */
    var engine: Camera2VideoRecordingEngine? = null

    /** Current lifecycle phase of the active video recording. */
    @Volatile
    var phase: RecordingPhase = RecordingPhase.IDLE

    /** Staged output file of the in-flight Camera2 recording. */
    var outputFile: File? = null

    /** Display name / mode / timestamp of the in-flight recording, for finalize. */
    var displayName: String? = null
    var mode: CameraMode? = null
    var timestamp: String? = null

    /** True while a Camera2 recording owns the camera (UI shows its preview). */
    val recordingActive = MutableStateFlow(false)

    /** Recording viewfinder's own TextureView surface. */
    var previewSurface: Surface? = null

    /** Stream geometry the recording preview texture pins its buffer + transform to. */
    var previewStreamSize: FrameSize? = null
    var previewSensorOrientationDegrees: Int = 90
    var previewLensFacing: LensFacing? = LensFacing.BACK

    /** Camera id / audio choice of a start waiting for the preview surface. */
    var pendingCameraId: String? = null
    var pendingAudioEnabled: Boolean = true

    /** True between the record press and the engine start launch (kept for policy tests). */
    val startPending: Boolean get() = phase == RecordingPhase.AWAITING_SURFACE

    /** True once the engine start coroutine has been launched for this take. */
    var startLaunched: Boolean = false

    /** Live Camera2 slo-mo recording core; null when idle. */
    var sloMoCore: Camera2RecordingCore? = null
    var sloMoOutputFile: File? = null
    var sloMoDisplayName: String? = null

    /** Record start/stop control from the live slo-mo preview holder. */
    var sloMoControl: SloMoRecordingControl? = null

    /** Resets all active video-recording fields back to [RecordingPhase.IDLE]. */
    fun clearVideoTake() {
        engine = null
        phase = RecordingPhase.IDLE
        outputFile = null
        displayName = null
        mode = null
        timestamp = null
        previewSurface = null
        previewStreamSize = null
        pendingCameraId = null
        startLaunched = false
        recordingActive.value = false
    }
}

/** Start/stop control for one Camera2 slo-mo recording, supplied by the slo-mo preview holder. */
internal class SloMoRecordingControl(
    val start: (File, (File, Boolean) -> Unit) -> Unit,
    val stop: () -> Unit,
    /** Sets the muxer orientation hint for the next recording. */
    val setOrientationDegrees: (Int) -> Unit = {},
)
