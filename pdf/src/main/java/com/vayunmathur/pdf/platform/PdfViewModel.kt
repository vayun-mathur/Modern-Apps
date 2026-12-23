package com.vayunmathur.pdf.platform

import android.annotation.SuppressLint
import android.app.Application
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.pdf.data.CapturedImage
import com.vayunmathur.pdf.data.Quadrilateral
import com.vayunmathur.pdf.util.PdfNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
private data class SavedCapturedImage(
    val uri: String,
    val id: Long,
    val crop: List<Float>? = null,
    val quad: List<Float>? = null,
)

/** Pdf View Model: manages startup hydration, captured scan pages, and PDF export. */
class PdfViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(application) {
    @SuppressLint("VisibleForTests")
    constructor(application: Application) : this(application, SavedStateHandle())

    // --- Startup local state hydration -------------------------------------

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * Flips true once initial local viewer preferences and native library
     * availability have been hydrated off the main thread (even when empty).
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PdfSubstituteFonts.init(getApplication())
                    PdfStateStore.warmUp(getApplication())
                    PdfNative.isAvailable
                }
            } finally {
                _hasLoaded.value = true
            }
        }
    }

    // --- Captured images / cropping ----------------------------------------

    private val _capturedImages = MutableStateFlow(restoreCapturedImages())
    val capturedImages: StateFlow<List<CapturedImage>> = _capturedImages.asStateFlow()
    private var nextCapturedId =
        savedStateHandle.get<Long>(KEY_NEXT_ID)
            ?: ((_capturedImages.value.maxOfOrNull { it.id } ?: 0L) + 1L)

    fun addCapturedImage(uri: Uri): Int {
        val updated = _capturedImages.value + CapturedImage(uri, id = nextCapturedId++)
        updateCapturedImages(updated)
        return updated.lastIndex
    }

    fun removeCapturedImage(index: Int) {
        val current = _capturedImages.value
        if (index !in current.indices) return
        updateCapturedImages(current.toMutableList().also { it.removeAt(index) })
    }

    fun moveCapturedImage(
        from: Int,
        to: Int,
    ) {
        val current = _capturedImages.value
        if (from !in current.indices || to !in current.indices) return
        updateCapturedImages(current.toMutableList().also { it.add(to, it.removeAt(from)) })
    }

    fun updateQuadrilateral(
        index: Int,
        quadrilateral: Quadrilateral,
    ) {
        val current = _capturedImages.value
        if (index !in current.indices) return
        val updated =
            current.toMutableList().also {
                it[index] = it[index].copy(quadrilateral = quadrilateral, cropRect = quadrilateral.toBoundingRect())
            }
        updateCapturedImages(updated)
    }

    // --- PDF export from captured images -----------------------------------

    /** Immutable value describing pdf write result; carries targetUri, success. */
    data class PdfWriteResult(
        val targetUri: Uri,
        val success: Boolean,
    )

    private val _pdfWriteResults = MutableSharedFlow<PdfWriteResult>(extraBufferCapacity = 1)
    val pdfWriteResults: SharedFlow<PdfWriteResult> = _pdfWriteResults.asSharedFlow()

    fun exportCapturedPdf(
        targetUri: Uri,
        filter: ScanFilter = ScanFilter.NONE,
        addOcr: Boolean = false,
    ) {
        val snapshot = _capturedImages.value
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val ok = savePdfToUri(ctx, snapshot, targetUri, filter, addOcr)
            _pdfWriteResults.emit(PdfWriteResult(targetUri, ok))
        }
    }

    fun clearCapturedImages() {
        updateCapturedImages(emptyList())
    }

    private fun updateCapturedImages(updated: List<CapturedImage>) {
        _capturedImages.value = updated
        savedStateHandle[KEY_NEXT_ID] = nextCapturedId
        val serialized = updated.map { it.toSaved() }
        try {
            savedStateHandle[KEY_CAPTURED_IMAGES] = Json.encodeToString(serialized)
        } catch (e: SerializationException) {
            Log.status(TAG, "Failed to persist captured images to SavedStateHandle", e)
        }
    }

    private fun restoreCapturedImages(): List<CapturedImage> {
        val raw = savedStateHandle.get<String>(KEY_CAPTURED_IMAGES) ?: return emptyList()
        return try {
            Json.decodeFromString<List<SavedCapturedImage>>(raw).mapNotNull { it.toModel() }
        } catch (e: SerializationException) {
            Log.status(TAG, "Corrupted captured images in SavedStateHandle; resetting", e)
            savedStateHandle.remove<String>(KEY_CAPTURED_IMAGES)
            emptyList()
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Invalid captured images in SavedStateHandle; resetting", e)
            savedStateHandle.remove<String>(KEY_CAPTURED_IMAGES)
            emptyList()
        }
    }

    private companion object {
        const val TAG = "PdfViewModel"
        const val KEY_CAPTURED_IMAGES = "captured_images_json"
        const val KEY_NEXT_ID = "next_captured_id"
        const val RECT_FLOATS = 4
        const val QUAD_FLOATS = 8

        fun CapturedImage.toSaved(): SavedCapturedImage =
            SavedCapturedImage(
                uri = uri.toString(),
                id = id,
                crop = cropRect?.let { listOf(it.left, it.top, it.right, it.bottom) },
                quad =
                    quadrilateral?.let { q ->
                        listOf(
                            q.topLeft.x,
                            q.topLeft.y,
                            q.topRight.x,
                            q.topRight.y,
                            q.bottomRight.x,
                            q.bottomRight.y,
                            q.bottomLeft.x,
                            q.bottomLeft.y,
                        )
                    },
            )

        fun SavedCapturedImage.toModel(): CapturedImage? {
            if (uri.isBlank()) return null
            val parsedRect =
                crop?.takeIf { it.size == RECT_FLOATS }?.let {
                    Rect(it[0], it[1], it[2], it[3])
                }
            val parsedQuad =
                quad?.takeIf { it.size == QUAD_FLOATS }?.let {
                    Quadrilateral(
                        topLeft = Offset(it[0], it[1]),
                        topRight = Offset(it[2], it[3]),
                        bottomRight = Offset(it[4], it[5]),
                        bottomLeft = Offset(it[6], it[7]),
                    )
                }
            return CapturedImage(
                uri = uri.toUri(),
                cropRect = parsedRect,
                quadrilateral = parsedQuad,
                id = id,
            )
        }
    }
}
