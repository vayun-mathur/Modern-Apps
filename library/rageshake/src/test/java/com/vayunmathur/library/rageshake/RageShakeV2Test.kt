package com.vayunmathur.library.rageshake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlin.io.path.createTempDirectory

class RageShakeV2Test {
    @Test
    fun uniqueZipEntryNameSanitizesAndDeduplicates() {
        val used = HashSet<String>()
        assertEquals("attachments/my_photo.jpg", RageShakeAttachmentLoader.uniqueZipEntryName("my photo.jpg", used))
        assertEquals("attachments/my_photo_2.jpg", RageShakeAttachmentLoader.uniqueZipEntryName("my photo.jpg", used))
        assertEquals("attachments/clip.mp4", RageShakeAttachmentLoader.uniqueZipEntryName("../clip.mp4", used))
    }

    @Test
    fun binaryZipRoundTripsScreenshotAndAttachments() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val clip = byteArrayOf(0x00, 0x01, 0x02, 0x03)
        val entries =
            linkedMapOf(
                "manifest.json" to """{"format":"2"}""".toByteArray(),
                "screenshot.png" to png,
                "attachments/clip.mp4" to clip,
            )
        val baos = ByteArrayOutputStream()
        RageShake.writeReportZipBytes(baos, entries)

        val readBack = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                readBack[e.name] = zis.readBytes()
                zis.closeEntry()
            }
        }
        assertTrue(readBack["screenshot.png"]!!.contentEquals(png))
        assertTrue(readBack["attachments/clip.mp4"]!!.contentEquals(clip))
    }

    @Test
    fun postCrashWatermarkFiresOncePerCrashTimestamp() {
        val dir = createTempDirectory("postcrash-test").toFile()
        try {
            assertFalse(PostCrashPrompt.checkAndUpdateWatermark(dir, 0L))
            assertTrue(PostCrashPrompt.checkAndUpdateWatermark(dir, 1_700_000_000_000L))
            assertFalse(PostCrashPrompt.checkAndUpdateWatermark(dir, 1_700_000_000_000L))
            assertTrue(PostCrashPrompt.checkAndUpdateWatermark(dir, 1_700_000_010_000L))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun formatBytesFormatsReadableUnits() {
        assertEquals("512 B", RageShake.formatBytes(512))
        assertEquals("2 KB", RageShake.formatBytes(2048))
        assertEquals("1.5 MB", RageShake.formatBytes((1.5 * 1024 * 1024).toInt()))
    }

    @Test
    fun collectCrashFilesIncludesSeccompLastTrapAlongsideJvmCrashes() {
        val dir = createTempDirectory("rageshake-crashes").toFile()
        try {
            val crashesDir = dir.resolve("crashes").apply { mkdirs() }
            crashesDir.resolve("last_crash.txt").writeText("java.lang.IllegalStateException: boom")
            val trapRecord =
                "arch=aarch64 syscall=198 si_arch=0xc00000b7 arg0=0x11 arg1=0x3 pc=0x1234 profile=0 flags=0x0\n"
            crashesDir.resolve("seccomp_last_trap.txt").writeText(trapRecord)
            crashesDir.resolve("ignored.bin").writeText("ignore me")

            val entries = RageShake.collectCrashFiles(dir)
            assertEquals(
                listOf("crashes/last_crash.txt", "crashes/seccomp_last_trap.txt"),
                entries.keys.toList(),
            )
            assertTrue(entries.getValue("crashes/seccomp_last_trap.txt").contains("arg0=0x11"))
            assertFalse(entries.containsKey("crashes/ignored.bin"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
