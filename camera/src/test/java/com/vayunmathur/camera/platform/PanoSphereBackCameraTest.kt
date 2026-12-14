package com.vayunmathur.camera.platform

import android.hardware.camera2.CameraMetadata
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.domain.LensType
import com.vayunmathur.camera.domain.PhysicalLens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * Pano/Sphere back-camera-only policy: entering PANORAMA/PHOTOSPHERE from
 * the front lens forces the back lens, flipping is a no-op inside those
 * modes, and other modes keep flipping freely.
 */
@RunWith(RobolectricTestRunner::class)
class PanoSphereBackCameraTest {

    private fun vm() = CameraViewModel(ApplicationProvider.getApplicationContext())

    private val wide = PhysicalLens(
        logicalCameraId = "0", lensType = LensType.WIDE, facing = LensFacing.BACK,
        focalLengthMm35Eq = 24f, nominalZoomRatio = 1f, fallbackPriority = 0, labelKey = "wide",
    )
    private val tele = PhysicalLens(
        logicalCameraId = "2", lensType = LensType.TELEPHOTO, facing = LensFacing.BACK,
        focalLengthMm35Eq = 48f, nominalZoomRatio = 2f, fallbackPriority = 2, labelKey = "tele",
    )
    private val front = PhysicalLens(
        logicalCameraId = "3", lensType = LensType.FRONT, facing = LensFacing.FRONT,
        focalLengthMm35Eq = 25f, nominalZoomRatio = 1f, fallbackPriority = 0, labelKey = "front",
    )

    private fun vmWithLenses(): CameraViewModel {
        val viewModel = vm()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(300)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        viewModel.availableLensesMutable.value = listOf(wide, tele, front)
        viewModel.selectedLensMutable.value = wide
        return viewModel
    }

    private fun CameraViewModel.onFrontLens() {
        lensFacingMutable.value = CameraMetadata.LENS_FACING_FRONT
        selectedLensMutable.value = front
    }

    @Test
    fun backCameraOnlyModesAreExactlyPanoSphereAndSloMo() {
        assertTrue(CameraMode.PANORAMA.isBackCameraOnly())
        assertTrue(CameraMode.PHOTOSPHERE.isBackCameraOnly())
        assertTrue(CameraMode.SLOW_MO.isBackCameraOnly())
        for (mode in CameraMode.entries - CameraMode.PANORAMA - CameraMode.PHOTOSPHERE - CameraMode.SLOW_MO) {
            assertFalse(mode.isBackCameraOnly(), "mode $mode must allow the front camera")
        }
    }

    @Test
    fun enteringPanoOrSphereFromFrontForcesBackLens() {
        for (mode in listOf(CameraMode.PANORAMA, CameraMode.PHOTOSPHERE)) {
            val viewModel = vmWithLenses()
            viewModel.onFrontLens()
            viewModel.lowLightDetectedMutable.value = true

            viewModel.switchCameraMode(mode)

            assertEquals(mode, viewModel.cameraMode.value)
            assertEquals(CameraMetadata.LENS_FACING_BACK, viewModel.lensFacing.value, "facing in $mode")
            assertEquals(wide, viewModel.selectedLens.value, "selected lens in $mode")
            assertFalse(viewModel.lowLightDetected.value, "night detection must reset in $mode")
        }
    }

    @Test
    fun enteringPanoOnBackLensKeepsTheBackLens() {
        val viewModel = vmWithLenses()
        viewModel.selectedLensMutable.value = tele

        viewModel.switchCameraMode(CameraMode.PANORAMA)

        assertEquals(CameraMetadata.LENS_FACING_BACK, viewModel.lensFacing.value)
        assertEquals(tele, viewModel.selectedLens.value)
    }

    @Test
    fun enteringSloMoFromFrontStillForcesBackLens() {
        val viewModel = vmWithLenses()
        viewModel.onFrontLens()

        viewModel.switchCameraMode(CameraMode.SLOW_MO)

        assertEquals(CameraMetadata.LENS_FACING_BACK, viewModel.lensFacing.value)
        assertEquals(wide, viewModel.selectedLens.value)
    }

    @Test
    fun flipCameraIsNoOpInPanoAndSphere() {
        for (mode in listOf(CameraMode.PANORAMA, CameraMode.PHOTOSPHERE, CameraMode.SLOW_MO)) {
            val viewModel = vmWithLenses()
            viewModel.cameraModeMutable.value = mode

            viewModel.flipCamera()

            assertEquals(CameraMetadata.LENS_FACING_BACK, viewModel.lensFacing.value, "flip in $mode")
            assertEquals(wide, viewModel.selectedLens.value, "flip in $mode")
        }
    }

    @Test
    fun flipCameraStillFlipsInPhoto() {
        val viewModel = vmWithLenses()
        viewModel.cameraModeMutable.value = CameraMode.PHOTO

        viewModel.flipCamera()
        assertEquals(CameraMetadata.LENS_FACING_FRONT, viewModel.lensFacing.value)
        assertEquals(front, viewModel.selectedLens.value)

        viewModel.flipCamera()
        assertEquals(CameraMetadata.LENS_FACING_BACK, viewModel.lensFacing.value)
        assertEquals(wide, viewModel.selectedLens.value)
    }

    @Test
    fun leavingPanoDoesNotRestoreTheFrontLens() {
        val viewModel = vmWithLenses()
        viewModel.onFrontLens()

        viewModel.switchCameraMode(CameraMode.PHOTOSPHERE)
        viewModel.switchCameraMode(CameraMode.PHOTO)

        assertEquals(CameraMetadata.LENS_FACING_BACK, viewModel.lensFacing.value)
        assertEquals(wide, viewModel.selectedLens.value)
    }
}
