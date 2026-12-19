package com.vayunmathur.camera.platform

import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.camera.domain.FrameCrop
import com.vayunmathur.camera.domain.PlaneView
import com.vayunmathur.camera.platform.camera2.AnalysisFrame
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** In-PHOTO QR result flow on the ViewModel (no QR mode to switch to). */
@RunWith(RobolectricTestRunner::class)
class QrInPhotoViewModelTest {

    private fun vm() = CameraViewModel(ApplicationProvider.getApplicationContext())

    @Test
    fun defaultModeIsPhotoAndResultFlowsThere() {
        val viewModel = vm()
        assertEquals(CameraMode.PHOTO, viewModel.cameraMode.value)
        assertNull(viewModel.qrResult.value)
        viewModel.setQrResult("https://example.com/from-photo-mode")
        assertEquals("https://example.com/from-photo-mode", viewModel.qrResult.value)
        // Dismissing the chip never leaves PHOTO or blocks the shutter.
        viewModel.setQrResult(null)
        assertNull(viewModel.qrResult.value)
        assertEquals(CameraMode.PHOTO, viewModel.cameraMode.value)
    }

    @Test
    fun dispatchAnalysisFrameRunsWearPreviewTapBeforeAnalysisSink() {
        val viewModel = vm()
        val order = mutableListOf<String>()
        val plane = PlaneView(ByteBuffer.wrap(ByteArray(16)), 4, 1, 4, 4)
        val frame = object : AnalysisFrame {
            override val width = 4
            override val height = 4
            override val timestampNs = 1L
            override val rotationDegrees = 0
            override val cropRect = FrameCrop.fullFrame(4, 4)
            override val yPlane = plane
            override val planes = listOf(plane)
            override fun close() = Unit
        }
        viewModel.wearPreviewTap = { order.add("wear") }
        viewModel.setAnalysisSink { order.add("sink") }

        viewModel.dispatchAnalysisFrame(frame)
        assertEquals(listOf("wear", "sink"), order)

        // A failure in wearPreviewTap stays isolated and never prevents analysisSink from running.
        order.clear()
        viewModel.wearPreviewTap = { error("tap failure") }
        viewModel.dispatchAnalysisFrame(frame)
        assertEquals(listOf("sink"), order)
    }
}
