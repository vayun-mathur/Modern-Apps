package com.vayunmathur.pdf.platform

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.pdf.data.Quadrilateral
import com.vayunmathur.pdf.ui.EditTool
import com.vayunmathur.pdf.ui.MarkupKind
import com.vayunmathur.pdf.ui.SafePdfViewerState
import com.vayunmathur.pdf.ui.ShapeKind
import com.vayunmathur.pdf.ui.safePdfViewerStateSaver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class PdfAuditStatePersistenceTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun stateStoreRecoversFromCorruptedEntryAndNegativePages() {
        val uri = Uri.parse("content://docs/corrupted.pdf")
        val prefs = app.getSharedPreferences("pdf_viewer_state", Context.MODE_PRIVATE)
        PdfStateStore.saveSafePage(app, uri, 5)
        assertEquals(5, PdfStateStore.restoreSafePage(app, uri))

        // Corrupt the stored key with a String instead of an Int.
        val key = prefs.all.keys.first { it.contains("corrupted") }
        prefs.edit(commit = true) { putString(key, "not-an-int") }
        assertEquals(0, PdfStateStore.restoreSafePage(app, uri))
        assertFalse(prefs.contains(key), "corrupted entry should be removed")

        // Negative page indices clamp cleanly to 0.
        PdfStateStore.saveSafePage(app, uri, -7)
        assertEquals(0, PdfStateStore.restoreSafePage(app, uri))
    }

    @Test
    fun pdfViewModelPersistsCapturedImagesAcrossSavedStateHandle() {
        val handle = SavedStateHandle()
        val vm1 = PdfViewModel(app, handle)
        val uri1 = Uri.parse("content://scan/page1.jpg")
        val uri2 = Uri.parse("content://scan/page2.jpg")
        vm1.addCapturedImage(uri1)
        vm1.addCapturedImage(uri2)
        val quad =
            Quadrilateral(
                topLeft = Offset(0.1f, 0.1f),
                topRight = Offset(0.9f, 0.1f),
                bottomRight = Offset(0.9f, 0.9f),
                bottomLeft = Offset(0.1f, 0.9f),
            )
        vm1.updateQuadrilateral(0, quad)

        // Recreate a new ViewModel over the same SavedStateHandle (simulates process death).
        val vm2 = PdfViewModel(app, handle)
        val restored = vm2.capturedImages.value
        assertEquals(2, restored.size)
        assertEquals(uri1, restored[0].uri)
        assertEquals(quad, restored[0].quadrilateral)
        assertEquals(uri2, restored[1].uri)
        assertNull(restored[1].quadrilateral)

        // Next captured image gets a fresh distinct id.
        vm2.addCapturedImage(Uri.parse("content://scan/page3.jpg"))
        assertTrue(vm2.capturedImages.value[2].id > restored[1].id)
    }

    @Test
    fun pdfViewModelRecoversFromCorruptSavedStateHandleJson() {
        val handle = SavedStateHandle(mapOf("captured_images_json" to "{not valid json"))
        val vm = PdfViewModel(app, handle)
        assertTrue(vm.capturedImages.value.isEmpty())
    }

    @Test
    fun viewerStateSaverPreservesUiStateAndNeverPersistsPasswords() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val saver = safePdfViewerStateSaver(scope)
        val original =
            SafePdfViewerState(scope).apply {
                editMode = true
                showSaveMenu = true
                tool = EditTool.DRAW
                shape = ShapeKind.STAR_FILL
                markup = MarkupKind.UNDERLINE
                color = Color.Blue
                opacity = 0.6f
                strokeWidth = 7f
                showStyle = true
                searching = true
                query = "budget"
                caseSensitive = true
                matchIndex = 3
                showEncrypt = true
                pendingEncryptPw = "top-secret-password"
                pendingNote = 2 to Offset(12f, 34f)
                pendingCallout = Triple(1, Offset(1f, 2f), Offset(3f, 4f))
            }

        val saved = with(saver) { SaverScope { true }.save(original) }
        assertNotNull(saved)
        // Security invariant: PDF passwords must never appear in saved state.
        for (key in saved.keySet()) {
            @Suppress("DEPRECATION")
            val value = saved.get(key)
            assertFalse(
                value.toString().contains("top-secret-password"),
                "SavedState bundle must never contain pendingEncryptPw (key=$key)",
            )
        }

        val restored = saver.restore(saved)
        assertNotNull(restored)
        assertTrue(restored.editMode)
        assertTrue(restored.showSaveMenu)
        assertEquals(EditTool.DRAW, restored.tool)
        assertEquals(ShapeKind.STAR_FILL, restored.shape)
        assertEquals(MarkupKind.UNDERLINE, restored.markup)
        assertEquals(Color.Blue, restored.color)
        assertEquals(0.6f, restored.opacity, 0.001f)
        assertEquals(7f, restored.strokeWidth, 0.001f)
        assertTrue(restored.showStyle)
        assertTrue(restored.searching)
        assertEquals("budget", restored.query)
        assertTrue(restored.caseSensitive)
        assertEquals(3, restored.matchIndex)
        assertTrue(restored.showEncrypt)
        assertEquals(2 to Offset(12f, 34f), restored.pendingNote)
        assertEquals(Triple(1, Offset(1f, 2f), Offset(3f, 4f)), restored.pendingCallout)
        assertNull(restored.pendingEncryptPw)
    }
}
