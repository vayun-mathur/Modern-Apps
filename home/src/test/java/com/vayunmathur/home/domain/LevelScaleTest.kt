package com.vayunmathur.home.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Matter level (0..254) to stream index (0..max) mapping. The TV in the
 * field reports a 0..25 music stream, so 25 is the primary fixture max;
 * the edges that must hold for every max are 0 -> 0 and 254 -> max.
 */
class LevelScaleTest {
    @Test
    fun edgesAreExact() {
        for (max in listOf(1, 15, 25, 100)) {
            assertEquals(0, LevelScale.matterToStream(0, max), "level 0, max $max")
            assertEquals(max, LevelScale.matterToStream(254, max), "level 254, max $max")
            assertEquals(0, LevelScale.streamToMatter(0, max), "stream 0, max $max")
            assertEquals(254, LevelScale.streamToMatter(max, max), "stream max, max $max")
        }
        assertEquals(0, LevelScale.matterToStream(100, 0))
        assertEquals(0, LevelScale.streamToMatter(100, 0))
    }

    @Test
    fun fieldStreamValuesAreExact() {
        // The field TV's 0..25 stream: stream max is Matter 254 exactly in
        // both directions (never 255, never 253), and the exact midpoint
        // 127 (12.5 stream steps) rounds half-up to 13, not to the even 12.
        assertEquals(0, LevelScale.matterToStream(0, 25))
        assertEquals(13, LevelScale.matterToStream(127, 25))
        assertEquals(25, LevelScale.matterToStream(254, 25))
        assertEquals(0, LevelScale.streamToMatter(0, 25))
        assertEquals(254, LevelScale.streamToMatter(25, 25))
    }

    @Test
    fun outOfRangeInputsClamp() {
        assertEquals(25, LevelScale.matterToStream(999, 25))
        assertEquals(0, LevelScale.matterToStream(-5, 25))
        assertEquals(254, LevelScale.streamToMatter(999, 25))
        assertEquals(0, LevelScale.streamToMatter(-5, 25))
    }

    @Test
    fun streamIndicesRoundTripExactly() {
        // Every stream index the TV can report must survive
        // stream -> matter -> stream, or hub state would drift from the
        // hardware on every read-back.
        for (max in listOf(15, 25, 100)) {
            for (index in 0..max) {
                val matter = LevelScale.streamToMatter(index, max)
                assertEquals(index, LevelScale.matterToStream(matter, max), "index $index, max $max")
            }
        }
    }

    @Test
    fun matterLevelsRoundTripWithinOneStreamStep() {
        // 255 matter levels over 26 stream positions cannot all be exact;
        // the committed level must land within one stream step of intent.
        val max = 25
        val oneStep = 254 / max + 1
        for (level in 0..254) {
            val roundTripped =
                LevelScale.streamToMatter(LevelScale.matterToStream(level, max), max)
            assertTrue(
                kotlin.math.abs(roundTripped - level) <= oneStep,
                "level $level round-tripped to $roundTripped",
            )
        }
    }

    @Test
    fun mappingIsMonotonic() {
        var previous = -1
        for (level in 0..254) {
            val index = LevelScale.matterToStream(level, 25)
            assertTrue(index >= previous, "level $level -> $index after $previous")
            previous = index
        }
    }

    @Test
    fun sliderCommitsRoundAndClamp() {
        // The DeviceScreen drag-end commit: the value sent is the position
        // the user sees, with both ends of the travel exact.
        assertEquals(0, LevelScale.fromSlider(0f))
        assertEquals(254, LevelScale.fromSlider(254f))
        assertEquals(124, LevelScale.fromSlider(123.6f))
        assertEquals(123, LevelScale.fromSlider(123.4f))
        assertEquals(0, LevelScale.fromSlider(-3f))
        assertEquals(254, LevelScale.fromSlider(300f))
    }
}
