package com.vayunmathur.library.util

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** BackupHelper unzip containment: entries must never write outside the target dir. */
class LibraryBackupZipSlipTest {

    private fun createTempDir(name: String): File =
        java.nio.file.Files.createTempDirectory(name).toFile()

    private fun zipBytes(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            entries.forEach { (name, body) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(body.toByteArray())
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test fun unzipRejectsParentTraversalEntryAndWritesNothingOutside() {
        val target = createTempDir("zipslip-target")
        val escaped = File(target.parentFile, "zipslip-escaped.txt")
        escaped.delete()
        val bytes = zipBytes(mapOf("../zipslip-escaped.txt" to "pwned"))
        assertFailsWith<Exception> {
            BackupHelper.unzipFiles(ByteArrayInputStream(bytes), target)
        }
        assertFalse(escaped.exists(), "entry ../zipslip-escaped.txt must not write outside target dir")
        assertFalse(File(target, "zipslip-escaped.txt").exists())
    }

    @Test fun unzipAbsoluteEntryNeverWritesAtTheAbsoluteLocation() {
        val target = createTempDir("zipslip-abs-target")
        val escaped = File(createTempDir("zipslip-abs"), "abs-escaped.txt")
        val bytes = zipBytes(mapOf(escaped.absolutePath to "pwned"))
        // File(parent, absoluteName) joins under the parent on this platform,
        // so the entry may either be rejected or land inside the target; it
        // must never be written at the absolute location it names.
        runCatching { BackupHelper.unzipFiles(ByteArrayInputStream(bytes), target) }
        assertFalse(escaped.exists(), "absolute entry must not write outside target dir")
    }

    @Test fun unzipRejectsNestedTraversalEntry() {
        val target = createTempDir("zipslip-nested-target")
        val escaped = File(target.parentFile, "zipslip-nested-escaped.txt")
        escaped.delete()
        val bytes = zipBytes(mapOf("sub/../../zipslip-nested-escaped.txt" to "pwned"))
        assertFailsWith<Exception> {
            BackupHelper.unzipFiles(ByteArrayInputStream(bytes), target)
        }
        assertFalse(escaped.exists(), "nested ../ entry must not write outside target dir")
    }

    @Test fun unzipStillAcceptsNormalNestedEntries() {
        val target = createTempDir("zipslip-ok-target")
        val bytes = zipBytes(mapOf("a.txt" to "alpha", "sub/b.txt" to "beta"))
        BackupHelper.unzipFiles(ByteArrayInputStream(bytes), target)
        assertTrue(File(target, "a.txt").readText() == "alpha")
        assertTrue(File(target, "sub/b.txt").readText() == "beta")
    }
}
