package com.vayunmathur.camera.domain

import kotlin.math.abs

/**
 * One camera the HAL described during enumeration, in pure data.
 *
 * The platform layer (`platform/LensSelector.kt`) builds these from
 * `CameraManager.cameraIdList` **plus** every physical sub-camera id a
 * logical multi-camera exposes via
 * `CameraCharacteristics.getPhysicalCameraIds()` — on many devices those
 * sub-cameras never appear in the top-level id list, so iterating that
 * list alone sees a single back lens where the hardware has three
 * (issue #878). Each candidate carries the facts [LensDiscovery] needs to
 * decide what may be offered; no Android types leak in, so the offered-set
 * logic is unit-testable against synthetic characteristics sets.
 *
 * @param canConfigureSession false when the characteristics cannot back a
 *   capture session (no usable stream-configuration output sizes, or the
 *   id is neither a listed/openable id nor a physical sub-camera of an
 *   enumerated logical camera). Such candidates are never offered:
 *   offering a lens that cannot configure a session would strand the user
 *   on a dead bind.
 * @param isLogicalCamera true for a top-level logical camera (the id the
 *   Camera2 stack actually opens for its facing); zoom-range synthesis
 *   anchors to this camera.
 */
data class LensCandidate(
    val cameraId: String,
    val facing: LensFacing,
    val focalMm: Float,
    val eq35Mm: Float?,
    val mono: Boolean,
    val minZoomRatio: Float?,
    val maxZoomRatio: Float?,
    val canConfigureSession: Boolean,
    val isLogicalCamera: Boolean,
)

/**
 * Pure offered-lens computation over [LensCandidate]s.
 *
 * Offered-set rules, per facing family:
 * 1. Every candidate that can configure a session is offered, classified
 *    by focal length against the family's wide reference (closest
 *    35mm-equivalent to ~27mm). A physical ultra-wide is offered even when
 *    the wide logical camera's zoom range also reaches its stop — the
 *    pill is the physical lens, not a duplicate of the zoom bar.
 * 2. When the wide logical camera's zoom-ratio range reaches a stop no
 *    enumerated lens represents — below 1x for ultra-wide, at/above the
 *    canonical 2x tele stop — a [PhysicalLens.synthesizedFromZoomRange]
 *    entry anchored to that logical camera is added, so the stop stays
 *    reachable on logical-only devices that hide their sub-cameras.
 *    Synthesis never duplicates a stop a physical lens already covers.
 * 3. Duplicated enumerations of one physical lens collapse (see
 *    [LensLabels.dedupe]); synthesized entries share the logical id with
 *    their anchor wide lens and survive dedupe by type/factor.
 */
object LensDiscovery {

    private const val WIDE_REFERENCE_EQ_MM = 27f
    private const val ULTRA_WIDE_RATIO = 0.85f
    private const val TELEPHOTO_RATIO = 1.4f
    /** A zoom floor at/above this is not an ultra-wide stop worth offering. */
    private const val ZOOM_OUT_OFFER_MAX = 0.95f
    /** First canonical tele stop, mirroring the zoom bar's tele levels. */
    private const val TELE_SYNTHETIC_FACTOR = 2f
    private const val TELE_SYNTHETIC_TOLERANCE = 0.05f

    private const val PRIORITY_WIDE = 0
    private const val PRIORITY_ULTRA_WIDE = 1
    private const val PRIORITY_TELEPHOTO = 2
    private const val PRIORITY_MONO = 3

    /** Every lens the app may offer, across all facings. */
    fun discover(candidates: List<LensCandidate>): List<PhysicalLens> =
        LensLabels.dedupe(
            LensFacing.entries.flatMap { facing -> buildFamily(facing, candidates) },
        )

    /** Classifies one facing family and synthesizes any missing zoom stops. */
    private fun buildFamily(facing: LensFacing, candidates: List<LensCandidate>): List<PhysicalLens> {
        val family = candidates
            .filter { it.facing == facing && it.canConfigureSession }
            .sortedBy { it.focalMm }
        if (family.isEmpty()) return emptyList()
        val nonMono = family.filterNot { it.mono }
        // Wide reference: 35mm-eq closest to ~27mm; fall back to the median focal length.
        val reference = nonMono.minByOrNull {
            it.eq35Mm?.let { eq -> abs(eq - WIDE_REFERENCE_EQ_MM) } ?: Float.MAX_VALUE
        }
            ?: nonMono.getOrNull(nonMono.size / 2)
            ?: family.first()
        val classified = family.map { candidate -> classify(candidate, reference, facing) }
        return classified + synthesizeZoomRangeLenses(classified, reference, facing)
    }

    /**
     * Zoom-range stops the HAL exposes through the logical (reference)
     * camera but no enumerated lens represents. Anchored to the reference
     * candidate so selection resolves to the openable logical id and takes
     * effect through CONTROL_ZOOM_RATIO on that camera.
     */
    private fun synthesizeZoomRangeLenses(
        classified: List<PhysicalLens>,
        reference: LensCandidate,
        facing: LensFacing,
    ): List<PhysicalLens> {
        if (!reference.isLogicalCamera) return emptyList()
        val synthesized = mutableListOf<PhysicalLens>()
        val minZoom = reference.minZoomRatio
        if (minZoom != null && minZoom.isFinite() && minZoom < ZOOM_OUT_OFFER_MAX &&
            classified.none { it.nominalZoomRatio < ZOOM_OUT_OFFER_MAX }
        ) {
            synthesized += PhysicalLens(
                logicalCameraId = reference.cameraId,
                lensType = LensType.ULTRA_WIDE,
                facing = facing,
                focalLengthMm35Eq = reference.eq35Mm?.let { it * minZoom },
                nominalZoomRatio = minZoom,
                fallbackPriority = PRIORITY_ULTRA_WIDE,
                labelKey = "ultrawide",
                synthesizedFromZoomRange = true,
            )
        }
        val maxZoom = reference.maxZoomRatio
        if (maxZoom != null && maxZoom.isFinite() &&
            maxZoom + TELE_SYNTHETIC_TOLERANCE >= TELE_SYNTHETIC_FACTOR &&
            classified.none { it.nominalZoomRatio >= TELEPHOTO_RATIO }
        ) {
            synthesized += PhysicalLens(
                logicalCameraId = reference.cameraId,
                lensType = LensType.TELEPHOTO,
                facing = facing,
                focalLengthMm35Eq = reference.eq35Mm?.let { it * TELE_SYNTHETIC_FACTOR },
                nominalZoomRatio = TELE_SYNTHETIC_FACTOR,
                fallbackPriority = PRIORITY_TELEPHOTO,
                labelKey = "tele",
                synthesizedFromZoomRange = true,
            )
        }
        return synthesized
    }

    /** Classifies one candidate against the family reference into a [PhysicalLens]. */
    private fun classify(candidate: LensCandidate, reference: LensCandidate, facing: LensFacing): PhysicalLens {
        val type = classifyType(candidate, reference, facing)
        return PhysicalLens(
            logicalCameraId = candidate.cameraId,
            lensType = type,
            facing = facing,
            focalLengthMm35Eq = candidate.eq35Mm,
            nominalZoomRatio = candidate.focalMm / reference.focalMm,
            fallbackPriority = priorityOf(type),
            labelKey = labelOf(type),
        )
    }

    /** Lens type from the family reference geometry (mono wins over the focal heuristic). */
    private fun classifyType(candidate: LensCandidate, reference: LensCandidate, facing: LensFacing): LensType {
        if (candidate.mono) return LensType.MONOCHROME
        if (candidate.cameraId == reference.cameraId) {
            return if (facing == LensFacing.FRONT) LensType.FRONT else LensType.WIDE
        }
        if (candidate.focalMm < reference.focalMm * ULTRA_WIDE_RATIO) return LensType.ULTRA_WIDE
        if (candidate.focalMm > reference.focalMm * TELEPHOTO_RATIO) return LensType.TELEPHOTO
        return LensType.WIDE
    }

    /** Bind-attempt order for a lens type (wide/front first). */
    private fun priorityOf(type: LensType): Int = when (type) {
        LensType.WIDE, LensType.FRONT -> PRIORITY_WIDE
        LensType.ULTRA_WIDE -> PRIORITY_ULTRA_WIDE
        LensType.TELEPHOTO -> PRIORITY_TELEPHOTO
        LensType.MONOCHROME -> PRIORITY_MONO
    }

    /** Short UI key for a lens type. */
    private fun labelOf(type: LensType): String = when (type) {
        LensType.ULTRA_WIDE -> "ultrawide"
        LensType.WIDE -> "wide"
        LensType.TELEPHOTO -> "tele"
        LensType.MONOCHROME -> "mono"
        LensType.FRONT -> "front"
    }
}
