package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CarVoiceStateTest {
    @Test
    fun happyPathIdleListeningThinkingSpeakingIdle() {
        var state: CarVoiceState = CarVoiceState.Idle
        assertFalse(state.isBusy)

        state = reduceCarVoiceState(state, CarVoiceEvent.StartListening)
        assertEquals(CarVoiceState.Listening, state)
        assertTrue(state.isBusy)

        state = reduceCarVoiceState(state, CarVoiceEvent.SpeechCaptured("What is the weather?"))
        assertEquals(CarVoiceState.Thinking, state)
        assertTrue(state.isBusy)

        state = reduceCarVoiceState(state, CarVoiceEvent.ReplyReady("It is **72 degrees** and sunny."))
        assertEquals(CarVoiceState.Speaking, state)
        assertTrue(state.isBusy)

        state = reduceCarVoiceState(state, CarVoiceEvent.SpeechFinished)
        assertEquals(CarVoiceState.Idle, state)
        assertFalse(state.isBusy)
    }

    @Test
    fun blankTranscriptAndRecognitionFailureLandInError() {
        val blank = reduceCarVoiceState(CarVoiceState.Listening, CarVoiceEvent.SpeechCaptured("   "))
        assertIs<CarVoiceState.Error>(blank)
        assertTrue(blank.spokenPrompt.isNotBlank())

        val failed =
            reduceCarVoiceState(
                CarVoiceState.Listening,
                CarVoiceEvent.RecognitionFailed("No speech heard."),
            )
        assertEquals(CarVoiceState.Error("No speech heard."), failed)
    }

    @Test
    fun blankOrDegenerateReplyAndInferenceFailureLandInError() {
        val emptyReply = reduceCarVoiceState(CarVoiceState.Thinking, CarVoiceEvent.ReplyReady("   "))
        assertIs<CarVoiceState.Error>(emptyReply)

        val a2uiOnly =
            reduceCarVoiceState(
                CarVoiceState.Thinking,
                CarVoiceEvent.ReplyReady("```a2ui\n{\"components\":[]}\n```"),
            )
        assertIs<CarVoiceState.Error>(a2uiOnly)

        val degenerate =
            reduceCarVoiceState(
                CarVoiceState.Thinking,
                CarVoiceEvent.ReplyReady("<unused1><unused2><unused3><unused4>"),
            )
        assertIs<CarVoiceState.Error>(degenerate)

        val failed =
            reduceCarVoiceState(
                CarVoiceState.Thinking,
                CarVoiceEvent.InferenceFailed("Please confirm that on your phone."),
            )
        assertEquals(CarVoiceState.Error("Please confirm that on your phone."), failed)
    }

    @Test
    fun speechFailureAndFinishTransitions() {
        val speechFailed =
            reduceCarVoiceState(
                CarVoiceState.Speaking,
                CarVoiceEvent.SpeechFailed("Couldn't speak."),
            )
        assertEquals(CarVoiceState.Error("Couldn't speak."), speechFailed)
        assertEquals(CarVoiceState.Idle, reduceCarVoiceState(speechFailed, CarVoiceEvent.SpeechFinished))
    }

    @Test
    fun stopCancelsEveryActiveOrErrorState() {
        assertEquals(CarVoiceState.Idle, reduceCarVoiceState(CarVoiceState.Listening, CarVoiceEvent.Stop))
        assertEquals(CarVoiceState.Idle, reduceCarVoiceState(CarVoiceState.Thinking, CarVoiceEvent.Stop))
        assertEquals(CarVoiceState.Idle, reduceCarVoiceState(CarVoiceState.Speaking, CarVoiceEvent.Stop))
        assertEquals(CarVoiceState.Idle, reduceCarVoiceState(CarVoiceState.Error("oops"), CarVoiceEvent.Stop))
        assertSame(CarVoiceState.Idle, reduceCarVoiceState(CarVoiceState.Idle, CarVoiceEvent.Stop))
        assertSame(
            CarVoiceState.PermissionRequired,
            reduceCarVoiceState(CarVoiceState.PermissionRequired, CarVoiceEvent.Stop),
        )
        assertSame(
            CarVoiceState.ModelNotReady,
            reduceCarVoiceState(CarVoiceState.ModelNotReady, CarVoiceEvent.Stop),
        )
    }

    @Test
    fun permissionAndModelStatesRecoverOnStartListening() {
        val perm = reduceCarVoiceState(CarVoiceState.Idle, CarVoiceEvent.PermissionMissing)
        assertEquals(CarVoiceState.PermissionRequired, perm)
        assertEquals(CarVoiceState.Listening, reduceCarVoiceState(perm, CarVoiceEvent.StartListening))

        val model = reduceCarVoiceState(CarVoiceState.Idle, CarVoiceEvent.ModelMissing)
        assertEquals(CarVoiceState.ModelNotReady, model)
        assertEquals(CarVoiceState.Listening, reduceCarVoiceState(model, CarVoiceEvent.StartListening))
    }

    @Test
    fun staleEventsAreIgnored() {
        assertSame(CarVoiceState.Idle, reduceCarVoiceState(CarVoiceState.Idle, CarVoiceEvent.ReplyReady("hi")))
        assertSame(
            CarVoiceState.Listening,
            reduceCarVoiceState(CarVoiceState.Listening, CarVoiceEvent.ReplyReady("hi")),
        )
        assertSame(
            CarVoiceState.Thinking,
            reduceCarVoiceState(CarVoiceState.Thinking, CarVoiceEvent.RecognitionFailed("late")),
        )
        assertSame(
            CarVoiceState.Thinking,
            reduceCarVoiceState(CarVoiceState.Thinking, CarVoiceEvent.StartListening),
        )
        assertSame(
            CarVoiceState.Speaking,
            reduceCarVoiceState(CarVoiceState.Speaking, CarVoiceEvent.StartListening),
        )
        assertSame(
            CarVoiceState.Listening,
            reduceCarVoiceState(CarVoiceState.Listening, CarVoiceEvent.SpeechFinished),
        )
    }

    @Test
    fun formatForCarTtsStripsMarkdownLinksUrlsAndCitations() {
        val raw =
            """
            ## Weather Update
            It is **72°F** and _mostly sunny_ in [San Francisco](https://example.com/sf) [1][2, 3].
            See https://weather.example.org/now and www.example.com for details (`radar_v2`).
            """.trimIndent()
        val spoken = formatForCarTts(raw)
        assertFalse("**" in spoken, "markdown bold remained: $spoken")
        assertFalse("http" in spoken, "URL remained: $spoken")
        assertFalse("www." in spoken, "www URL remained: $spoken")
        assertFalse("[1]" in spoken, "citation remained: $spoken")
        assertFalse("`" in spoken, "backtick remained: $spoken")
        assertFalse("#" in spoken, "heading hash remained: $spoken")
        assertTrue("San Francisco" in spoken, "link label lost: $spoken")
        assertTrue("radar_v2" in spoken, "inline identifier lost: $spoken")
        assertTrue("mostly sunny" in spoken, "italic phrase lost: $spoken")
    }

    @Test
    fun formatForCarTtsStripsA2uiThoughtsAndCodeFences() {
        val raw =
            """
            <|thought>internal chain of thought<thought|>
            Your timer is set for 5 minutes.
            ```kotlin
            val timer = 5
            ```
            ```a2ui
            {"components":[{"id":"c1","type":"Text","text":"5 min"}]}
            ```
            """.trimIndent()
        assertEquals("Your timer is set for 5 minutes.", formatForCarTts(raw))
    }

    @Test
    fun formatForCarTtsConvertsListsAndTablesToNaturalSpeech() {
        val raw =
            """
            - First stop is Oakland
            - Second stop is Berkeley
            1. Turn left on Main Street
            | Item | Count |
            | --- | --- |
            | Apples | 3 |
            """.trimIndent()
        val spoken = formatForCarTts(raw)
        assertFalse("-" in spoken, "bullet marker remained: $spoken")
        assertFalse("|" in spoken, "table pipe remained: $spoken")
        assertTrue("First stop is Oakland." in spoken, "expected pause after bullet: $spoken")
        assertTrue("Turn left on Main Street." in spoken, "expected numbered item text: $spoken")
        assertTrue("Apples, 3" in spoken, "expected table row speech: $spoken")
    }

    @Test
    fun formatForCarTtsHandlesBlankDegenerateAndLongReplies() {
        assertEquals("", formatForCarTts("   \n\t  "))
        assertEquals("", formatForCarTts("```a2ui\n{\"components\":[]}\n```"))
        assertEquals("", formatForCarTts("```json\n{\"a\":1}\n```"))
        assertEquals("", formatForCarTts("<unused1><unused2><unused3><unused4>"))

        val longReply = List(20) { i -> "Sentence number ${i + 1} gives helpful traffic guidance." }.joinToString(" ")
        val trimmed = formatForCarTts(longReply)
        assertTrue(trimmed.length <= 600, "expected <= 600 chars, got ${trimmed.length}")
        assertTrue(trimmed.endsWith("."), "expected sentence ending: $trimmed")
    }

    @Test
    fun carVoiceSystemHintRequestsConcisePlainSpeech() {
        assertTrue(CAR_VOICE_SYSTEM_HINT.isNotBlank())
        assertTrue("plain speech" in CAR_VOICE_SYSTEM_HINT.lowercase())
        assertTrue("a2ui" in CAR_VOICE_SYSTEM_HINT.lowercase())
    }
}
