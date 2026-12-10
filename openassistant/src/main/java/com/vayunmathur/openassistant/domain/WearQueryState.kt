package com.vayunmathur.openassistant.domain

/**
 * Pure state machine for the watch OpenAssistant conversation: audio in,
 * spoken answer out, and no other interaction modality. The watch UI,
 * the speech recognizer, the conduit bridge and the text-to-speech
 * engine only translate their callbacks into [WearQueryEvent]s and
 * render the resulting [WearQueryState]; every transition lives here so
 * the whole flow is unit-testable without a watch, a microphone or a
 * phone.
 *
 * Happy path: Idle -> Listening -> Thinking -> Speaking -> Idle.
 * Every failure lands in [WearQueryState.Failed] with the answer (when
 * one already arrived) kept visible as a caption: a deaf user still
 * reads what a hearing user would have heard, and no failure is ever
 * rendered as success.
 */
sealed interface WearQueryState {
    /** Resting: one mic tap starts a query. */
    data object Idle : WearQueryState

    /** Recognizer is live; [partial] is the streaming transcript so far. */
    data class Listening(
        val partial: String = "",
    ) : WearQueryState

    /** Final transcript [query] was sent to the phone; awaiting its answer. */
    data class Thinking(
        val query: String,
    ) : WearQueryState

    /** Answer arrived and is being spoken; [answer] captions it on screen. */
    data class Speaking(
        val query: String,
        val answer: String,
    ) : WearQueryState

    /**
     * Terminal failure for this query. [answer] keeps an already-arrived
     * answer readable when speech output itself failed; null otherwise.
     */
    data class Failed(
        val message: String,
        val answer: String? = null,
    ) : WearQueryState
}

/** Everything that can happen to a watch query. */
sealed interface WearQueryEvent {
    /** Mic button tapped (from Idle or Failed: starts a fresh query). */
    data object MicTapped : WearQueryEvent

    /** Streaming partial transcript from the recognizer. */
    data class PartialReceived(
        val text: String,
    ) : WearQueryEvent

    /** Final transcript from the recognizer. */
    data class FinalReceived(
        val text: String,
    ) : WearQueryEvent

    /** Recognizer reported no usable speech (silence, noise, busy, absent service). */
    data class RecognitionFailed(
        val message: String,
    ) : WearQueryEvent

    /** The query could not be delivered to the phone (conduit down / Watch app absent). */
    data class SendFailed(
        val message: String,
    ) : WearQueryEvent

    /** The phone's answer text arrived. */
    data class AnswerReceived(
        val text: String,
    ) : WearQueryEvent

    /** The phone reported a failure (engine error, timeout, empty reply). */
    data class AnswerFailed(
        val message: String,
    ) : WearQueryEvent

    /** Speech output finished (or was stopped by tapping during Speaking). */
    data object SpeechFinished : WearQueryEvent

    /** Speech output could not start or died mid-utterance. */
    data class SpeechFailed(
        val message: String,
    ) : WearQueryEvent

    /** Microphone permission was denied before capture could begin. */
    data class PermissionDenied(
        val message: String,
    ) : WearQueryEvent

    /** Leave a terminal or interrupted state back to rest (e.g. screen re-entry). */
    data object Reset : WearQueryEvent
}

/**
 * The one transition function. Unmatched events are no-ops (the same
 * state instance is returned), so late callbacks from a torn-down
 * recognizer or a stale conduit answer can never resurrect a finished
 * query or corrupt a newer one.
 */
fun reduceWearQuery(
    state: WearQueryState,
    event: WearQueryEvent,
): WearQueryState =
    when (state) {
        WearQueryState.Idle ->
            when (event) {
                WearQueryEvent.MicTapped -> WearQueryState.Listening()
                is WearQueryEvent.PermissionDenied -> WearQueryState.Failed(event.message)
                else -> state
            }
        is WearQueryState.Listening ->
            when (event) {
                is WearQueryEvent.PartialReceived -> WearQueryState.Listening(event.text)
                is WearQueryEvent.FinalReceived ->
                    if (event.text.isBlank()) {
                        WearQueryState.Failed("No speech recognized. Tap the mic and try again.")
                    } else {
                        WearQueryState.Thinking(event.text)
                    }
                is WearQueryEvent.RecognitionFailed -> WearQueryState.Failed(event.message)
                is WearQueryEvent.PermissionDenied -> WearQueryState.Failed(event.message)
                WearQueryEvent.Reset -> WearQueryState.Idle
                WearQueryEvent.MicTapped -> state // already listening; a second tap never restarts capture
                else -> state
            }
        is WearQueryState.Thinking ->
            when (event) {
                is WearQueryEvent.AnswerReceived ->
                    if (event.text.isBlank()) {
                        WearQueryState.Failed("The assistant returned an empty reply. Please try again.")
                    } else {
                        WearQueryState.Speaking(state.query, event.text)
                    }
                is WearQueryEvent.AnswerFailed -> WearQueryState.Failed(event.message)
                is WearQueryEvent.SendFailed -> WearQueryState.Failed(event.message)
                else -> state
            }
        is WearQueryState.Speaking ->
            when (event) {
                WearQueryEvent.SpeechFinished -> WearQueryState.Idle
                is WearQueryEvent.SpeechFailed -> WearQueryState.Failed(event.message, answer = state.answer)
                WearQueryEvent.Reset -> WearQueryState.Idle
                else -> state
            }
        is WearQueryState.Failed ->
            when (event) {
                WearQueryEvent.MicTapped -> WearQueryState.Listening()
                is WearQueryEvent.PermissionDenied -> WearQueryState.Failed(event.message)
                WearQueryEvent.Reset -> WearQueryState.Idle
                else -> state
            }
    }
