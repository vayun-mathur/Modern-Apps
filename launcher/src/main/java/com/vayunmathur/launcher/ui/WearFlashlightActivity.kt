package com.vayunmathur.launcher.ui

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.launcher.domain.WEAR_FLASHLIGHT_TIMEOUT_MS
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Our own flashlight, in this APK. The wear drawer hardcoded cell launches
 * it by explicit component intent (`cmp=com.vayunmathur.launcher/.ui.WearFlashlightActivity`),
 * replacing the stock drawer's Google flashlight component in OUR drawer only
 * (the system QS flashlight cell inside sysui is not replaceable).
 * Uses the camera torch only when the watch exposes FEATURE_CAMERA_FLASH;
 * otherwise (Pixel Watch) the max-brightness screen is the torch.
 */
class WearFlashlightActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val attrs = window.attributes
        attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
        window.attributes = attrs
        lifecycleScope.launch {
            delay(WEAR_FLASHLIGHT_TIMEOUT_MS)
            finish()
        }
        setContent {
            MaterialTheme {
                WearFlashlightScreen()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        setCameraTorchIfAvailable(true)
    }

    override fun onStop() {
        setCameraTorchIfAvailable(false)
        super.onStop()
    }

    override fun onDestroy() {
        setCameraTorchIfAvailable(false)
        super.onDestroy()
    }

    private fun setCameraTorchIfAvailable(on: Boolean) {
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_FLASH)) return
        runCatching {
            val cameraManager = getSystemService(CameraManager::class.java) ?: return
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            cameraManager.setTorchMode(cameraId, on)
        }
    }
}
