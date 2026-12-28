package com.vayunmathur.openassistant.service.car

import android.content.Context
import android.content.ContextWrapper
import androidx.car.app.CarContext
import androidx.car.app.model.Action
import androidx.car.app.model.MessageTemplate
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.domain.CarVoiceEvent
import com.vayunmathur.openassistant.domain.CarVoiceState
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class OpenAssistantCarScreenTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun carContext(apiLevel: Int = 7): CarContext {
        val owner =
            object : LifecycleOwner {
                val registry = LifecycleRegistry(this)
                override val lifecycle: Lifecycle get() = registry
            }
        owner.registry.currentState = Lifecycle.State.CREATED
        val create = CarContext::class.java.getDeclaredMethod("create", Lifecycle::class.java)
        create.isAccessible = true
        val c = create.invoke(null, owner.lifecycle) as CarContext
        val attach = ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        attach.isAccessible = true
        attach.invoke(c, ctx)
        val field = CarContext::class.java.getDeclaredField("mCarAppApiLevel")
        field.isAccessible = true
        field.setInt(c, apiLevel)
        return c
    }

    @Test
    fun serviceCreatesSessionAndHostValidator() {
        val service = OpenAssistantCarAppService()
        assertNotNull(service.createHostValidator())
        assertIs<OpenAssistantCarSession>(service.onCreateSession())
    }

    private fun actionTitle(template: MessageTemplate): String =
        template.actions
            .single()
            .title
            .toString()

    @Test
    fun templatesRenderMinimalStatesWithZeroTranscriptOrAnswerText() {
        val cc = carContext()
        val controller = CarVoiceController(ctx)
        val screen = OpenAssistantCarScreen(cc, controller) {}

        val idle = assertIs<MessageTemplate>(screen.onGetTemplate())
        assertEquals(ctx.getString(R.string.car_voice_tap_to_speak), idle.message.toString())
        assertEquals(ctx.getString(R.string.car_voice_action_speak), actionTitle(idle))
        assertFalse(idle.isLoading)
        assertNotNull(idle.icon)
        assertTrue(idle.actions.single().flags and Action.FLAG_PRIMARY != 0)

        controller.dispatch(CarVoiceEvent.StartListening)
        val listening = assertIs<MessageTemplate>(screen.onGetTemplate())
        assertEquals(ctx.getString(R.string.car_voice_listening), listening.message.toString())
        assertEquals(ctx.getString(R.string.car_voice_action_stop), actionTitle(listening))
        assertFalse(listening.isLoading)
        assertNotNull(listening.icon)

        controller.dispatch(CarVoiceEvent.SpeechCaptured("Private spoken question"))
        val thinking = assertIs<MessageTemplate>(screen.onGetTemplate())
        assertEquals(ctx.getString(R.string.car_voice_thinking), thinking.message.toString())
        assertEquals(ctx.getString(R.string.car_voice_action_stop), actionTitle(thinking))
        assertTrue(thinking.isLoading)
        assertNull(thinking.icon)
        assertFalse("Private spoken question" in thinking.message.toString())

        controller.dispatch(CarVoiceEvent.ReplyReady("Private spoken answer text"))
        val speaking = assertIs<MessageTemplate>(screen.onGetTemplate())
        assertEquals(ctx.getString(R.string.car_voice_speaking), speaking.message.toString())
        assertEquals(ctx.getString(R.string.car_voice_action_stop), actionTitle(speaking))
        assertFalse(speaking.isLoading)
        assertNotNull(speaking.icon)
        assertFalse("Private spoken answer" in speaking.message.toString())

        val secretCue = "Internal spoken error cue that must never appear visually"
        controller.dispatch(CarVoiceEvent.SpeechFailed(secretCue))
        val error = assertIs<MessageTemplate>(screen.onGetTemplate())
        assertEquals(ctx.getString(R.string.car_voice_error), error.message.toString())
        assertEquals(ctx.getString(R.string.car_voice_action_speak), actionTitle(error))
        assertFalse(secretCue in error.message.toString())

        controller.dispatch(CarVoiceEvent.PermissionMissing)
        val perm = assertIs<MessageTemplate>(screen.onGetTemplate())
        assertEquals(ctx.getString(R.string.car_voice_permission_needed), perm.message.toString())
        assertEquals(ctx.getString(R.string.car_voice_action_allow_mic), actionTitle(perm))

        controller.dispatch(CarVoiceEvent.ModelMissing)
        val model = assertIs<MessageTemplate>(screen.onGetTemplate())
        assertEquals(ctx.getString(R.string.car_voice_model_not_ready), model.message.toString())
        assertEquals(ctx.getString(R.string.car_voice_action_speak), actionTitle(model))
    }

    @Test
    fun legacyApiLevelOneTemplateOmitsPrimaryFlag() {
        val cc = carContext(apiLevel = 1)
        val controller = CarVoiceController(ctx)
        val screen = OpenAssistantCarScreen(cc, controller) {}
        val template = assertIs<MessageTemplate>(screen.onGetTemplate())
        assertEquals(0, template.actions.single().flags and Action.FLAG_PRIMARY)
    }

    @Test
    fun controllerAutoStartChecksPermissionAndModelReadiness() {
        val noPermController = CarVoiceController(ctx)
        noPermController.permissionCheck = { false }
        noPermController.autoStartIfReady()
        assertEquals(CarVoiceState.PermissionRequired, noPermController.state)

        val noModelController = CarVoiceController(ctx)
        noModelController.permissionCheck = { true }
        noModelController.modelReadyCheck = { false }
        noModelController.autoStartIfReady()
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        // Wait briefly for Dispatchers.IO model check coroutine to settle.
        runBlocking { kotlinx.coroutines.delay(50) }
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(CarVoiceState.ModelNotReady, noModelController.state)
    }

    @Test
    fun controllerRoutesSpeechThroughInferenceRunnerAndStopsCleanly() {
        val controller = CarVoiceController(ctx)
        var capturedQuery: String? = null
        controller.inferenceRunner = { query ->
            capturedQuery = query
            CarInferenceOutcome.Reply("**Sunny** and 75 degrees.")
        }
        controller.dispatch(CarVoiceEvent.StartListening)
        controller.handleSpeechResult("How is the weather?")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("How is the weather?", capturedQuery)
        assertEquals(CarVoiceState.Speaking, controller.state)

        controller.stop()
        assertEquals(CarVoiceState.Idle, controller.state)
    }
}
