package com.vayunmathur.camera

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.camera.intents.CameraLaunchIntent
import com.vayunmathur.camera.intents.CameraLaunchRequest
import com.vayunmathur.camera.ui.CameraScreen
import com.vayunmathur.camera.ui.SettingsPage
import com.vayunmathur.camera.ui.WearMainActivity
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.FormFactor
import com.vayunmathur.camera.platform.triggerShutter
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.AppPermissionsSpec
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.PermissionRequirement
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavKey
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.library.xr.ui.SpatialAppHost
import kotlinx.serialization.Serializable

/**
 * Sole launcher entry of the single merged Camera APK, hosting the camera
 * and settings screens on a phone. On a watch (the
 * `android.hardware.type.watch` system feature, see [FormFactor]) it hands
 * off to [WearMainActivity] and finishes before any phone state (the
 * [CameraViewModel], the phone side of the wear sync, the permission gate)
 * is touched; the watch experience is a remote viewfinder and never opens
 * a local camera.
 */
class MainActivity : MaActivity() {
    private val viewModel: CameraViewModel by viewModels()
    private var captureForResult: Boolean = false
    private var videoCaptureForResult: Boolean = false
    private var secureMode: Boolean = false
    private var launchRejected: Boolean = false

    /** True on a watch, where this activity only forwards to [WearMainActivity]. */
    private var routedToWear = false

    /** Unique foreground token so overlapping activity lifecycles never clobber `phoneOpen`. */
    private val wearForegroundToken = Any()

    /** True between onStart and onStop; cancels deferred wear startup if stopped pre-first-frame. */
    private var wearForegroundActive = false

    /** True while the initial post-first-frame wear sync start has not yet run. */
    private var wearSyncStartPending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            startActivity(Intent(this, WearMainActivity::class.java))
            finish()
        }
    }

    override fun applyEdgeToEdge() {
        // Force a black three-button navigation bar even in light mode (the
        // camera UI is always dark), instead of the default light/transparent
        // scrim a bare enableEdgeToEdge() gives in light mode.
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK)
        )
    }

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        // Validate exported launch intents through intents/CameraLaunchIntent before
        // touching capture state or EXTRA_OUTPUT URIs.
        when (val launch = CameraLaunchIntent.parse(intent, packageName)) {
            is CameraLaunchRequest.InvalidOutputUri -> {
                launchRejected = true
                setResult(RESULT_CANCELED)
                AppMessages.show(getString(R.string.a11y_invalid_capture_output))
                finish()
                return
            }
            is CameraLaunchRequest.ImageCapture -> {
                captureForResult = true
                setResult(RESULT_CANCELED)
                viewModel.enableCaptureForResult(launch.outputUri)
            }
            is CameraLaunchRequest.VideoCapture -> {
                videoCaptureForResult = true
                setResult(RESULT_CANCELED)
                viewModel.enableVideoCaptureForResult(launch.outputUri) { savedUri ->
                    runOnUiThread { finishWithVideoCaptureResult(savedUri) }
                }
            }
            CameraLaunchRequest.SecureCamera -> {
                secureMode = true
            }
            CameraLaunchRequest.Normal -> Unit
        }
        // Wear OS companion (live viewfinder + remote controls over the
        // Watch conduit client): lifecycle-bound to foreground visibility —
        // backgrounding or locking the phone drops phoneOpen so the watch
        // returns to "Open in phone".
        val wearSync = com.vayunmathur.camera.platform.WearCameraSync.get(this)
        wearSync.viewModel = viewModel
        // The viewfinder is the first frame; the watch companion link is
        // not. Start it once the first frame is drawn, unless stopped first.
        wearSyncStartPending = true
        deferAfterFirstFrame {
            wearSyncStartPending = false
            if (!wearForegroundActive || isDestroyed || isFinishing) return@deferAfterFirstFrame
            wearSync.start()
            wearSync.onActivityStarted(wearForegroundToken)
        }
    }

    override fun onStart() {
        super.onStart()
        if (routedToWear) return
        wearForegroundActive = true
        if (!wearSyncStartPending) {
            val wearSync = com.vayunmathur.camera.platform.WearCameraSync.get(this)
            wearSync.viewModel = viewModel
            wearSync.start()
            wearSync.onActivityStarted(wearForegroundToken)
        }
    }

    override fun onStop() {
        wearForegroundActive = false
        if (!routedToWear) {
            com.vayunmathur.camera.platform.WearCameraSync.get(this)
                .onActivityStopped(wearForegroundToken)
        }
        super.onStop()
    }

    override fun onDestroy() {
        wearForegroundActive = false
        wearSyncStartPending = false
        if (!routedToWear) {
            viewModel.onVideoCaptureResult = null
            val wearSync = com.vayunmathur.camera.platform.WearCameraSync.get(this)
            wearSync.onActivityStopped(wearForegroundToken)
            wearSync.clearViewModel(viewModel)
        }
        super.onDestroy()
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear || launchRejected) return
        // XR: spatial panel on headsets, direct render everywhere else.
        // The gate hosts MainNavigation, so wrapping the gate puts the
        // permission wall and the navigation it guards in the same panel;
        // on XR no camera device exists, so past the gate the viewfinder
        // shows its existing bind-failed error/retry state (no fake camera).
        SpatialAppHost {
            AppPermissionsGate(
                spec = AppPermissionsSpec(
                    title = getString(R.string.grant_camera_permission),
                    requirements = listOf(
                        PermissionRequirement.Runtime(
                            arrayOf(
                                Manifest.permission.CAMERA,
                                Manifest.permission.RECORD_AUDIO
                            )
                        )
                    )
                )
            ) {
                val backStack = rememberNavBackStack<Route>(Route.Camera)
                // Land on settings when opened from the system App Info page.
                backStack.OpenSettingsIfRequested(Route.Settings)
                MainNavigation(backStack) {
                    // Camera is the list pane and Settings its detail pane: on
                    // medium+ widths the settings form sits beside the live
                    // viewfinder (changes are visible as they are made) instead
                    // of taking over the screen, while phones keep the current
                    // single-pane push. The viewfinder itself stays full-bleed
                    // inside its pane — it is immersive, never split internally.
                    entry<Route.Camera>(metadata = ListPage() + FullscreenPage()) {
                        CameraScreen(
                            backStack,
                            viewModel,
                            onCaptureResult = if (captureForResult) ::finishWithCaptureResult else null,
                            videoCaptureForResult = videoCaptureForResult,
                            secureMode = secureMode,
                        )
                    }
                    entry<Route.Settings>(metadata = ListDetailPage()) {
                        SettingsPage(backStack, viewModel)
                    }
                }
            }
        }
    }

    /**
     * Returns the IMAGE_CAPTURE result to the caller. When [thumbnail] is null the full-res JPEG
     * was already written to the caller's EXTRA_OUTPUT Uri; otherwise it is returned under "data".
     */
    private fun finishWithCaptureResult(thumbnail: Bitmap?) {
        val data = thumbnail?.let { Intent().putExtra("data", it) }
        setResult(RESULT_OK, data)
        finish()
    }

    private fun finishWithVideoCaptureResult(savedUri: Uri?) {
        if (savedUri == null || isDestroyed || isFinishing) return
        val data = Intent().setData(savedUri)
        setResult(RESULT_OK, data)
        finish()
    }

    // Volume keys act as a hardware shutter: routed to the same capture action as the on-screen
    // button (the CameraScreen collects shutterEvents and picks the right action for the mode).
    // Desktop keyboards cannot send volume keys, so Esc/space-preview also triggers the shutter
    // without disturbing phones (phones rarely carry a hardware keyboard; onKeyDown still wins).
    // Gated on the camera route being foreground so keys pressed in Settings don't take a
    // photo behind your back (and volume keeps adjusting volume there).
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return if (isShutterKey(keyCode) && viewModel.foregroundRoute == "camera") {
            viewModel.triggerShutter()
            true
        } else {
            super.onKeyDown(keyCode, event)
        }
    }

    // Consume the matching key-up so the system volume UI doesn't appear (camera route only).
    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        return if (isVolumeKey(keyCode) && viewModel.foregroundRoute == "camera") {
            true
        } else {
            super.onKeyUp(keyCode, event)
        }
    }

    private fun isVolumeKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN

    private fun isShutterKey(keyCode: Int): Boolean =
        isVolumeKey(keyCode) ||
            keyCode == KeyEvent.KEYCODE_SPACE ||
            keyCode == KeyEvent.KEYCODE_ESCAPE
}
