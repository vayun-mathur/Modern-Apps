package com.vayunmathur.library.wearlink

import com.vayunmathur.library.log.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Crash-safe atomic text/JSON file writer shared by wear offline stores:
 * writes UTF-8 bytes to a sibling `.tmp` file, flushes/syncs it, and
 * atomically renames it over the target file, deleting the `.tmp` file on
 * any error so a process kill never leaves a truncated JSON file behind.
 */
object AtomicJsonFile {
    private const val TAG = "AtomicJsonFile"

    /**
     * Atomically write [text] (UTF-8) to [file]. Returns `true` on success,
     * `false` on I/O or rename failure (with the `.tmp` cleaned up).
     */
    fun writeTextAtomic(
        file: File,
        text: String,
    ): Boolean = writeBytesAtomic(file, text.encodeToByteArray())

    /**
     * Atomically write [bytes] to [file]. Returns `true` on success,
     * `false` on I/O or rename failure (with the `.tmp` cleaned up).
     */
    fun writeBytesAtomic(
        file: File,
        bytes: ByteArray,
    ): Boolean {
        val target = file.absoluteFile
        val parent = target.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            safeLog("failed to create parent directory for ${target.name}")
            return false
        }
        val tmp =
            try {
                File.createTempFile("tmp-${target.name}-", ".tmp", parent)
            } catch (e: IOException) {
                safeLog("temp file create failed for ${target.name}: ${e.message}")
                return false
            }
        return try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                safeLog("atomic rename failed for ${target.name}")
                return false
            }
            true
        } catch (e: IOException) {
            runCatching { tmp.delete() }
            safeLog("atomic write failed for ${target.name}: ${e.message}")
            false
        }
    }

    private fun safeLog(message: String) {
        runCatching { Log.status(TAG, message) }
    }
}
