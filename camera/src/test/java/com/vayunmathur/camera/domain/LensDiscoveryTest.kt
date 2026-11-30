package com.vayunmathur.camera.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression tests for issue #878 ("Not All Lenses Available") against
 * synthetic characteristics sets: the offered lens set is computed from
 * [LensCandidate]s, so each device shape is asserted without a HAL.
 */
class LensDiscoveryTest {

    private fun candidate(
        id: String,
        facing: LensFacing = LensFacing.BACK,
        focalMm: Float,
        eq35Mm: Float?,
        mono: Boolean = false,
        minZoom: Float? = null,
        maxZoom: Float? = null,
        canConfigure: Boolean = true,
        logical: Boolean = true,
    ) = LensCandidate(
        cameraId = id,
        facing = facing,
        focalMm = focalMm,
        eq35Mm = eq35Mm,
        mono = mono,
        minZoomRatio = minZoom,
        maxZoomRatio = maxZoom,
        canConfigureSession = canConfigure,
        isLogicalCamera = logical,
    )

    private fun back(lenses: List<PhysicalLens>) = lenses.filter { it.facing == LensFacing.BACK }

    @Test
    fun logicalOnlyMultiCameraSynthesizesUltraWideAndTele() {
        // Reporter's shape: cameraIdList holds one logical back camera;
        // its zoom range is the only trace of the UW/tele sub-cameras.
        val offered = LensDiscovery.discover(
            listOf(
                candidate("0", focalMm = 4.3f, eq35Mm = 27f, minZoom = 0.5f, maxZoom = 5f),
                candidate("1", facing = LensFacing.FRONT, focalMm = 3.5f, eq35Mm = 25f),
            ),
        )
        val back = back(offered)
        assertEquals(
            setOf(LensType.ULTRA_WIDE, LensType.WIDE, LensType.TELEPHOTO),
            back.map { it.lensType }.toSet(),
        )
        assertEquals(
            listOf(LensType.ULTRA_WIDE, LensType.WIDE, LensType.TELEPHOTO),
            LensLabels.sortedByFactor(back).map { it.lensType },
        )
        // All three stops anchor to the openable logical id; UW/tele are
        // zoom-range stops, the wide lens is the real enumerated camera.
        assertTrue(back.all { it.logicalCameraId == "0" })
        assertFalse(back.single { it.lensType == LensType.WIDE }.synthesizedFromZoomRange)
        assertTrue(back.single { it.lensType == LensType.ULTRA_WIDE }.synthesizedFromZoomRange)
        assertTrue(back.single { it.lensType == LensType.TELEPHOTO }.synthesizedFromZoomRange)
        assertEquals(0.5f, back.single { it.lensType == LensType.ULTRA_WIDE }.nominalZoomRatio)
        assertEquals(1f, back.single { it.lensType == LensType.WIDE }.nominalZoomRatio)
        assertEquals(2f, back.single { it.lensType == LensType.TELEPHOTO }.nominalZoomRatio)
        // Lens-bar labels read Aperture-style for the synthesized family.
        assertEquals(listOf(".5", "1x", "2x"), LensLabels.labelsFor(LensLabels.sortedByFactor(back)))
        // The single front camera is offered untouched.
        assertEquals(listOf(LensType.FRONT), offered.filter { it.facing == LensFacing.FRONT }.map { it.lensType })
    }

    @Test
    fun physicalIdsExposedAreAllOfferedEvenWhenZoomRangeCoversThem() {
        // Pixel-shaped: logical wide plus physical UW/tele sub-cameras
        // (here fed from getPhysicalCameraIds, not the top-level list).
        // The wide zoom range reaches 0.5x, but the physical UW pill must
        // survive — it, not the zoom bar, is the lens choice.
        val offered = LensDiscovery.discover(
            listOf(
                candidate("0", focalMm = 4.3f, eq35Mm = 27f, minZoom = 0.5f, maxZoom = 10f),
                candidate("2", focalMm = 2.2f, eq35Mm = 13f, logical = false),
                candidate("3", focalMm = 12.9f, eq35Mm = 81f, logical = false),
                candidate("5", facing = LensFacing.FRONT, focalMm = 3.5f, eq35Mm = 25f),
            ),
        )
        val back = back(offered)
        assertEquals(
            listOf(LensType.ULTRA_WIDE, LensType.WIDE, LensType.TELEPHOTO),
            back.map { it.lensType },
        )
        assertEquals(listOf("2", "0", "3"), back.map { it.logicalCameraId })
        assertTrue(back.none { it.synthesizedFromZoomRange })
    }

    @Test
    fun singleCameraOffersOnlyItsWideLens() {
        val offered = LensDiscovery.discover(
            listOf(candidate("0", focalMm = 4.3f, eq35Mm = 27f, minZoom = 1f, maxZoom = 1f)),
        )
        assertEquals(1, offered.size)
        assertEquals(LensType.WIDE, offered.single().lensType)
        assertFalse(offered.single().synthesizedFromZoomRange)
    }

    @Test
    fun lensThatCannotConfigureASessionIsNotOffered() {
        // A physical tele whose stream map advertises no outputs can
        // never configure, so it is dropped; with the logical zoom capped
        // below the 2x tele stop nothing synthesizes in its place.
        val offered = LensDiscovery.discover(
            listOf(
                candidate("0", focalMm = 4.3f, eq35Mm = 27f, minZoom = 1f, maxZoom = 1.5f),
                candidate("3", focalMm = 12.9f, eq35Mm = 81f, canConfigure = false, logical = false),
            ),
        )
        assertEquals(listOf(LensType.WIDE), back(offered).map { it.lensType })
    }

    @Test
    fun zoomRangeSynthesisNeverDuplicatesAPhysicalStop() {
        // Physical UW at exactly the zoom floor: no synthesized twin, and
        // no synthesized tele when a physical tele already exists.
        val offered = LensDiscovery.discover(
            listOf(
                candidate("0", focalMm = 4.3f, eq35Mm = 27f, minZoom = 0.6f, maxZoom = 4f),
                candidate("2", focalMm = 2.6f, eq35Mm = 16f, logical = false),
                candidate("3", focalMm = 8.6f, eq35Mm = 54f, logical = false),
            ),
        )
        val back = back(offered)
        assertEquals(3, back.size)
        assertTrue(back.none { it.synthesizedFromZoomRange })
    }

    @Test
    fun logicalZoomOutWithoutPhysicalUltraWideSynthesizesOnlyUltraWideBelowTeleThreshold() {
        // Zoom reaches 0.7x out and only 1.8x in: UW synthesizes, tele
        // does not (the canonical 2x stop is not exposed).
        val offered = LensDiscovery.discover(
            listOf(candidate("0", focalMm = 4.3f, eq35Mm = 27f, minZoom = 0.7f, maxZoom = 1.8f)),
        )
        val back = back(offered)
        assertEquals(
            listOf(LensType.ULTRA_WIDE, LensType.WIDE),
            LensLabels.sortedByFactor(back).map { it.lensType },
        )
        assertEquals(0.7f, back.first { it.lensType == LensType.ULTRA_WIDE }.nominalZoomRatio)
    }
}
