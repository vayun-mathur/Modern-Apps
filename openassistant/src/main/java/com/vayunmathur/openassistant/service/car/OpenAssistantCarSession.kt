package com.vayunmathur.openassistant.service.car

import android.Manifest
import android.content.Intent
import androidx.car.app.Screen
import androidx.car.app.Session
import com.vayunmathur.library.log.Log

/**
 * Car App Library [Session] for OpenAssistant's voice-only Android Auto surface.
 *
 * Owns one [CarVoiceController] bound to the session lifecycle so speech
 * recognition, active inference, text-to-speech, and audio focus are torn down
 * cleanly when the car session ends.
 */
class OpenAssistantCarSession : Session() {
    private lateinit var controller: CarVoiceController

    override fun onCreateScreen(intent: Intent): Screen {
        controller = CarVoiceController(carContext)
        lifecycle.addObserver(controller)
        return OpenAssistantCarScreen(
            carContext = carContext,
            controller = controller,
            onRequestMicPermission = ::requestMicPermission,
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (::controller.isInitialized && !controller.state.isBusy) {
            controller.startListening()
        }
    }

    private fun requestMicPermission() {
        runCatching {
            carContext.requestPermissions(listOf(Manifest.permission.RECORD_AUDIO)) { approved, rejected ->
                if (Manifest.permission.RECORD_AUDIO in approved) {
                    controller.onPermissionGranted()
                } else if (rejected.isNotEmpty()) {
                    controller.onPermissionDenied()
                }
            }
        }.onFailure { Log.error(TAG, "requestPermissions failed for RECORD_AUDIO", it) }
    }

    private companion object {
        const val TAG = "OpenAssistantCarSession"
    }
}
