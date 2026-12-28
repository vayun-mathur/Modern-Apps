package com.vayunmathur.openassistant.domain

/** A tool call the model emitted, with every argument still as its raw text. */
data class ParsedToolCall(
    val name: String,
    val arguments: Map<String, String>,
)

/** Kinds of tool param type. */
enum class ToolParamType(
    val gemmaName: String,
) {
    STRING("STRING"),
    NUMBER("NUMBER"),
}

/** Immutable value describing tool param spec. */
data class ToolParamSpec(
    val name: String,
    val description: String,
    val type: ToolParamType,
    val required: Boolean = true,
)

/** Risk classification for a tool; host metadata, not model supplied. */
enum class ToolRisk {
    READ,
    WRITE_CONFIRM,

    /** Reversible write with no money moved: executes immediately, but the handler
     *  must render the resulting state back as a host card (design §2 "light"). */
    WRITE_LIGHT,

    /** Prepare-only: renders a summary card whose button deep-links the target app,
     *  which performs the irreversible step itself. Nothing irreversible executes here. */
    HANDOFF_PREP,
}

/** Immutable value describing tool spec. */
data class ToolSpec(
    val name: String,
    val description: String,
    val params: List<ToolParamSpec> = emptyList(),
    val risk: ToolRisk = ToolRisk.READ,
)

/** Coerced arguments: strings stay strings, numbers are Doubles as LiteRT passed them. */
class ToolArgs(
    private val values: Map<String, Any>,
) {
    fun string(
        name: String,
        default: String = "",
    ): String = values[name] as? String ?: default

    fun number(name: String): Double = values[name] as? Double ?: 0.0

    fun numberOrNull(name: String): Double? = values[name] as? Double
}

/** Contract for tool args result. */
sealed interface ToolArgsResult {
    /** Immutable value describing ok; carries args. */
    data class Ok(
        val args: ToolArgs,
    ) : ToolArgsResult

    /** Immutable value describing invalid; carries message. */
    data class Invalid(
        val message: String,
    ) : ToolArgsResult
}

fun coerceToolArgs(
    spec: ToolSpec,
    raw: Map<String, String>,
): ToolArgsResult {
    val values = HashMap<String, Any>()
    for (param in spec.params) {
        val value =
            raw[param.name]?.takeUnless {
                (param.type == ToolParamType.NUMBER && it.isBlank()) ||
                    (!param.required && it.trim().equals("null", ignoreCase = true))
            }
        if (value == null) {
            if (param.required) return ToolArgsResult.Invalid("Error: ${spec.name} needs ${param.name}")
            continue
        }
        values[param.name] =
            when (param.type) {
                ToolParamType.STRING -> value
                ToolParamType.NUMBER ->
                    value.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                        ?: return ToolArgsResult.Invalid("Error: ${param.name} must be a number, got '$value'")
            }
    }
    return ToolArgsResult.Ok(ToolArgs(values))
}

const val TOOL_CALL_OPEN = "<|tool_call>"
const val TOOL_CALL_CLOSE = "<tool_call|>"
private const val CALL_PREFIX = "call:"
private const val QUOTE = "<|\"|>"

private val MARKUP_BLOCKS =
    listOf(
        TOOL_CALL_OPEN to TOOL_CALL_CLOSE,
        "<|tool_response>" to "<tool_response|>",
        "<|tool>" to "<tool|>",
        "<|thought>" to "<thought|>",
    )
private val PARTIAL_CANDIDATES =
    MARKUP_BLOCKS.flatMap { listOf(it.first, it.second) } +
        listOf("<|turn>", "<turn|>", QUOTE)
private val LONGEST_MARKER = PARTIAL_CANDIDATES.maxOf { it.length }

/** Whether [reply] holds a tool call whose closing marker has arrived. */
fun hasCompleteToolCall(reply: String): Boolean {
    val open = reply.indexOf(TOOL_CALL_OPEN)
    return open >= 0 && reply.indexOf(TOOL_CALL_CLOSE, open) >= 0
}

private fun toolCallBody(reply: String): String? {
    val open = reply.indexOf(TOOL_CALL_OPEN)
    if (open < 0) return null
    val close = reply.indexOf(TOOL_CALL_CLOSE, open)
    if (close < 0) return null
    return reply.substring(open + TOOL_CALL_OPEN.length, close)
}

/** Best-effort tool name of a malformed call, for addressing the error response. */
fun toolCallNameGuess(reply: String): String =
    toolCallBody(reply)
        ?.trim()
        ?.removePrefix(CALL_PREFIX)
        ?.substringBefore('{')
        ?.trim()
        ?.takeIf { it.isNotEmpty() } ?: "unknown"

/**
 * [text] with tool markup removed, for display.
 *
 * Complete blocks are cut out; an unclosed block drops everything after its opener. With
 * [streaming], a trailing fragment that could still grow into a marker (`<|too`) is hidden too.
 */
fun stripToolMarkup(
    text: String,
    streaming: Boolean = true,
): String {
    val out = StringBuilder()
    var at = 0
    while (at < text.length) {
        val next =
            MARKUP_BLOCKS
                .map { (open, close) -> Triple(text.indexOf(open, at), open, close) }
                .filter { it.first >= 0 }
                .minByOrNull { it.first }
        if (next == null) {
            out.append(text, at, text.length)
            break
        }
        val (open, opener, closer) = next
        out.append(text, at, open)
        val close = text.indexOf(closer, open + opener.length)
        if (close < 0) {
            at = text.length
            break
        }
        at = close + closer.length
    }
    if (streaming) trimPartialMarker(out)
    return out.toString()
}

private fun trimPartialMarker(out: StringBuilder) {
    val lt = out.lastIndexOf("<")
    if (lt < 0 || out.length - lt >= LONGEST_MARKER) return
    val tail = out.substring(lt)
    if (PARTIAL_CANDIDATES.any { it.startsWith(tail) }) out.setLength(lt)
}

private const val UNUSED_TOKEN_PREFIX = "<unused"

/**
 * True when [text] looks like degenerate Gemma 4 `<unusedN>` placeholder output (for example when
 * collapsed/tied logits sample from vocabulary IDs 0..63, 51 of which are `<unused0>`..`<unused50>`).
 * Implemented without regex so Android's ICU regex compiler is never touched.
 */
fun containsDegenerateUnusedTokens(text: String): Boolean {
    var count = 0
    var nonUnusedChars = 0
    var i = 0
    while (i < text.length) {
        val end = matchUnusedTokenEnd(text, i)
        if (end > i) {
            count++
            if (count >= 2) return true
            i = end
        } else {
            if (!text[i].isWhitespace()) nonUnusedChars++
            i++
        }
    }
    return count >= 1 && nonUnusedChars == 0
}

private fun matchUnusedTokenEnd(
    text: String,
    start: Int,
): Int {
    if (!text.startsWith(UNUSED_TOKEN_PREFIX, start)) return start
    var j = start + UNUSED_TOKEN_PREFIX.length
    val digitsStart = j
    while (j < text.length && text[j] in '0'..'9') j++
    return if (j > digitsStart && j < text.length && text[j] == '>') j + 1 else start
}
