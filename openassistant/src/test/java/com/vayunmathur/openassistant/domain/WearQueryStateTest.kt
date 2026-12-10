package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class WearQueryStateTest {
    @Test
    fun happyPathIdleListeningThinkingSpeakingIdle() {
        var state: WearQueryState = WearQueryState.Idle
        state = reduceWearQuery(state, WearQueryEvent.MicTapped)
        assertEquals(WearQueryState.Listening(), state)
        state = reduceWearQuery(state, WearQueryEvent.PartialReceived("what is"))
        assertEquals(WearQueryState.Listening("what is"), state)
        state = reduceWearQuery(state, WearQueryEvent.FinalReceived("what is the time"))
        assertEquals(WearQueryState.Thinking("what is the time"), state)
        state = reduceWearQuery(state, WearQueryEvent.AnswerReceived("It is noon."))
        assertEquals(WearQueryState.Speaking("what is the time", "It is noon."), state)
        state = reduceWearQuery(state, WearQueryEvent.SpeechFinished)
        assertEquals(WearQueryState.Idle, state)
    }

    @Test
    fun blankFinalTranscriptFailsHonestly() {
        val state = reduceWearQuery(WearQueryState.Listening("…"), WearQueryEvent.FinalReceived("  "))
        assertEquals(
            WearQueryState.Failed("No speech recognized. Tap the mic and try again."),
            state,
        )
    }

    @Test
    fun recognitionFailureFromListening() {
        val state =
            reduceWearQuery(
                WearQueryState.Listening(),
                WearQueryEvent.RecognitionFailed("Speech recognition is unavailable on this watch."),
            )
        assertEquals(
            WearQueryState.Failed("Speech recognition is unavailable on this watch."),
            state,
        )
    }

    @Test
    fun sendFailureFromThinking() {
        val state =
            reduceWearQuery(
                WearQueryState.Thinking("hello"),
                WearQueryEvent.SendFailed("Phone not reachable."),
            )
        assertEquals(WearQueryState.Failed("Phone not reachable."), state)
    }

    @Test
    fun answerFailureAndBlankAnswerFromThinking() {
        assertEquals(
            WearQueryState.Failed("Inference timed out."),
            reduceWearQuery(WearQueryState.Thinking("hi"), WearQueryEvent.AnswerFailed("Inference timed out.")),
        )
        assertEquals(
            WearQueryState.Failed("The assistant returned an empty reply. Please try again."),
            reduceWearQuery(WearQueryState.Thinking("hi"), WearQueryEvent.AnswerReceived(" ")),
        )
    }

    @Test
    fun speechFailureKeepsAnswerReadable() {
        val state =
            reduceWearQuery(
                WearQueryState.Speaking("q", "The answer."),
                WearQueryEvent.SpeechFailed("Text-to-speech is unavailable on this watch."),
            )
        assertEquals(
            WearQueryState.Failed("Text-to-speech is unavailable on this watch.", answer = "The answer."),
            state,
        )
    }

    @Test
    fun failedRetriesWithMicTapAndResets() {
        val failed = WearQueryState.Failed("boom")
        assertEquals(WearQueryState.Listening(), reduceWearQuery(failed, WearQueryEvent.MicTapped))
        assertEquals(WearQueryState.Idle, reduceWearQuery(failed, WearQueryEvent.Reset))
    }

    @Test
    fun staleEventsAreNoOps() {
        // A late recognizer error must not kill a query already thinking.
        val thinking = WearQueryState.Thinking("hi")
        assertSame(thinking, reduceWearQuery(thinking, WearQueryEvent.RecognitionFailed("late")))
        // A stale partial must not resurrect a finished conversation.
        assertSame(WearQueryState.Idle, reduceWearQuery(WearQueryState.Idle, WearQueryEvent.PartialReceived("x")))
        // A second mic tap while listening never restarts capture.
        val listening = WearQueryState.Listening("partial")
        assertSame(listening, reduceWearQuery(listening, WearQueryEvent.MicTapped))
        // Speaking ignores a duplicate answer.
        val speaking = WearQueryState.Speaking("q", "a")
        assertSame(speaking, reduceWearQuery(speaking, WearQueryEvent.AnswerReceived("other")))
    }

    @Test
    fun permissionDeniedSurfacesFailureFromIdleAndFailed() {
        val denied = WearQueryEvent.PermissionDenied("Microphone permission is needed to ask by voice.")
        assertEquals(
            WearQueryState.Failed("Microphone permission is needed to ask by voice."),
            reduceWearQuery(WearQueryState.Idle, denied),
        )
        assertEquals(
            WearQueryState.Failed("Microphone permission is needed to ask by voice."),
            reduceWearQuery(WearQueryState.Failed("old error"), denied),
        )
    }

    @Test
    fun resetReturnsInterruptedListeningOrSpeakingToIdle() {
        assertEquals(WearQueryState.Idle, reduceWearQuery(WearQueryState.Listening("hi"), WearQueryEvent.Reset))
        assertEquals(WearQueryState.Idle, reduceWearQuery(WearQueryState.Speaking("q", "a"), WearQueryEvent.Reset))
    }
}
