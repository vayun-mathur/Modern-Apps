package com.vayunmathur.camera.data

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.FileNotFoundException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver

/**
 * Tree-URI handling for the Save location setting, against a real
 * [DocumentsProvider]: a picked folder arrives as a *tree* URI
 * (`.../tree/primary%3APictures%2FTestCam`), while document operations
 * (query for the display name, createDocument for a capture) need the
 * *document* URI for the tree root (`.../tree/.../document/...`).
 * Passing the bare tree URI to either fails on the platform provider
 * (its URI matcher only routes `tree/&#42;/document/&#42;`, and
 * `getDocumentId` rejects a bare tree URI), so the setting read back as
 * the default and every SAF capture fell back to MediaStore.
 */
@Implements(ContentResolver::class)
class CameraDocsContentResolverShadow : ShadowContentResolver() {
    @Implementation
    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? {
        val provider = FakeTreeDocumentsProvider.instance
        if (provider != null && uri.authority == FakeTreeDocumentsProvider.AUTHORITY) {
            return provider.query(uri, projection, Bundle(), null)
        }
        return super.query(uri, projection, selection, selectionArgs, sortOrder)
    }
}

/** Filesystem-backed provider whose root document is `Pictures/TestCam`. */
class FakeTreeDocumentsProvider : DocumentsProvider() {
    override fun onCreate(): Boolean {
        instance = this
        return true
    }

    override fun isChildDocument(parentDocId: String, docId: String): Boolean =
        docId == parentDocId || docId.startsWith("$parentDocId/")

    private fun file(docId: String): File = when {
        docId == ROOT_ID -> rootDir
        docId.startsWith("$ROOT_ID/") -> File(rootDir, docId.removePrefix("$ROOT_ID/"))
        else -> throw FileNotFoundException(docId)
    }

    private fun docId(file: File): String =
        if (file == rootDir) {
            ROOT_ID
        } else {
            "$ROOT_ID/" + file.relativeTo(rootDir).path.replace(File.separatorChar, '/')
        }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cols = projection?.toList() ?: listOf(DocumentsContract.Root.COLUMN_ROOT_ID)
        val cursor = MatrixCursor(cols.toTypedArray())
        cursor.newRow().add(ROOT_ID)
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val cols = projection?.toList() ?: listOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )
        val cursor = MatrixCursor(cols.toTypedArray())
        val target = file(documentId)
        if (target.exists()) {
            val row = cursor.newRow()
            for (col in cols) {
                row.add(
                    when (col) {
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID -> docId(documentId.let { target })
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME ->
                            if (target == rootDir) "TestCam" else target.name
                        DocumentsContract.Document.COLUMN_MIME_TYPE ->
                            if (target.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else "image/jpeg"
                        else -> 0
                    },
                )
            }
        }
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor = MatrixCursor(arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID))

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val parent = file(parentDocumentId)
        parent.mkdirs()
        val target = File(parent, displayName)
        if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) target.mkdirs() else target.createNewFile()
        return docId(target)
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        val target = file(documentId)
        if (!target.exists() && mode.contains("w")) {
            target.parentFile?.mkdirs()
            target.createNewFile()
        }
        if (!target.exists()) throw FileNotFoundException(documentId)
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.parseMode(mode))
    }

    companion object {
        var instance: FakeTreeDocumentsProvider? = null
        const val AUTHORITY = "com.vayunmathur.camera.fakedocs"
        const val ROOT_ID = "primary:Pictures/TestCam"
        lateinit var rootDir: File
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [CameraDocsContentResolverShadow::class])
class CameraSaveLocationTreeUriTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val resolver get() = context.contentResolver
    private val treeUri: Uri =
        DocumentsContract.buildTreeDocumentUri(FakeTreeDocumentsProvider.AUTHORITY, FakeTreeDocumentsProvider.ROOT_ID)

    @Before fun setUp() {
        FakeTreeDocumentsProvider.rootDir =
            File(context.cacheDir, "saf-tree-${System.nanoTime()}").apply { mkdirs() }
        val provider = FakeTreeDocumentsProvider()
        provider.attachInfo(
            context,
            android.content.pm.ProviderInfo().apply {
                authority = FakeTreeDocumentsProvider.AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
                writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
            },
        )
        try {
            val method = Class.forName("org.robolectric.shadows.ShadowContentResolver")
                .getMethod(
                    "registerProviderInternal",
                    String::class.java,
                    android.content.ContentProvider::class.java,
                )
            method.invoke(null, FakeTreeDocumentsProvider.AUTHORITY, provider)
        } catch (e: Exception) {
            val shadow = Shadows.shadowOf(resolver)
            val method = shadow.javaClass.methods.first { it.name.contains("registerProvider") }
            method.invoke(shadow, FakeTreeDocumentsProvider.AUTHORITY, provider)
        }
    }

    @Test fun displayNameResolvesForTreeUri() {
        assertEquals("TestCam", SafDocuments.displayName(resolver, treeUri))
    }

    @Test fun createImageDocCreatesInsideTreeRoot() {
        val created = SafDocuments.createImageDoc(resolver, treeUri, "IMG_0001.jpg")
        assertNotNull(created)
        assertTrue(File(FakeTreeDocumentsProvider.rootDir, "IMG_0001.jpg").isFile)
    }

    @Test fun pickedDocumentUriIsStoredAsTreeUri() {
        // Some pickers hand back the root *document* URI for the chosen
        // folder instead of a tree URI; the setting must still persist
        // (and later resolve) it as the tree.
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, FakeTreeDocumentsProvider.ROOT_ID)
        val viewModel = com.vayunmathur.camera.platform.CameraViewModel(
            context.applicationContext as android.app.Application,
        )
        viewModel.setSaveTreeUri(documentUri)
        assertEquals(SaveTarget.SafTree(treeUri), viewModel.saveTargetMutable.value)
    }
}
