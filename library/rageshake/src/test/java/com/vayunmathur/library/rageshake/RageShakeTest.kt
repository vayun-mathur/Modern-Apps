package com.vayunmathur.library.rageshake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class RageShakeTest {
    @Test
    fun shakeRequiresThreeSpacedJolts() {
        val detector = ShakePatternDetector()
        val jolt = SENSOR_MANAGER_GRAVITY * 3f
        assertFalse(detector.onSample(jolt, 0f, 0f, 0L))
        // An immediate re-crossing is the same swing, not a second jolt.
        assertFalse(detector.onSample(jolt, 0f, 0f, 50L))
        assertFalse(detector.onSample(jolt, 0f, 0f, 300L))
        assertTrue(detector.onSample(jolt, 0f, 0f, 600L))
    }

    @Test
    fun shakeIgnoresRestingAndSlowJolts() {
        val detector = ShakePatternDetector()
        assertFalse(detector.onSample(0f, 0f, SENSOR_MANAGER_GRAVITY, 0L))
        val jolt = SENSOR_MANAGER_GRAVITY * 3f
        assertFalse(detector.onSample(jolt, 0f, 0f, 0L))
        // Second jolt falls outside the window: the pattern restarts.
        assertFalse(detector.onSample(jolt, 0f, 0f, 5_000L))
        assertFalse(detector.onSample(jolt, 0f, 0f, 5_300L))
    }

    @Test
    fun shakeCooldownSuppressesImmediateRetrigger() {
        val detector = ShakePatternDetector()
        val jolt = SENSOR_MANAGER_GRAVITY * 3f
        detector.onSample(jolt, 0f, 0f, 0L)
        detector.onSample(jolt, 0f, 0f, 300L)
        assertTrue(detector.onSample(jolt, 0f, 0f, 600L))
        assertFalse(detector.onSample(jolt, 0f, 0f, 900L))
        assertFalse(detector.onSample(jolt, 0f, 0f, 1_200L))
        assertFalse(detector.onSample(jolt, 0f, 0f, 1_500L))
    }

    @Test
    fun reportZipRoundTrips() {
        val entries =
            linkedMapOf(
                "manifest.json" to
                    RageShake.renderManifest(
                        listOf("appPackage" to "com.example", "description" to "it broke \"hard\""),
                    ),
                "logs.txt" to "first\nsecond\n",
            )
        val bytes = ByteArrayOutputStream().also { RageShake.writeReportZip(it, entries) }.toByteArray()
        val read = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                read[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertEquals(entries, read)
        assertTrue(read.getValue("manifest.json").contains("\\\"hard\\\""))
    }

    private companion object {
        const val SENSOR_MANAGER_GRAVITY = 9.80665f
    }
}
