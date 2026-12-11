package com.vayunmathur.files.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class OptimizeSpaceTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun tempDir(name: String): File =
        File(ctx.cacheDir, "optimize-$name-${System.nanoTime()}").apply { mkdirs() }

    private fun item(file: File): FileBrowserItem =
        FileBrowserItem(
            name = file.name,
            isDirectory = file.isDirectory,
            size = if (file.isFile) file.length() else null,
            realFile = file,
            zipInnerPath = null,
            key = file.absolutePath,
            lastModified = file.lastModified(),
        )

    @Test
    fun `uniform photo and video selections qualify, mixed and other selections do not`() {
        val dir = tempDir("kind")
        val photo = File(dir, "a.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val photo2 = File(dir, "b.PNG").apply { writeBytes(byteArrayOf(4)) }
        val video = File(dir, "c.mp4").apply { writeBytes(byteArrayOf(5)) }
        val video2 = File(dir, "d.webm").apply { writeBytes(byteArrayOf(6)) }
        val text = File(dir, "e.txt").apply { writeText("hi") }
        val already = File(dir, "f.avif").apply { writeBytes(byteArrayOf(7)) }
        val audio = File(dir, "g.mp3").apply { writeBytes(byteArrayOf(8)) }
        val audio2 = File(dir, "h.flac").apply { writeBytes(byteArrayOf(9)) }
        val alreadyOpus = File(dir, "i.opus").apply { writeBytes(byteArrayOf(10)) }
        val folder = File(dir, "sub").apply { mkdirs() }

        assertEquals(OptimizeKind.IMAGES, optimizeKindForSelection(listOf(item(photo))))
        assertEquals(OptimizeKind.IMAGES, optimizeKindForSelection(listOf(item(photo), item(photo2))))
        assertEquals(OptimizeKind.VIDEOS, optimizeKindForSelection(listOf(item(video))))
        assertEquals(OptimizeKind.VIDEOS, optimizeKindForSelection(listOf(item(video), item(video2))))
        assertNull(optimizeKindForSelection(listOf(item(photo), item(video))))
        assertNull(optimizeKindForSelection(listOf(item(text))))
        assertNull(optimizeKindForSelection(listOf(item(already))))
        assertNull(optimizeKindForSelection(listOf(item(photo), item(text))))
        assertEquals(OptimizeKind.AUDIO, optimizeKindForSelection(listOf(item(audio))))
        assertEquals(OptimizeKind.AUDIO, optimizeKindForSelection(listOf(item(audio), item(audio2))))
        assertNull(optimizeKindForSelection(listOf(item(alreadyOpus))))
        assertNull(optimizeKindForSelection(listOf(item(audio), item(photo))))
        assertNull(optimizeKindForSelection(listOf(item(folder))))
        assertNull(optimizeKindForSelection(emptyList()))
        dir.deleteRecursively()
    }

    @Test
    fun `preserved file times are reapplied identically`() {
        val dir = tempDir("times")
        val file = File(dir, "copy.avif").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val dates =
            PreservedDates(
                lastModifiedMillis = 1_234_567_000L,
                creationMillis = 1_111_111_000L,
                dateAddedSeconds = 1_111_111L,
                dateModifiedSeconds = 1_234_567L,
                dateTakenMillis = 1_200_000_000L,
            )
        applyFileTimes(file, dates)
        assertEquals(1_234_567_000L, file.lastModified())
        dir.deleteRecursively()
    }
}
