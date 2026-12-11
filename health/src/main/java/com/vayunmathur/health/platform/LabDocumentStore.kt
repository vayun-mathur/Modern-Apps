@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.health.platform

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.vayunmathur.health.intents.HealthIntentContract
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.IntentHelper
import java.io.File
import kotlin.uuid.Uuid

/**
 * Stores lab-report PDFs under `filesDir/lab_documents` (backed up by
 * [AppBackupAgent] like `medical_attachments`). Only the file name is kept
 * in the database; picker Uris do not survive reboot.
 */
object LabDocumentStore {
    private const val TAG = "LabDocumentStore"
    const val DIR = "lab_documents"

    /** Metadata recovered for an imported lab PDF. */
    data class Imported(val fileName: String, val displayName: String, val sizeBytes: Long)

    fun fileFor(context: Context, fileName: String): File {
        val safeName = requireNotNull(HealthIntentContract.sanitizeStorageFileName(fileName)) {
            "Invalid lab document filename"
        }
        return File(File(context.filesDir, DIR).apply { mkdirs() }, safeName)
    }

    fun uriFor(context: Context, fileName: String): Uri = FileProvider.getUriForFile(
        context, "${context.packageName}.fileprovider", fileFor(context, fileName),
    )

    fun exists(context: Context, fileName: String): Boolean =
        HealthIntentContract.sanitizeStorageFileName(fileName) != null &&
            fileFor(context, fileName).isFile

    @Suppress("TooGenericExceptionCaught")
    fun import(context: Context, uri: Uri): Imported? {
        val displayName = IntentHelper.getFileName(context, uri) ?: "lab-report.pdf"
        val fileName = "lab_${Uuid.random()}.pdf"
        val dest = fileFor(context, fileName)
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            if (dest.length() == 0L) { dest.delete(); return null }
            Imported(fileName, displayName, dest.length())
        } catch (e: Exception) {
            Log.error(TAG, "Could not import lab PDF", e)
            dest.delete()
            null
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun delete(context: Context, fileName: String) {
        try {
            fileFor(context, fileName).delete()
        } catch (e: Exception) {
            Log.status(TAG, "Could not delete lab PDF file", e)
        }
    }
}
