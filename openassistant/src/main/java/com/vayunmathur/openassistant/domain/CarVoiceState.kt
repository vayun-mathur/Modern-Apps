package com.vayunmathur.openassistant.domain

/**
 * Compact spoken-mode instruction prepended to car voice turns so the model
 * answers concisely in plain speech suitable for hands-free TTS while driving.
 *
 * Kept out of the base system header so the baked `gemma4_prefix.kv` KV cache
 * stays valid and hits on car turns too.
 */
const val CAR_VOICE_SYSTEM_HINT: String =
    "[Car voice mode: the driver is hands-free in Android Auto and cannot read the screen. " +
        "Reply in 1 to 3 concise, natural spoken sentences of plain speech only. " +
        "No markdown, no lists, no tables, no links or URLs, no bracket citations, and no a2ui blocks.]"

/**
 * Pure voice-only state machine for the Android Auto OpenAssistant screen.
 *
 * The car display renders ONLY these minimal driving-safe voice states and a
 * single hands-free action (`Speak` / `Stop` / `Allow microphone`) — never
 * transcripts, chat history, prompt lists, or answer text.
 */
sealed interface CarVoiceState {
    /** Resting state: ready to start a hands-free voice turn. */
    data object Idle : CarVoiceState

    /** Microphone is actively capturing speech. */
    data object Listening : CarVoiceState

    /** Spoken request is running through the on-device assistant engine. */
    data object Thinking : CarVoiceState

    /** Spoken reply is currently playing via text-to-speech. */
    data object Speaking : CarVoiceState

    /** `RECORD_AUDIO` permission has not been granted yet. */
    data object PermissionRequired : CarVoiceState

    /** On-device Gemma model files are missing or incomplete. */
    data object ModelNotReady : CarVoiceState

    /**
     * Recoverable voice-turn failure; [spokenPrompt] is spoken aloud via TTS
     * and never rendered as body text on the car display.
     */
    data class Error(
        val spokenPrompt: String,
    ) : CarVoiceState

    /** True while a turn is actively capturing, inferring, or speaking. */
    val isBusy: Boolean
        get() = this is Listening || this is Thinking || this is Speaking
}

/** Input events driving [reduceCarVoiceState]. */
sealed interface CarVoiceEvent {
    /** Begin capturing speech from the microphone. */
    data object StartListening : CarVoiceEvent

    /** Microphone permission is missing. */
    data object PermissionMissing : CarVoiceEvent

    /** On-device model is not downloaded yet. */
    data object ModelMissing : CarVoiceEvent

    /** Speech recognizer delivered a final transcript (blank fails cleanly). */
    data class SpeechCaptured(
        val transcript: String,
    ) : CarVoiceEvent

    /** Speech recognizer failed or heard no usable speech. */
    data class RecognitionFailed(
        val spokenPrompt: String,
    ) : CarVoiceEvent

    /** Engine returned a raw reply; formatted for TTS before speaking. */
    data class ReplyReady(
        val rawReply: String,
    ) : CarVoiceEvent

    /** Engine timed out, failed, or requested phone-side confirmation. */
    data class InferenceFailed(
        val spokenPrompt: String,
    ) : CarVoiceEvent

    /** Text-to-speech finished speaking the current reply or error cue. */
    data object SpeechFinished : CarVoiceEvent

    /** Text-to-speech could not start or failed mid-utterance. */
    data class SpeechFailed(
        val spokenPrompt: String,
    ) : CarVoiceEvent

    /** Cancel any active listening, inference, or speech and return to idle. */
    data object Stop : CarVoiceEvent
}

private const val DEFAULT_NO_SPEECH_PROMPT = "I didn't hear anything. Tap Speak to try again."
private const val DEFAULT_EMPTY_REPLY_PROMPT = "I couldn't come up with an answer. Please try again."
private const val DEFAULT_FAILED_PROMPT = "Sorry, something went wrong. Please try again."
private const val MAX_SPOKEN_CHARS = 600
private const val MIN_SENTENCE_CUT_CHARS = 120

/**
 * Pure reducer for [CarVoiceState]. Unmatched or stale events are no-ops so
 * late recognizer, inference, or TTS callbacks never corrupt a newer turn.
 */
fun reduceCarVoiceState(
    state: CarVoiceState,
    event: CarVoiceEvent,
): CarVoiceState =
    when (event) {
        CarVoiceEvent.PermissionMissing -> CarVoiceState.PermissionRequired
        CarVoiceEvent.ModelMissing -> CarVoiceState.ModelNotReady
        CarVoiceEvent.Stop ->
            if (state.isBusy || state is CarVoiceState.Error) CarVoiceState.Idle else state
        CarVoiceEvent.StartListening ->
            if (state.isBusy) state else CarVoiceState.Listening
        is CarVoiceEvent.SpeechCaptured ->
            if (state is CarVoiceState.Listening) {
                if (event.transcript.isBlank()) {
                    CarVoiceState.Error(DEFAULT_NO_SPEECH_PROMPT)
                } else {
                    CarVoiceState.Thinking
                }
            } else {
                state
            }
        is CarVoiceEvent.RecognitionFailed ->
            if (state is CarVoiceState.Listening) {
                CarVoiceState.Error(event.spokenPrompt.ifBlank { DEFAULT_NO_SPEECH_PROMPT })
            } else {
                state
            }
        is CarVoiceEvent.ReplyReady ->
            if (state is CarVoiceState.Thinking) {
                if (formatForCarTts(event.rawReply).isBlank()) {
                    CarVoiceState.Error(DEFAULT_EMPTY_REPLY_PROMPT)
                } else {
                    CarVoiceState.Speaking
                }
            } else {
                state
            }
        is CarVoiceEvent.InferenceFailed ->
            if (state is CarVoiceState.Thinking) {
                CarVoiceState.Error(event.spokenPrompt.ifBlank { DEFAULT_FAILED_PROMPT })
            } else {
                state
            }
        CarVoiceEvent.SpeechFinished ->
            if (state is CarVoiceState.Speaking || state is CarVoiceState.Error) {
                CarVoiceState.Idle
            } else {
                state
            }
        is CarVoiceEvent.SpeechFailed ->
            if (state is CarVoiceState.Speaking) {
                CarVoiceState.Error(event.spokenPrompt.ifBlank { DEFAULT_FAILED_PROMPT })
            } else {
                state
            }
    }

private val THOUGHT_BLOCK_REGEX = Regex("""<\|thought>.*?<thought\|>""", RegexOption.DOT_MATCHES_ALL)
private val UNUSED_TOKEN_REGEX = Regex("""<unused\d+>""")
private val FENCED_CODE_REGEX = Regex("""```[^\n]*\n?.*?```""", RegexOption.DOT_MATCHES_ALL)
private val TRAILING_FENCE_REGEX = Regex("""```.*$""", RegexOption.DOT_MATCHES_ALL)
private val INLINE_CODE_REGEX = Regex("""`([^`]+)`""")
private val MD_IMAGE_REGEX = Regex("""!\[([^\]]*)\]\([^)]*\)""")
private val DOUBLE_BRACKET_LINK_REGEX = Regex("""\[\[([^\]]+)\]\]\s?\([^)]*\)""")
private val MD_LINK_REGEX = Regex("""\[([^\]]+)\]\([^)]*\)""")
private val RAW_URL_REGEX = Regex("""\b(?:https?://|www\.)\S+""", RegexOption.IGNORE_CASE)
private val CITATION_REGEX = Regex("""\[\s*\d+(?:\s*[-,]\s*\d+)*\s*\]""")
private val EMPTY_PARENS_REGEX = Regex("""\(\s*\)|\[\s*\]""")
private val TABLE_SEP_REGEX = Regex("""^\s*\|?[\s:|-]+\|[\s:|-]*$""")
private val HR_LINE_REGEX = Regex("""^\s*[-*_]{3,}\s*$""")
private val HEADING_PREFIX_REGEX = Regex("""^\s*#{1,6}\s+""")
private val QUOTE_PREFIX_REGEX = Regex("""^\s*>\s?""")
private val BULLET_PREFIX_REGEX = Regex("""^\s*(?:[-*+•]|\d+[.)])\s+""")
private val BOLD_ITALIC_REGEX = Regex("""\*\*\*([^*]+)\*\*\*""")
private val BOLD_STAR_REGEX = Regex("""\*\*([^*]+)\*\*""")
private val BOLD_UNDER_REGEX = Regex("""__([^_]+)__""")
private val ITALIC_STAR_REGEX = Regex("""\*([^*]+)\*""")
private val ITALIC_UNDER_REGEX = Regex("""(?<!\w)_([^_]+)_(?!\w)""")
private val STRIKE_REGEX = Regex("""~~([^~]+)~~""")
private val STRAY_MARKDOWN_REGEX = Regex("""[*`#]+""")
private val MULTI_SPACE_REGEX = Regex("""\s+""")
private val SPACE_BEFORE_PUNCT_REGEX = Regex("""\s+([,.;:!?])""")
private val DOUBLE_PUNCT_REGEX = Regex("""([,;:!?])\s*[.,;:]+""")

/**
 * Converts a raw assistant reply into clean, natural spoken text for Android
 * Auto [android.speech.tts.TextToSpeech].
 *
 * Strips thoughts, A2UI fences, code blocks, markdown formatting, links/URLs,
 * bracket citations, and bullet/table syntax, returning an empty string when
 * nothing speakable remains (or when the reply contains degenerate tokens).
 */
fun formatForCarTts(rawReply: String): String {
    if (rawReply.isBlank() || containsDegenerateUnusedTokens(rawReply)) return ""
    var cleaned = stripBlocks(rawReply)
    cleaned = stripLinksAndCitations(cleaned)
    cleaned = joinCleanedLines(cleaned)
    cleaned = stripInlineMarkdown(cleaned)
    cleaned = normalizeSpokenPunctuation(cleaned)
    return trimToSpokenBudget(cleaned)
}

private fun stripBlocks(text: String): String {
    val withoutThought = THOUGHT_BLOCK_REGEX.replace(text, " ")
    val withoutA2ui = splitA2ui(withoutThought, streaming = false).visible
    val withoutUnused = UNUSED_TOKEN_REGEX.replace(withoutA2ui, " ")
    val withoutFences = FENCED_CODE_REGEX.replace(withoutUnused, " ")
    return TRAILING_FENCE_REGEX.replace(withoutFences, " ")
}

private fun stripLinksAndCitations(text: String): String {
    var out = MD_IMAGE_REGEX.replace(text) { it.groupValues[1] }
    out = DOUBLE_BRACKET_LINK_REGEX.replace(out) { "[${it.groupValues[1]}]" }
    out = MD_LINK_REGEX.replace(out) { it.groupValues[1] }
    out = RAW_URL_REGEX.replace(out, "")
    out = CITATION_REGEX.replace(out, "")
    out = EMPTY_PARENS_REGEX.replace(out, "")
    return out
}

private fun joinCleanedLines(text: String): String {
    val parts = mutableListOf<String>()
    for (rawLine in text.lineSequence()) {
        if (TABLE_SEP_REGEX.matches(rawLine) || HR_LINE_REGEX.matches(rawLine)) continue
        var line = HEADING_PREFIX_REGEX.replace(rawLine, "")
        line = QUOTE_PREFIX_REGEX.replace(line, "")
        line = BULLET_PREFIX_REGEX.replace(line, "")
        if ('|' in line) {
            line =
                line
                    .split('|')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(", ")
        }
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        parts += trimmed
    }
    if (parts.isEmpty()) return ""
    val joined = StringBuilder()
    for ((index, part) in parts.withIndex()) {
        if (index > 0) {
            val prev = joined.lastOrNull()
            if (prev != null && prev !in ".!?:;,") {
                joined.append('.')
            }
            joined.append(' ')
        }
        joined.append(part)
    }
    return joined.toString()
}

private fun stripInlineMarkdown(text: String): String {
    var out = INLINE_CODE_REGEX.replace(text) { it.groupValues[1] }
    out = BOLD_ITALIC_REGEX.replace(out) { it.groupValues[1] }
    out = BOLD_STAR_REGEX.replace(out) { it.groupValues[1] }
    out = BOLD_UNDER_REGEX.replace(out) { it.groupValues[1] }
    out = ITALIC_STAR_REGEX.replace(out) { it.groupValues[1] }
    out = ITALIC_UNDER_REGEX.replace(out) { it.groupValues[1] }
    out = STRIKE_REGEX.replace(out) { it.groupValues[1] }
    out = STRAY_MARKDOWN_REGEX.replace(out, "")
    return out
}

private fun normalizeSpokenPunctuation(text: String): String {
    var out = MULTI_SPACE_REGEX.replace(text, " ").trim()
    out = SPACE_BEFORE_PUNCT_REGEX.replace(out) { it.groupValues[1] }
    out = DOUBLE_PUNCT_REGEX.replace(out) { it.groupValues[1] }
    out = out.trimStart(',', ';', ':', '.', ' ')
    return out.trim()
}

private fun trimToSpokenBudget(text: String): String {
    if (text.length <= MAX_SPOKEN_CHARS) return text
    val window = text.substring(0, MAX_SPOKEN_CHARS)
    val sentenceCut =
        maxOf(
            window.lastIndexOf(". "),
            window.lastIndexOf("! "),
            window.lastIndexOf("? "),
        )
    if (sentenceCut >= MIN_SENTENCE_CUT_CHARS) {
        return window.substring(0, sentenceCut + 1).trim()
    }
    val wordCut = window.lastIndexOf(' ')
    val base = if (wordCut >= MIN_SENTENCE_CUT_CHARS) window.substring(0, wordCut) else window
    return base.trimEnd(',', ';', ':', ' ') + "."
}
