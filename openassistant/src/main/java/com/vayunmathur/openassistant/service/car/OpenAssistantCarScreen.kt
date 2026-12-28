package com.vayunmathur.openassistant.service.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.domain.CarVoiceState

/**
 * Driving-safe, voice-only Android Auto screen for OpenAssistant.
 *
 * Strictly displays ONLY minimal voice state (`Tap to speak`, `Listening…`,
 * `Thinking…`, `Speaking…`, `Microphone permission needed`, `Model not
 * downloaded`, `Couldn't complete request`) and a single primary hands-free
 * action (`Speak`, `Stop`, or `Allow microphone`). Transcripts, chat histories,
 * prompt lists, and answer text are never rendered on the car display.
 */
class OpenAssistantCarScreen(
    carContext: CarContext,
    private val controller: CarVoiceController,
    private val onRequestMicPermission: () -> Unit,
) : Screen(carContext) {
    private val observer: () -> Unit = { invalidate() }

    init {
        controller.observe(observer)
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    controller.autoStartIfReady()
                }

                override fun onDestroy(owner: LifecycleOwner) {
                    controller.unobserve(observer)
                }
            },
        )
    }

    override fun onGetTemplate(): Template {
        val voiceState = controller.state
        val builder = MessageTemplate.Builder(statusTextFor(voiceState))
        val title = carContext.getString(R.string.app_name)
        if (carContext.carAppApiLevel >= HEADER_API) {
            builder.setHeader(
                Header
                    .Builder()
                    .setTitle(title)
                    .setStartHeaderAction(Action.APP_ICON)
                    .build(),
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setTitle(title).setHeaderAction(Action.APP_ICON)
        }

        if (voiceState is CarVoiceState.Thinking) {
            builder.setLoading(true)
        } else {
            val iconRes =
                if (voiceState is CarVoiceState.Speaking) {
                    R.drawable.ic_car_volume_up
                } else {
                    R.drawable.ic_car_mic
                }
            builder.setIcon(carIcon(iconRes))
        }

        builder.addAction(primaryActionFor(voiceState))
        return builder.build()
    }

    private fun statusTextFor(voiceState: CarVoiceState): String =
        when (voiceState) {
            CarVoiceState.Idle -> carContext.getString(R.string.car_voice_tap_to_speak)
            CarVoiceState.Listening -> carContext.getString(R.string.car_voice_listening)
            CarVoiceState.Thinking -> carContext.getString(R.string.car_voice_thinking)
            CarVoiceState.Speaking -> carContext.getString(R.string.car_voice_speaking)
            CarVoiceState.PermissionRequired -> carContext.getString(R.string.car_voice_permission_needed)
            CarVoiceState.ModelNotReady -> carContext.getString(R.string.car_voice_model_not_ready)
            is CarVoiceState.Error -> carContext.getString(R.string.car_voice_error)
        }

    private fun primaryActionFor(voiceState: CarVoiceState): Action {
        val builder =
            when {
                voiceState.isBusy ->
                    Action
                        .Builder()
                        .setTitle(carContext.getString(R.string.car_voice_action_stop))
                        .setIcon(carIcon(R.drawable.ic_car_stop))
                        .setOnClickListener { controller.stop() }
                voiceState is CarVoiceState.PermissionRequired ->
                    Action
                        .Builder()
                        .setTitle(carContext.getString(R.string.car_voice_action_allow_mic))
                        .setIcon(carIcon(R.drawable.ic_car_mic))
                        .setOnClickListener { onRequestMicPermission() }
                else ->
                    Action
                        .Builder()
                        .setTitle(carContext.getString(R.string.car_voice_action_speak))
                        .setIcon(carIcon(R.drawable.ic_car_mic))
                        .setOnClickListener { controller.startListening() }
            }
        if (carContext.carAppApiLevel >= PRIMARY_ACTION_API) {
            builder.setFlags(Action.FLAG_PRIMARY)
        }
        return builder.build()
    }

    private fun carIcon(resId: Int): CarIcon = CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()

    private companion object {
        /** Car-app API level that added `Action.FLAG_PRIMARY`. */
        const val PRIMARY_ACTION_API = 4

        /** Car-app API level that added `MessageTemplate.Builder.setHeader`. */
        const val HEADER_API = 7
    }
}
