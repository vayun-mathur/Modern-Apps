package com.vayunmathur.camera

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vayunmathur.camera.intents.CameraLaunchIntent
import com.vayunmathur.camera.intents.CameraLaunchRequest
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.FormFactor
import com.vayunmathur.camera.platform.WearCameraSync
import com.vayunmathur.camera.platform.triggerShutter
import com.vayunmathur.camera.ui.CameraScreen
import com.vayunmathur.camera.ui.SettingsPage
import com.vayunmathur.camera.ui.WearMainActivity
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.AppPermissionsSpec
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.PermissionRequirement
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberNavBackStack

/**
 * Sole launcher entry of the single merged Camera APK, hosting the camera
 * and settings screens on a phone. On a watch (`FEATURE_WATCH`, see
 * [FormFactor]) it hands off to [WearMainActivity] and finishes before any
 * phone state is touched.
 */
class MainActivity : MaActivity() {
    private val viewModel: CameraViewModel by viewModels()
    private var captureForResult: Boolean by mutableStateOf(false)
    private var videoCaptureForResult: Boolean by mutableStateOf(false)
    private var secureMode: Boolean by mutableStateOf(false)
    private var launchRejected: Boolean by mutableStateOf(false)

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
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
    }

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        if (!applyLaunchIntent(intent)) return
        val wearSync = WearCameraSync.get(this)
        wearSync.viewModel = viewModel
        wearSyncStartPending = true
        deferAfterFirstFrame {
            wearSyncStartPending = false
            if (!wearForegroundActive || isDestroyed || isFinishing) return@deferAfterFirstFrame
            wearSync.start()
            wearSync.onActivityStarted(wearForegroundToken)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (routedToWear) return
        setIntent(intent)
        applyLaunchIntent(intent)
    }

    /**
     * Parses and applies a cold or warm launch [launchIntent] through
     * [CameraLaunchIntent]. Returns false when the launch was rejected and
     * this activity is finishing.
     */
    private fun applyLaunchIntent(launchIntent: Intent?): Boolean {
        captureForResult = false
        videoCaptureForResult = false
        secureMode = false
        launchRejected = false
        return when (val launch = CameraLaunchIntent.parse(launchIntent, packageName)) {
            is CameraLaunchRequest.InvalidOutputUri -> {
                launchRejected = true
                viewModel.resetLaunchCaptureState()
                setResult(RESULT_CANCELED)
                AppMessages.show(getString(R.string.a11y_invalid_capture_output))
                finish()
                false
            }
            is CameraLaunchRequest.ImageCapture -> {
                captureForResult = true
                setResult(RESULT_CANCELED)
                viewModel.enableCaptureForResult(launch.outputUri)
                true
            }
            is CameraLaunchRequest.VideoCapture -> {
                videoCaptureForResult = true
                setResult(RESULT_CANCELED)
                viewModel.enableVideoCaptureForResult(
                    outputUri = launch.outputUri,
                    durationLimitSec = launch.durationLimitSec,
                ) { savedUri ->
                    runOnUiThread { finishWithVideoCaptureResult(savedUri) }
                }
                true
            }
            CameraLaunchRequest.SecureCamera -> {
                secureMode = true
                viewModel.resetLaunchCaptureState()
                true
            }
            CameraLaunchRequest.Normal -> {
                viewModel.resetLaunchCaptureState()
                true
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (routedToWear) return
        wearForegroundActive = true
        if (!wearSyncStartPending) {
            val wearSync = WearCameraSync.get(this)
            wearSync.viewModel = viewModel
            wearSync.start()
            wearSync.onActivityStarted(wearForegroundToken)
        }
    }

    override fun onStop() {
        wearForegroundActive = false
        if (!routedToWear) {
            WearCameraSync.get(this).onActivityStopped(wearForegroundToken)
        }
        super.onStop()
    }

    override fun onDestroy() {
        wearForegroundActive = false
        wearSyncStartPending = false
        if (!routedToWear) {
            viewModel.onVideoCaptureResult = null
            val wearSync = WearCameraSync.get(this)
            wearSync.onActivityStopped(wearForegroundToken)
            wearSync.clearViewModel(viewModel)
        }
        super.onDestroy()
    }

    @Composable
    override fun Content() {
        if (routedToWear || launchRejected) return
        AppPermissionsGate(
            spec =
                AppPermissionsSpec(
                    title = getString(R.string.grant_camera_permission),
                    requirements =
                        listOf(
                            PermissionRequirement.Runtime(
                                arrayOf(
                                    Manifest.permission.CAMERA,
                                    Manifest.permission.RECORD_AUDIO,
                                ),
                            ),
                        ),
                ),
        ) {
            val backStack = rememberNavBackStack<Route>(Route.Camera)
            backStack.OpenSettingsIfRequested(Route.Settings)
            MainNavigation(backStack) {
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

    /**
     * Returns the IMAGE_CAPTURE result to the caller. When [thumbnail] is null the full-res JPEG
     * was already written to the caller's EXTRA_OUTPUT Uri; otherwise it is returned under "data".
     */
    private fun finishWithCaptureResult(thumbnail: Bitmap?) {
        val data = thumbnail?.let { Intent().putExtra("data", it) }
        setResult(RESULT_OK, data)
        finish()
    }

    /**
     * Returns the VIDEO_CAPTURE result to the caller with read permission on
     * [savedUri] (whether written into the caller's `EXTRA_OUTPUT` URI or a
     * newly inserted MediaStore video URI).
     */
    private fun finishWithVideoCaptureResult(savedUri: Uri?) {
        if (savedUri == null || isDestroyed || isFinishing) return
        val data =
            Intent().apply {
                setData(savedUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri(null, savedUri)
            }
        setResult(RESULT_OK, data)
        finish()
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent?,
    ): Boolean =
        if (isShutterKey(keyCode) && viewModel.foregroundRoute == "camera") {
            viewModel.triggerShutter()
            true
        } else {
            super.onKeyDown(keyCode, event)
        }

    override fun onKeyUp(
        keyCode: Int,
        event: KeyEvent?,
    ): Boolean =
        if (isVolumeKey(keyCode) && viewModel.foregroundRoute == "camera") {
            true
        } else {
            super.onKeyUp(keyCode, event)
        }

    private fun isVolumeKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN

    private fun isShutterKey(keyCode: Int): Boolean =
        isVolumeKey(keyCode) ||
            keyCode == KeyEvent.KEYCODE_SPACE ||
            keyCode == KeyEvent.KEYCODE_ESCAPE
}
