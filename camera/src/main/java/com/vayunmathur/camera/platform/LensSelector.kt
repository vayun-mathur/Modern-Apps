package com.vayunmathur.camera.platform

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import com.vayunmathur.library.log.Log
import androidx.lifecycle.viewModelScope
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.domain.LensSelectionLogic
import com.vayunmathur.camera.domain.LensType
import com.vayunmathur.camera.domain.PhysicalLens
import com.vayunmathur.camera.platform.CameraViewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.sqrt

/** Maps the pure [LensFacing] to the platform lens-facing constant (CameraMetadata values). */
fun LensFacing.toSelectorInt(): Int = when (this) {
    LensFacing.BACK -> CameraMetadata.LENS_FACING_BACK
    LensFacing.FRONT -> CameraMetadata.LENS_FACING_FRONT
}

/** Maps a platform lens-facing constant to [LensFacing]; null for external/unknown. */
fun Int.toLensFacing(): LensFacing? = when (this) {
    CameraMetadata.LENS_FACING_BACK -> LensFacing.BACK
    CameraMetadata.LENS_FACING_FRONT -> LensFacing.FRONT
    else -> null
}

/**
 * Enumerates every physical/logical lens the HAL exposes.
 *
 * Discovery walks `CameraManager.cameraIdList` **and** the physical
 * sub-camera ids each logical multi-camera reports via
 * `CameraCharacteristics.getPhysicalCameraIds()` (API 28+): on devices
 * whose back camera is one logical camera hiding wide/ultra-wide/tele
 * sub-cameras, the sub-cameras are not guaranteed to appear in the
 * top-level list, so iterating that list alone offers a single lens
 * (issue #878). `getCameraCharacteristics` accepts those physical ids
 * whether or not they are listed. The pure offered-set computation
 * (classification, configurability gate, zoom-range synthesis for
 * logical-only devices) lives in `domain/LensDiscovery.kt`.
 *
 * Safe to call off the main thread; never throws (returns empty on failure).
 */
fun enumerateLenses(manager: CameraManager): List<PhysicalLens> {
    val topLevelIds = try {
        manager.cameraIdList.toList()
    } catch (e: RuntimeException) {
        Log.status("LensSelector", "cameraIdList failed during lens enumeration", e)
        return emptyList()
    }
    val candidates = mutableListOf<com.vayunmathur.camera.domain.LensCandidate>()
    val seen = mutableSetOf<String>()
    for (id in topLevelIds) {
        val raw = readRawLens(manager, id, isLogicalCamera = true) ?: continue
        if (seen.add(id)) candidates += raw.candidate
        // Expand the logical camera's physical sub-cameras: they carry the
        // real focal lengths behind the logical zoom range, and on many
        // HALs they exist nowhere else.
        for (physicalId in raw.physicalCameraIds) {
            if (physicalId in seen || physicalId.isBlank()) continue
            val sub = readRawLens(manager, physicalId, isLogicalCamera = false) ?: continue
            if (seen.add(physicalId)) {
                // A sub-camera that reports no stream map of its own is
                // still configurable through its logical parent (the
                // session is opened on the parent, never on the sub-id),
                // so it inherits the parent's configurability; a top-level
                // camera gets no such inheritance.
                candidates += if (sub.candidate.canConfigureSession) {
                    sub.candidate
                } else {
                    sub.candidate.copy(canConfigureSession = raw.candidate.canConfigureSession)
                }
            }
        }
    }
    return com.vayunmathur.camera.domain.LensDiscovery.discover(candidates)
}

/** Full-frame diagonal (mm) of 35mm film, for the 35mm-equivalent label. */
private const val FULL_FRAME_DIAGONAL_MM = 43.27f

/** Reads one camera id's lens candidate; null when unusable. */
private fun readRawLens(
    manager: CameraManager,
    cameraId: String,
    isLogicalCamera: Boolean,
): RawLens? {
    return try {
        readRawLensOrThrow(manager, cameraId, isLogicalCamera)
    } catch (e: IllegalArgumentException) {
        Log.status("LensSelector", "Skipping camera during lens enumeration", e)
        null
    } catch (e: android.hardware.camera2.CameraAccessException) {
        Log.status("LensSelector", "Skipping camera during lens enumeration", e)
        null
    }
}

/** Lens candidate probed off one camera id (null for external/unknown lenses). */
private fun readRawLensOrThrow(
    manager: CameraManager,
    cameraId: String,
    isLogicalCamera: Boolean,
): RawLens? {
    val chars = manager.getCameraCharacteristics(cameraId)
    val facing = when (
        chars.get(CameraCharacteristics.LENS_FACING)
    ) {
        CameraMetadata.LENS_FACING_FRONT -> LensFacing.FRONT
        CameraMetadata.LENS_FACING_BACK -> LensFacing.BACK
        // External / unknown: not a phone lens.
        else -> return null
    }
    val focal = chars.get(
        CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
    )?.firstOrNull() ?: return null
    val sensorSize = chars.get(
        CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE
    )
    val eq35 = if (sensorSize != null && sensorSize.width > 0 && sensorSize.height > 0) {
        val diag = sqrt(sensorSize.width * sensorSize.width + sensorSize.height * sensorSize.height)
        focal * FULL_FRAME_DIAGONAL_MM / diag
    } else {
        null
    }
    val mono = chars.get(
        CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT
    ) == CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_MONO
    // minSdk is 31, so the API-30 zoom-ratio range is always readable.
    val zoomRange = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
    // Session-configurability gate: a lens whose stream configuration map
    // advertises no output size at all can never configure a capture
    // session, so it must not be offered (issue #878).
    val canConfigure = canConfigureSession(chars)
    // A physical sub-camera is configurable in this architecture when its
    // logical parent is: selection opens the logical camera and reaches
    // the sub-camera through its zoom range / HAL sensor switching. Its
    // own stream map still has to describe real outputs.
    val candidate = com.vayunmathur.camera.domain.LensCandidate(
        cameraId = cameraId,
        facing = facing,
        focalMm = focal,
        eq35Mm = eq35,
        mono = mono,
        minZoomRatio = zoomRange?.lower,
        maxZoomRatio = zoomRange?.upper
            ?: chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM),
        canConfigureSession = canConfigure,
        isLogicalCamera = isLogicalCamera,
    )
    val physicalIds = runCatching { chars.physicalCameraIds }.getOrDefault(emptySet())
    return RawLens(candidate, physicalIds)
}

/** True when the stream configuration map advertises at least one output size. */
private fun canConfigureSession(chars: CameraCharacteristics): Boolean {
    val map = runCatching {
        chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    }.getOrNull() ?: return false
    return runCatching {
        map.outputFormats.any { format ->
            !map.getOutputSizes(format).isNullOrEmpty()
        }
    }.getOrDefault(false)
}

private data class RawLens(
    val candidate: com.vayunmathur.camera.domain.LensCandidate,
    val physicalCameraIds: Set<String>,
)

/**
 * Fills [availableLensesMutable][com.vayunmathur.camera.platform.CameraViewModel] once per
 * process and anchors the default selection (same-facing wide/front). No-op once
 * populated; call at the top of every session setup after obtaining the provider.
 */
fun CameraViewModel.ensureLensesEnumerated() {
    if (availableLensesMutable.value.isNotEmpty()) return
    val manager = app.getSystemService(CameraManager::class.java) ?: return
    val all = try {
        enumerateLenses(manager)
    } catch (e: IllegalStateException) {
        Log.status("LensSelector", "Lens enumeration failed; sessions fall back to facing-only selectors", e)
        emptyList()
    } catch (e: IllegalArgumentException) {
        Log.status("LensSelector", "Lens enumeration failed; sessions fall back to facing-only selectors", e)
        emptyList()
    }
    availableLensesMutable.value = all
    // Reconcile the startup seed (persisted lens, seeded synchronously at
    // ViewModel init so the Camera2 preview could bind before this probe
    // ran) with the enumerated truth: swap the placeholder for the real
    // lens with the same id, or fall back to the facing default. The
    // Camera2 preview keys its session on facing only, so this swap never
    // re-opens the camera — it only corrects the lens identity.
    val facing = lensFacingMutable.value.toLensFacing() ?: LensFacing.BACK
    val seeded = selectedLensMutable.value
    val canonical = all.firstOrNull {
        it.logicalCameraId == seeded?.logicalCameraId && it.facing == seeded?.facing
    } ?: LensSelectionLogic.filterByFacing(all, facing).minByOrNull { it.fallbackPriority }
    if (canonical != null && canonical != seeded) {
        selectedLensMutable.value = canonical
    }
    selectedLensMutable.value?.let { persistStartupLens(it) }
    Log.dev("LensSelector", "Enumerated ${all.size} lenses; selected=${selectedLensMutable.value?.labelKey}")
}

/** DataStore keys for the persisted last-used lens (startup fast path). */
internal const val LAST_LENS_FACING_KEY = "camera_last_lens_facing"
internal const val LAST_LENS_ID_KEY = "camera_last_lens_id"
/** Placeholder id before any lens has ever been persisted/enumerated. */
internal const val STARTUP_UNRESOLVED_LENS_ID = "startup-unresolved"

/**
 * Seeds [selectedLensMutable] synchronously from the persisted last lens
 * (DataStore sync mirror read, same pattern as `loadSettings`) so
 * `CameraScreenState.useCamera2Preview` is satisfiable on the very first
 * composition — the Camera2 preview resolves the openable id itself from
 * the facing via `CameraManager.cameraIdList` and never opens this id.
 * The placeholder carries only facing + identity; background enumeration
 * ([ensureLensesEnumerated]) reconciles it with the real lens. With no
 * persisted lens the seed is the BACK wide placeholder, matching the
 * historical default facing.
 */
fun CameraViewModel.seedStartupLens() {
    if (selectedLensMutable.value != null) return
    val facing = try {
        LensFacing.valueOf(ds.getString(LAST_LENS_FACING_KEY) ?: "")
    } catch (e: IllegalArgumentException) {
        LensFacing.BACK
    }
    val id = ds.getString(LAST_LENS_ID_KEY)?.takeIf { it.isNotBlank() }
        ?: STARTUP_UNRESOLVED_LENS_ID
    lensFacingMutable.value = facing.toSelectorInt()
    selectedLensMutable.value = PhysicalLens(
        logicalCameraId = id,
        lensType = if (facing == LensFacing.FRONT) LensType.FRONT else LensType.WIDE,
        facing = facing,
        focalLengthMm35Eq = null,
        nominalZoomRatio = 1f,
        fallbackPriority = 0,
        labelKey = if (facing == LensFacing.FRONT) "front" else "wide",
    )
}

/**
 * Serializes startup-lens persists: facing and id are two separate
 * suspending DataStore edits, so without this lock back-to-back persists
 * (a zoom scrub landing on two stops in quick succession, a startup-seed
 * persist racing a lens tap) can interleave and resume out of order,
 * leaving the stale lens's id — or a torn facing/id pair from two
 * different lenses — as the persisted startup lens. Process-wide because
 * the underlying DataStore is a process-wide singleton.
 */
private val startupLensPersistMutex = Mutex()

/** Persists [lens] as the startup fast-path lens for the next launch. */
fun CameraViewModel.persistStartupLens(lens: PhysicalLens) {
    viewModelScope.launch {
        startupLensPersistMutex.withLock {
            ds.setString(LAST_LENS_FACING_KEY, lens.facing.name)
            ds.setString(LAST_LENS_ID_KEY, lens.logicalCameraId)
        }
    }
}

/** Lenses of the current facing, ordered by fallback priority. */
fun CameraViewModel.currentLensFamily(): List<PhysicalLens> {
    val facing = lensFacingMutable.value.toLensFacing() ?: LensFacing.BACK
    return LensSelectionLogic.filterByFacing(availableLensesMutable.value, facing)
}
