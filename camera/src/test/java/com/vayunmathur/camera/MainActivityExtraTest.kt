package com.vayunmathur.camera

import android.content.Intent
import android.os.Looper
import android.provider.MediaStore
import android.view.KeyEvent
import com.vayunmathur.camera.platform.WearCameraSync
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** MainActivity: capture-for-result intent, shutter key gating, result hand-back, and wear foreground lifecycle. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class MainActivityExtraTest {

    @Test fun shutterKeysOnlyFireOnCameraRoute() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        // Default route is not the camera foreground route in a fresh VM, so
        // volume/space fall through to the system handling.
        assertFalse(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, null))
        assertFalse(activity.onKeyUp(KeyEvent.KEYCODE_VOLUME_DOWN, null))
        controller.destroy()
    }

    @Test fun captureForResultIntentDefaultsToCanceled() {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent).create()
        val activity = controller.get()
        // Default result is CANCELED until a capture actually returns one.
        val shadow = shadowOf(activity)
        assertTrue(shadow.resultCode == android.app.Activity.RESULT_CANCELED)
        // finishWithCaptureResult with no thumbnail: OK result, finishes.
        val m = MainActivity::class.java.getDeclaredMethod(
            "finishWithCaptureResult", android.graphics.Bitmap::class.java,
        ).apply { isAccessible = true }
        m.invoke(activity, null)
        assertTrue(activity.isFinishing)
        assertTrue(shadow.resultCode == android.app.Activity.RESULT_OK)
        controller.destroy()
    }

    @Test fun phoneOpenTracksOnStartAndOnStopAndClearsViewModelOnDestroy() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        val activity = controller.get()
        val sync = WearCameraSync.get(activity)
        // Trigger first-frame draw so deferred startup runs.
        activity.window.decorView.viewTreeObserver.dispatchOnDraw()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(sync.phoneOpen, "phoneOpen must be true after start + first frame")
        assertNotNull(sync.viewModel, "viewModel must be attached while activity lives")

        // Backgrounding (onStop) must drop phoneOpen immediately.
        controller.pause().stop()
        assertFalse(sync.phoneOpen, "phoneOpen must be false once MainActivity stops")

        // Returning to foreground (onStart) must restore phoneOpen.
        controller.start().resume()
        assertTrue(sync.phoneOpen, "phoneOpen must return to true on restart")

        // Destroying must clear phoneOpen and detach viewModel.
        controller.pause().stop().destroy()
        assertFalse(sync.phoneOpen)
        assertNull(sync.viewModel, "onDestroy must clear viewModel reference")
    }

    @Test fun stoppingBeforeFirstFrameCancelsDeferredWearStartup() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create().start()
        val activity = controller.get()
        val sync = WearCameraSync.get(activity)
        // Stop before first frame ever draws.
        controller.stop()
        activity.window.decorView.viewTreeObserver.dispatchOnDraw()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(sync.phoneOpen, "deferred startup must not mark phoneOpen after onStop")
        controller.destroy()
    }

    @Test fun overlappingForegroundTokensKeepPhoneOpenUntilLastStops() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val sync = WearCameraSync.get(controller.get())
        val tokenA = Any()
        val tokenB = Any()
        sync.setPhoneOpen(false)
        sync.onActivityStarted(tokenA)
        assertTrue(sync.phoneOpen)
        sync.onActivityStarted(tokenB)
        sync.onActivityStopped(tokenA)
        assertTrue(sync.phoneOpen, "second foreground activity must keep phoneOpen true")
        sync.onActivityStopped(tokenB)
        assertFalse(sync.phoneOpen, "stopping final foreground activity must drop phoneOpen")
        controller.destroy()
    }
}
