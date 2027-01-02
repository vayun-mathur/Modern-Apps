package com.vayunmathur.camera.ui

import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.camera.Route
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.domain.LensType
import com.vayunmathur.camera.domain.PhysicalLens
import com.vayunmathur.camera.platform.CameraMode
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.camera2.Camera2ErrorKind
import com.vayunmathur.camera.platform.camera2.Camera2FallbackLatch
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowCameraCharacteristics
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class Camera2PreviewSessionTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    private fun registerBackCamera(id: String = "0"): CameraManager {
        val manager = app.getSystemService(CameraManager::class.java)
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        Shadows.shadowOf(chars).set(CameraCharacteristics.LENS_FACING, CameraMetadata.LENS_FACING_BACK)
        Shadows.shadowOf(manager).addCamera(id, chars)
        return manager
    }

    @Test
    fun buildSessionForProfileReturnsNullAfterCloseOrExecutorShutdown() {
        val manager = registerBackCamera()
        val snapshot = assertNotNull(CharacteristicsFacade.tryFromCameraManager(manager, "0")).snapshot

        val closedHolder = Camera2PreviewSession(app, LensFacing.BACK)
        closedHolder.close()
        assertNull(closedHolder.buildSessionForProfile(snapshot, manager))

        val shutdownHolder = Camera2PreviewSession(app, LensFacing.BACK)
        try {
            shutdownHolder.executor.shutdown()
            assertNull(shutdownHolder.buildSessionForProfile(snapshot, manager))
        } finally {
            shutdownHolder.close()
        }
    }

    @Test
    fun buildAfterCloseOrShutdownLeavesSessionNullWithoutReportingError() =
        runBlocking {
            registerBackCamera()
            val errors = mutableListOf<String>()

            val closedHolder = Camera2PreviewSession(app, LensFacing.BACK, onError = { errors.add(it) })
            closedHolder.close()
            closedHolder.build()
            closedHolder.deliverPendingError()
            assertNull(closedHolder.session)
            assertTrue(errors.isEmpty(), "closed holder must not report init errors: $errors")

            val shutdownHolder = Camera2PreviewSession(app, LensFacing.BACK, onError = { errors.add(it) })
            try {
                shutdownHolder.executor.shutdown()
                shutdownHolder.build()
                shutdownHolder.deliverPendingError()
                assertNull(shutdownHolder.session)
                assertTrue(errors.isEmpty(), "shut-down executor must not report init errors: $errors")
            } finally {
                shutdownHolder.close()
            }
        }

    @Test
    fun rebuildNextAfterCloseOrExecutorShutdownReturnsNullWithoutNpeOrError() =
        runBlocking {
            registerBackCamera()
            val errors = mutableListOf<String>()

            val closedHolder = Camera2PreviewSession(app, LensFacing.BACK, onError = { errors.add(it) })
            closedHolder.build()
            assertNotNull(closedHolder.session)
            closedHolder.close()
            assertNull(closedHolder.rebuildNext())
            assertNull(closedHolder.session)
            assertTrue(errors.isEmpty(), "rebuildNext after close must not report error: $errors")

            val shutdownHolder = Camera2PreviewSession(app, LensFacing.BACK, onError = { errors.add(it) })
            try {
                shutdownHolder.build()
                assertNotNull(shutdownHolder.session)
                shutdownHolder.executor.shutdown()
                assertNull(shutdownHolder.rebuildNext())
                assertTrue(errors.isEmpty(), "rebuildNext after shutdown must not report error: $errors")
            } finally {
                shutdownHolder.close()
            }
            assertNull(shutdownHolder.session)
        }

    @Test
    fun buildRacingWithCloseNeverThrowsNpe() =
        runBlocking {
            registerBackCamera()
            repeat(20) {
                val holder = Camera2PreviewSession(app, LensFacing.BACK)
                val buildJob = async(Dispatchers.Default) { holder.build() }
                holder.close()
                buildJob.await()
                assertNull(holder.session)
            }
        }

    @Test
    fun rebuildNextRacingWithCloseNeverThrowsNpe() =
        runBlocking {
            registerBackCamera()
            repeat(20) {
                val holder = Camera2PreviewSession(app, LensFacing.BACK)
                holder.build()
                assertNotNull(holder.session)
                val rebuildJob = async(Dispatchers.Default) { holder.rebuildNext() }
                holder.close()
                rebuildJob.await()
                assertNull(holder.session)
            }
        }

    @Test
    fun cameraToSettingsAndBackRecoversCleanlyIncludingNightFallbackClear() {
        registerBackCamera("0")
        val viewModel = CameraViewModel(app)
        val backLens =
            PhysicalLens(
                logicalCameraId = "0",
                lensType = LensType.WIDE,
                facing = LensFacing.BACK,
                focalLengthMm35Eq = 26f,
                nominalZoomRatio = 1f,
                fallbackPriority = 0,
                labelKey = "wide",
            )
        viewModel.availableLensesMutable.value = listOf(backLens)
        viewModel.selectedLensMutable.value = backLens
        // Simulate low light where Camera2NightPreview previously failed and latched fallback:
        // returning from Settings composes Camera2Preview on frame 1 while CameraScreenEffects
        // clears camera2NightFallbackBindKey, immediately disposing Camera2Preview mid-build.
        viewModel.lowLightDetectedMutable.value = true
        viewModel.camera2NightFallbackBindKeyMutable.value =
            Camera2FallbackLatch.bindKey("0", CameraMode.PHOTO)

        val backStack = NavBackStack<Route>(arrayOf(Route.Camera))
        rule.setContent {
            MainNavigation(backStack) {
                entry<Route.Camera>(metadata = ListPage() + FullscreenPage()) {
                    CameraScreen(backStack, viewModel)
                }
                entry<Route.Settings>(metadata = ListDetailPage()) {
                    SettingsPage(backStack, viewModel)
                }
            }
        }
        rule.waitForIdle()
        assertEquals("camera", viewModel.foregroundRoute)

        // Open Settings and wait for Route.Camera to leave composition.
        rule.runOnUiThread { backStack.add(Route.Settings) }
        rule.waitForIdle()
        assertEquals("settings", viewModel.foregroundRoute)

        // Re-latch night fallback before popping so exiting Settings reproduces the exact
        // Frame-1 Camera2Preview compose -> Frame-2 dispose-mid-build transition.
        viewModel.camera2NightFallbackBindKeyMutable.value =
            Camera2FallbackLatch.bindKey("0", CameraMode.PHOTO)

        // Exit Settings back to Camera: must never crash with NPE on closed executor looper.
        rule.runOnUiThread { backStack.pop() }
        rule.waitForIdle()
        assertEquals("camera", viewModel.foregroundRoute)
        assertEquals(listOf<Route>(Route.Camera), backStack.backStack)
    }

    @Test
    fun rawRingConfigIsGatedOnNightModeOnly() =
        runBlocking {
            registerBackCamera()
            val normalHolder = Camera2PreviewSession(app, LensFacing.BACK)
            try {
                normalHolder.build()
                val normalSession = assertNotNull(normalHolder.session)
                assertFalse(
                    normalSession.rawRingConfig.enabled,
                    "RAW ring must not be enabled during normal Photo/Video/Portrait preview",
                )
            } finally {
                normalHolder.close()
            }

            val nightHolder = Camera2PreviewSession(app, LensFacing.BACK, rawRingEnabled = true)
            try {
                nightHolder.build()
                val nightSession = assertNotNull(nightHolder.session)
                assertTrue(
                    nightSession.rawRingConfig.enabled,
                    "RAW ring should be enabled at profile 0 when Night RAW burst capture is active",
                )
                val degraded = assertNotNull(nightHolder.rebuildNext())
                assertFalse(
                    degraded.rawRingConfig.enabled,
                    "RAW ring should be shed on profile 1 degrade",
                )
            } finally {
                nightHolder.close()
            }
        }

    @Test
    fun repeatedTransientErrorsDoNotIncrementProfileIndexOrLatchErrorGate() =
        runBlocking {
            registerBackCamera()
            val errors = mutableListOf<String>()
            var rebuildRequests = 0
            val holder = Camera2PreviewSession(app, LensFacing.BACK, onError = { errors.add(it) })
            holder.rebuildHandler = { rebuildRequests++ }
            try {
                holder.build()
                assertNotNull(holder.session)
                assertEquals(0, holder.profileIndex)

                // Repeated policy/external errors (ERROR_CAMERA_DISABLED, CAMERA_IN_USE,
                // MAX_CAMERAS_IN_USE, SecurityException, onDisconnected) must never step down
                // profileIndex or latch errorGate.
                repeat(10) {
                    holder.handleSessionError("camera open error 3", Camera2ErrorKind.TRANSIENT)
                    holder.handleSessionError("camera open error 1", Camera2ErrorKind.TRANSIENT)
                    holder.handleSessionError("camera disconnected", Camera2ErrorKind.TRANSIENT)
                }
                assertEquals(0, holder.profileIndex)
                assertEquals(0, rebuildRequests)
                assertTrue(errors.isEmpty(), "transient errors must not latch onError: $errors")
                assertFalse(holder.hasReportedFatalError)

                // Pipeline errors still trigger degrade and step down profileIndex.
                holder.handleSessionError("repeating preview stalled (1 frames in 1800ms)", Camera2ErrorKind.PIPELINE)
                assertEquals(1, rebuildRequests)
                assertNotNull(holder.rebuildNext())
                assertEquals(1, holder.profileIndex)

                // Further transient errors even after a prior degrade must still not degrade or latch.
                repeat(5) {
                    holder.handleSessionError("camera open error 3", Camera2ErrorKind.TRANSIENT)
                }
                assertEquals(1, holder.profileIndex)
                assertEquals(1, rebuildRequests)
                assertFalse(holder.hasReportedFatalError)

                // Clean resume after policy access is restored resets profileIndex back to 0.
                assertNotNull(holder.onCleanResume())
                assertEquals(0, holder.profileIndex)
                assertFalse(holder.hasReportedFatalError)
            } finally {
                holder.close()
            }
        }
}
