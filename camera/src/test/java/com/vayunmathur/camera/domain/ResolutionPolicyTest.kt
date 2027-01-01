package com.vayunmathur.camera.domain

import com.vayunmathur.camera.domain.still.CameraAspectRatio
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure JVM tests for [ResolutionPolicy]: photo size tiers, video fallback, MP formatting, and deduplication. */
class ResolutionPolicyTest {
    /** Realistic Pixel/flagship 12 MP StreamConfigurationMap JPEG table across 4:3, 16:9, 1:1. */
    private val pixel12MpSizes =
        listOf(
            ResolutionSize(4032, 3024), // 12.19 MP (4:3)
            ResolutionSize(4032, 2268), // 9.14 MP (16:9)
            ResolutionSize(3840, 2160), // 8.29 MP (16:9)
            ResolutionSize(3264, 2448), // 7.99 MP (4:3)
            ResolutionSize(3024, 3024), // 9.14 MP (1:1)
            ResolutionSize(2592, 1944), // 5.04 MP (4:3)
            ResolutionSize(2560, 1440), // 3.69 MP (16:9)
            ResolutionSize(2048, 2048), // 4.19 MP (1:1)
            ResolutionSize(2048, 1536), // 3.15 MP (4:3)
            ResolutionSize(1920, 1080), // 2.07 MP (16:9)
            ResolutionSize(1600, 1200), // 1.92 MP (4:3)
            ResolutionSize(1440, 1440), // 2.07 MP (1:1)
            ResolutionSize(1280, 720), // 0.92 MP (16:9)
            ResolutionSize(1080, 1080), // 1.17 MP (1:1)
            ResolutionSize(640, 480), // 0.31 MP (4:3)
        )

    /** Realistic Samsung/Pixel 50 MP high-res sensor JPEG table across 4:3, 16:9, 1:1. */
    private val flagship50MpSizes =
        listOf(
            ResolutionSize(8160, 6120), // 49.94 MP (4:3)
            ResolutionSize(8160, 4590), // 37.45 MP (16:9)
            ResolutionSize(6120, 6120), // 37.45 MP (1:1)
            ResolutionSize(4080, 3060), // 12.48 MP (4:3)
            ResolutionSize(4080, 2296), // 9.37 MP (16:9)
            ResolutionSize(3264, 2448), // 7.99 MP (4:3)
            ResolutionSize(3264, 1836), // 5.99 MP (16:9)
            ResolutionSize(3056, 3056), // 9.34 MP (1:1)
            ResolutionSize(2448, 2448), // 5.99 MP (1:1)
            ResolutionSize(2048, 1536), // 3.15 MP (4:3)
            ResolutionSize(1920, 1080), // 2.07 MP (16:9)
            ResolutionSize(1440, 1440), // 2.07 MP (1:1)
        )

    /** Realistic 5 MP front selfie sensor JPEG table across 4:3, 16:9, 1:1. */
    private val selfie5MpSizes =
        listOf(
            ResolutionSize(2592, 1944), // 5.04 MP (4:3)
            ResolutionSize(2560, 1440), // 3.69 MP (16:9)
            ResolutionSize(2048, 1536), // 3.15 MP (4:3)
            ResolutionSize(1944, 1944), // 3.78 MP (1:1)
            ResolutionSize(1920, 1080), // 2.07 MP (16:9)
            ResolutionSize(1600, 1200), // 1.92 MP (4:3)
            ResolutionSize(1440, 1440), // 2.07 MP (1:1)
            ResolutionSize(1280, 720), // 0.92 MP (16:9)
        )

    private fun assertPhoto(
        sizes: List<ResolutionSize>,
        ratio: CameraAspectRatio,
        tier: PhotoResolutionTier,
        expectedW: Int,
        expectedH: Int,
    ) {
        assertEquals(
            ResolutionSize(expectedW, expectedH),
            ResolutionPolicy.selectPhotoOutputSize(sizes, ratio, tier),
        )
    }

    @Test
    fun pixel12MpSelectsExpectedSizesAcrossRatiosAndTiers() {
        assertPhoto(pixel12MpSizes, CameraAspectRatio.RATIO_4_3, PhotoResolutionTier.FULL, 4032, 3024)
        assertPhoto(pixel12MpSizes, CameraAspectRatio.RATIO_4_3, PhotoResolutionTier.MEDIUM, 3264, 2448)
        assertPhoto(pixel12MpSizes, CameraAspectRatio.RATIO_4_3, PhotoResolutionTier.SMALL, 2048, 1536)

        assertPhoto(pixel12MpSizes, CameraAspectRatio.RATIO_16_9, PhotoResolutionTier.FULL, 4032, 2268)
        assertPhoto(pixel12MpSizes, CameraAspectRatio.RATIO_16_9, PhotoResolutionTier.MEDIUM, 3840, 2160)
        assertPhoto(pixel12MpSizes, CameraAspectRatio.RATIO_16_9, PhotoResolutionTier.SMALL, 1920, 1080)

        assertPhoto(pixel12MpSizes, CameraAspectRatio.RATIO_1_1, PhotoResolutionTier.FULL, 3024, 3024)
        assertPhoto(pixel12MpSizes, CameraAspectRatio.RATIO_1_1, PhotoResolutionTier.MEDIUM, 2048, 2048)
        assertPhoto(pixel12MpSizes, CameraAspectRatio.RATIO_1_1, PhotoResolutionTier.SMALL, 1440, 1440)
    }

    @Test
    fun flagship50MpSelectsFull50MpAndCappedMediumSmall() {
        assertPhoto(flagship50MpSizes, CameraAspectRatio.RATIO_4_3, PhotoResolutionTier.FULL, 8160, 6120)
        assertPhoto(flagship50MpSizes, CameraAspectRatio.RATIO_4_3, PhotoResolutionTier.MEDIUM, 3264, 2448)
        assertPhoto(flagship50MpSizes, CameraAspectRatio.RATIO_4_3, PhotoResolutionTier.SMALL, 2048, 1536)

        assertPhoto(flagship50MpSizes, CameraAspectRatio.RATIO_16_9, PhotoResolutionTier.FULL, 8160, 4590)
        assertPhoto(flagship50MpSizes, CameraAspectRatio.RATIO_16_9, PhotoResolutionTier.MEDIUM, 3264, 1836)
        assertPhoto(flagship50MpSizes, CameraAspectRatio.RATIO_16_9, PhotoResolutionTier.SMALL, 1920, 1080)

        assertPhoto(flagship50MpSizes, CameraAspectRatio.RATIO_1_1, PhotoResolutionTier.FULL, 6120, 6120)
        assertPhoto(flagship50MpSizes, CameraAspectRatio.RATIO_1_1, PhotoResolutionTier.MEDIUM, 2448, 2448)
        assertPhoto(flagship50MpSizes, CameraAspectRatio.RATIO_1_1, PhotoResolutionTier.SMALL, 1440, 1440)
    }

    @Test
    fun selfie5MpClampsMediumToSensorMaxAndDeduplicatesOptions() {
        // 4:3: sensor max is 5 MP (<= 8.5 MP cap), so FULL and MEDIUM both resolve to 2592x1944.
        assertPhoto(selfie5MpSizes, CameraAspectRatio.RATIO_4_3, PhotoResolutionTier.FULL, 2592, 1944)
        assertPhoto(selfie5MpSizes, CameraAspectRatio.RATIO_4_3, PhotoResolutionTier.MEDIUM, 2592, 1944)
        assertPhoto(selfie5MpSizes, CameraAspectRatio.RATIO_4_3, PhotoResolutionTier.SMALL, 2048, 1536)

        assertPhoto(selfie5MpSizes, CameraAspectRatio.RATIO_16_9, PhotoResolutionTier.FULL, 2560, 1440)
        assertPhoto(selfie5MpSizes, CameraAspectRatio.RATIO_16_9, PhotoResolutionTier.MEDIUM, 2560, 1440)
        assertPhoto(selfie5MpSizes, CameraAspectRatio.RATIO_16_9, PhotoResolutionTier.SMALL, 1920, 1080)

        assertPhoto(selfie5MpSizes, CameraAspectRatio.RATIO_1_1, PhotoResolutionTier.FULL, 1944, 1944)
        assertPhoto(selfie5MpSizes, CameraAspectRatio.RATIO_1_1, PhotoResolutionTier.MEDIUM, 1944, 1944)
        assertPhoto(selfie5MpSizes, CameraAspectRatio.RATIO_1_1, PhotoResolutionTier.SMALL, 1440, 1440)

        // Deduplicated Settings options omit MEDIUM because it equals FULL (5 MP).
        val options = ResolutionPolicy.availablePhotoOptions(selfie5MpSizes, CameraAspectRatio.RATIO_4_3)
        assertEquals(listOf(PhotoResolutionTier.FULL, PhotoResolutionTier.SMALL), options.map { it.tier })
        assertEquals(listOf("5 MP", "3.1 MP"), options.map { it.megapixelsLabel })

        // Persisted MEDIUM maps cleanly onto FULL for picker highlighting without mutating preference.
        assertEquals(
            PhotoResolutionTier.FULL,
            ResolutionPolicy.effectivePhotoTier(
                options,
                PhotoResolutionTier.MEDIUM,
                selfie5MpSizes,
                CameraAspectRatio.RATIO_4_3,
            ),
        )
    }

    @Test
    fun photoSelectionFallsBackCleanlyWhenNoSizeFitsCapOrAspectAndIsOrderIndependent() {
        // All sizes exceed SMALL cap (3.5 MP) -> deterministic smallest above cap.
        val onlyLarge = listOf(ResolutionSize(4032, 3024), ResolutionSize(3264, 2448))
        assertPhoto(onlyLarge, CameraAspectRatio.RATIO_4_3, PhotoResolutionTier.SMALL, 3264, 2448)

        // Aspect ratio 3:2 absent from HAL -> falls back to native 4:3 pool while honoring tier cap.
        assertPhoto(pixel12MpSizes, CameraAspectRatio.RATIO_3_2, PhotoResolutionTier.MEDIUM, 3264, 2448)

        // Reversed input order produces identical output.
        for (ratio in CameraAspectRatio.entries) {
            for (tier in PhotoResolutionTier.entries) {
                assertEquals(
                    ResolutionPolicy.selectPhotoOutputSize(pixel12MpSizes, ratio, tier),
                    ResolutionPolicy.selectPhotoOutputSize(pixel12MpSizes.reversed(), ratio, tier),
                )
            }
        }

        // Empty or invalid sizes return null.
        assertNull(
            ResolutionPolicy.selectPhotoOutputSize(
                emptyList(),
                CameraAspectRatio.RATIO_4_3,
                PhotoResolutionTier.FULL,
            ),
        )
        assertNull(
            ResolutionPolicy.selectPhotoOutputSize(
                listOf(ResolutionSize(0, 1080), ResolutionSize(1920, -1)),
                CameraAspectRatio.RATIO_4_3,
                PhotoResolutionTier.FULL,
            ),
        )
    }

    @Test
    fun formatMegapixelsProducesExpectedHumanReadableLabels() {
        assertEquals("50 MP", ResolutionPolicy.formatMegapixels(ResolutionSize(8160, 6120)))
        assertEquals("12 MP", ResolutionPolicy.formatMegapixels(ResolutionSize(4032, 3024)))
        assertEquals("8 MP", ResolutionPolicy.formatMegapixels(ResolutionSize(3264, 2448)))
        assertEquals("5 MP", ResolutionPolicy.formatMegapixels(ResolutionSize(2592, 1944)))
        assertEquals("3.1 MP", ResolutionPolicy.formatMegapixels(ResolutionSize(2048, 1536)))
        assertEquals("2.1 MP", ResolutionPolicy.formatMegapixels(ResolutionSize(1920, 1080)))
        assertEquals("0.3 MP", ResolutionPolicy.formatMegapixels(ResolutionSize(640, 480)))
    }

    @Test
    fun availablePhotoOptionsOn12MpAndLowMpSensors() {
        val options12 = ResolutionPolicy.availablePhotoOptions(pixel12MpSizes, CameraAspectRatio.RATIO_4_3)
        assertEquals(
            listOf(PhotoResolutionTier.FULL, PhotoResolutionTier.MEDIUM, PhotoResolutionTier.SMALL),
            options12.map { it.tier },
        )
        assertEquals(listOf("12 MP", "8 MP", "3.1 MP"), options12.map { it.megapixelsLabel })

        // Single-resolution 2 MP sensor collapses all 3 tiers to FULL only.
        val single2Mp = listOf(ResolutionSize(1600, 1200))
        val options2 = ResolutionPolicy.availablePhotoOptions(single2Mp, CameraAspectRatio.RATIO_4_3)
        assertEquals(listOf(PhotoResolutionTier.FULL), options2.map { it.tier })
        assertEquals(listOf("1.9 MP"), options2.map { it.megapixelsLabel })

        // Empty list returns all 3 tiers with null MP labels so Settings still renders cleanly.
        val optionsEmpty = ResolutionPolicy.availablePhotoOptions(emptyList(), CameraAspectRatio.RATIO_4_3)
        assertEquals(PhotoResolutionTier.entries, optionsEmpty.map { it.tier })
        assertTrue(optionsEmpty.all { it.megapixelsLabel == null && it.resolvedSize == null })
    }

    @Test
    fun videoQualitySelectionAndFallbackRules() {
        val backFull = setOf(VideoResolutionTier.UHD_4K, VideoResolutionTier.FHD_1080P, VideoResolutionTier.HD_720P)
        val front1080p = setOf(VideoResolutionTier.FHD_1080P, VideoResolutionTier.HD_720P)
        val only720p = setOf(VideoResolutionTier.HD_720P)
        val only4kAnd1080p = setOf(VideoResolutionTier.UHD_4K, VideoResolutionTier.FHD_1080P)

        // Exact matches when supported.
        assertEquals(
            VideoResolutionTier.UHD_4K,
            ResolutionPolicy.selectVideoQuality(backFull, VideoResolutionTier.UHD_4K),
        )
        assertEquals(
            VideoResolutionTier.FHD_1080P,
            ResolutionPolicy.selectVideoQuality(backFull, VideoResolutionTier.FHD_1080P),
        )
        assertEquals(
            VideoResolutionTier.HD_720P,
            ResolutionPolicy.selectVideoQuality(backFull, VideoResolutionTier.HD_720P),
        )

        // 4K requested on 1080p-only front lens -> falls back to 1080p.
        assertEquals(
            VideoResolutionTier.FHD_1080P,
            ResolutionPolicy.selectVideoQuality(front1080p, VideoResolutionTier.UHD_4K),
        )
        // 720p requested on 1080p front lens -> honors 720p.
        assertEquals(
            VideoResolutionTier.HD_720P,
            ResolutionPolicy.selectVideoQuality(front1080p, VideoResolutionTier.HD_720P),
        )
        // 4K requested on 720p-only lens -> falls back to 720p.
        assertEquals(
            VideoResolutionTier.HD_720P,
            ResolutionPolicy.selectVideoQuality(only720p, VideoResolutionTier.UHD_4K),
        )

        // All supported tiers higher than requested -> falls back to highest available.
        assertEquals(
            VideoResolutionTier.UHD_4K,
            ResolutionPolicy.selectVideoQuality(only4kAnd1080p, VideoResolutionTier.HD_720P),
        )

        // Empty supported set preserves requested tier.
        assertEquals(
            VideoResolutionTier.FHD_1080P,
            ResolutionPolicy.selectVideoQuality(emptySet(), VideoResolutionTier.FHD_1080P),
        )

        // Settings tier visibility gates 4K strictly on support.
        assertEquals(
            listOf(VideoResolutionTier.UHD_4K, VideoResolutionTier.FHD_1080P, VideoResolutionTier.HD_720P),
            ResolutionPolicy.availableVideoTiers(supportsUhd4k = true),
        )
        assertEquals(
            listOf(VideoResolutionTier.FHD_1080P, VideoResolutionTier.HD_720P),
            ResolutionPolicy.availableVideoTiers(supportsUhd4k = false),
        )
    }
}
