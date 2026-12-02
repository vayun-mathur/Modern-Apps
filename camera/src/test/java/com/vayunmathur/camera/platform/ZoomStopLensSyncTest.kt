package com.vayunmathur.camera.platform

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
 * Zoom-stop lens sync: with the lens pills gone, a committed zoom landing
 * on a lens's nominal ratio must commit that lens (selection, startup
 * persistence, night-detection reset) through the zoom path alone; a
 * ratio between stops leaves the selection alone, and the panorama /
 * photosphere 1x lock is unaffected.
 */
@RunWith(RobolectricTestRunner::class)
class ZoomStopLensSyncTest {

    private fun vm() = CameraViewModel(ApplicationProvider.getApplicationContext())

    private val wide = PhysicalLens(
        logicalCameraId = "0", lensType = LensType.WIDE, facing = LensFacing.BACK,
        focalLengthMm35Eq = 24f, nominalZoomRatio = 1f, fallbackPriority = 0, labelKey = "wide",
    )
    private val tele = PhysicalLens(
        logicalCameraId = "2", lensType = LensType.TELEPHOTO, facing = LensFacing.BACK,
        focalLengthMm35Eq = 48f, nominalZoomRatio = 2f, fallbackPriority = 2, labelKey = "tele",
    )
    private val ultraWide = PhysicalLens(
        logicalCameraId = "1", lensType = LensType.ULTRA_WIDE, facing = LensFacing.BACK,
        focalLengthMm35Eq = 13f, nominalZoomRatio = 0.5f, fallbackPriority = 1, labelKey = "ultrawide",
    )

    private fun vmWithLenses(): CameraViewModel {
        val viewModel = vm()
        // Let the background startup lens enumeration settle first: it
        // writes availableLenses/selectedLens when it lands, and would
        // otherwise race (and overwrite) the fixtures below.
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(300)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        viewModel.availableLensesMutable.value = listOf(wide, tele, ultraWide)
        viewModel.selectedLensMutable.value = wide
        return viewModel
    }

    /** Waits until the async DataStore write is visible in the sync mirror. */
    private fun awaitStored(viewModel: CameraViewModel, key: String, expected: String?) {
        val deadline = System.currentTimeMillis() + 5_000
        while (viewModel.ds.getString(key) != expected) {
            assertTrue(System.currentTimeMillis() < deadline, "stored $key never became $expected")
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertEquals(expected, viewModel.ds.getString(key))
    }

    @Test
    fun zoomingToTeleStopSelectsAndPersistsTeleLens() {
        val viewModel = vmWithLenses()
        // Landing on the wide stop syncs back to the wide lens first.
        viewModel.selectedLensMutable.value = ultraWide
        viewModel.setZoomRatio(1f)
        assertEquals(wide, viewModel.selectedLens.value, "zoom to 1x must sync to wide")
        viewModel.lowLightDetectedMutable.value = true

        viewModel.setZoomRatio(2f)

        assertEquals(tele, viewModel.selectedLens.value)
        assertEquals(2f, viewModel.zoomRatio.value)
        // The selectLens side effects: startup persistence + night reset.
        awaitStored(viewModel, LAST_LENS_ID_KEY, "2")
        awaitStored(viewModel, LAST_LENS_FACING_KEY, "BACK")
        assertFalse(viewModel.lowLightDetected.value, "night detection must reset on lens commit")
    }

    @Test
    fun zoomingBetweenStopsLeavesSelectionAlone() {
        val viewModel = vmWithLenses()
        viewModel.lowLightDetectedMutable.value = true

        viewModel.setZoomRatio(1.5f)

        assertEquals(wide, viewModel.selectedLens.value)
        assertEquals(1.5f, viewModel.zoomRatio.value)
        assertTrue(viewModel.lowLightDetected.value, "no lens commit, so no night reset")
    }

    @Test
    fun panoramaLockIgnoresZoomAndDoesNotSyncLens() {
        val viewModel = vmWithLenses()
        viewModel.selectedLensMutable.value = tele
        viewModel.cameraModeMutable.value = CameraMode.PANORAMA
        viewModel.zoomRatioMutable.value = 2.5f

        // 1f is the wide stop, but the lock path must not sync to it, and
        // the stored (non-locked-mode) zoom must survive untouched.
        viewModel.setZoomRatio(1f)
        viewModel.setZoomRatio(2f)

        assertEquals(tele, viewModel.selectedLens.value)
        assertEquals(2.5f, viewModel.zoomRatio.value)
    }

    @Test
    fun liveZoomToAStopDoesNotSyncLensUntilCommitted() {
        val viewModel = vmWithLenses()
        viewModel.lowLightDetectedMutable.value = true

        // A scrub/pinch move landing exactly on the tele stop is live
        // only: the ratio applies, but the lens must not commit mid-
        // gesture (that commit rebinds the session and fights the scrub).
        viewModel.setZoomRatioLive(2f)
        assertEquals(2f, viewModel.zoomRatio.value)
        assertEquals(wide, viewModel.selectedLens.value, "live zoom must not sync the lens")
        assertTrue(viewModel.lowLightDetected.value, "live zoom must not reset night detection")

        // Committing the same ratio runs the sync exactly as before.
        viewModel.setZoomRatio(2f)
        assertEquals(tele, viewModel.selectedLens.value)
        assertFalse(viewModel.lowLightDetected.value, "commit must reset night detection")
        awaitStored(viewModel, LAST_LENS_ID_KEY, "2")
    }

    @Test
    fun selectLensStillAppliesZoomWithoutRecursing() {
        val viewModel = vmWithLenses()

        viewModel.selectLens(tele)

        assertEquals(tele, viewModel.selectedLens.value)
        assertEquals(2f, viewModel.zoomRatio.value)
        awaitStored(viewModel, LAST_LENS_ID_KEY, "2")
    }
}
