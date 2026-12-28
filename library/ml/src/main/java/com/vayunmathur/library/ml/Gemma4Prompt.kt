package com.vayunmathur.library.ml

// Gemma's chat template and tool protocol, as pure functions over
// Gemma4Handle.Turn and Gemma4Handle.ToolDeclaration.
//
// Split out of Gemma4Handle's companion so the handle file stays under the
// FileLength limit. The companion keeps thin delegating wrappers, so every
// existing Gemma4Handle.render(...) / declareTools(...) /
// parseToolCall(...) / renderToolResponse(...) call site keeps working.

/**
 * A conversation as the prompt string Gemma was trained on.
 *
 * Ported from `chat_template.jinja` by rendering it and matching the output exactly,
 * rather than by reading the Jinja - the macros are dense and the quoting is unusual, and
 * a template that is nearly right degrades quality without failing. The shape is:
 *
 * ```text
 * <bos><|turn>system\n{system}{tools}<turn|>\n<|turn>user\n{text}<turn|>\n<|turn>model\n
 * ```
 *
 * The system turn is emitted only when there is a system prompt or a tool to declare,
 * matching the template's own conditional.
 */
fun renderGemma4Prompt(
    conversation: List<Gemma4Handle.Turn>,
    system: String?,
    tools: List<Gemma4Handle.ToolDeclaration> = emptyList(),
    continuation: String = "",
): String =
    buildString {
        append("<bos>")
        val declared = declareGemma4Tools(tools)
        if (!system.isNullOrBlank() || declared.isNotEmpty()) {
            append("<|turn>system\n")
            if (!system.isNullOrBlank()) append(system)
            append(declared)
            append("<turn|>\n")
        }
        for (turn in conversation) {
            append("<|turn>").append(turn.role.marker).append('\n')
            append(turn.text)
            append("<turn|>\n")
        }
        // The generation prompt: an open model turn for the model to complete.
        append("<|turn>model\n")
        // A tool call and its result belong **inside** that turn, not before it.
        //
        // Appending them as a finished model turn instead - `<|turn>model ... <turn|>` and
        // then a fresh `<|turn>model` - was a real bug and a subtle one: the model saw its
        // own turn ended and a new one beginning, which from its point of view is the start
        // of a conversation, so it opened with a greeting instead of answering. It only
        // showed on the first message, because that is the one the system prompt forces a
        // tool call on.
        append(continuation)
    }

/**
 * Tool declarations in the template's own syntax.
 *
 * Not JSON. Gemma's template writes `<|tool>declaration:name{...}<tool|>` with values
 * wrapped in the `<|"|>` marker rather than in quotation marks, so that a description
 * containing a quote cannot break the parse. Reproduced exactly, including the
 * alphabetical ordering of parameters that `dictsort` imposes - the model saw them in
 * that order during training.
 */
fun declareGemma4Tools(tools: List<Gemma4Handle.ToolDeclaration>): String =
    buildString {
        for (tool in tools) {
            append("<|tool>declaration:").append(tool.name).append('{')
            append("description:").append(quotedGemma4(tool.description))
            append(",parameters:{properties:{")
            val sorted = tool.parameters.sortedBy { it.name }
            for ((index, parameter) in sorted.withIndex()) {
                if (index > 0) append(',')
                append(parameter.name).append(":{description:")
                append(quotedGemma4(parameter.description))
                append(",type:").append(quotedGemma4(parameter.type.uppercase()))
                append('}')
            }
            append("}")
            val required = sorted.filter { it.required }
            if (required.isNotEmpty()) {
                append(",required:[")
                append(required.joinToString(",") { quotedGemma4(it.name) })
                append(']')
            }
            append(",type:").append(quotedGemma4("OBJECT"))
            append("}}<tool|>")
        }
    }

/**
 * The tool call in [reply], or null if there is not a complete one.
 *
 * The model emits `<|tool_call>call:name{arg:<|"|>value<|"|>}<tool_call|>`. Parsed rather
 * than pattern-matched loosely because a half-written call arrives during streaming and
 * must not be acted on: this returns null until the closing marker is present.
 */
fun parseGemma4ToolCall(reply: String): Gemma4Handle.ToolCall? {
    val body = toolCallBody(reply) ?: return null
    val brace = body.indexOf('{')
    val paren = body.indexOf('(')
    val useParens = paren >= 0 && (brace < 0 || paren < brace)
    val openIdx = if (useParens) paren else brace
    if (openIdx < 0) return null
    val name = body.substring(0, openIdx).trim()
    if (name.isEmpty()) return null
    val closeChar = if (useParens) ')' else '}'
    return Gemma4Handle.ToolCall(name, parseToolArguments(body, openIdx + 1, closeChar, useParens))
}

/** The raw call body between the open/close markers, or null when incomplete. */
private fun toolCallBody(reply: String): String? {
    val open = reply.indexOf(TOOL_CALL_OPEN)
    if (open < 0) return null
    val close = reply.indexOf(TOOL_CALL_CLOSE, open)
    if (close < 0) return null
    return reply.substring(open + TOOL_CALL_OPEN.length, close)
}

/**
 * Parses `key:value,...` (or `key=value,...` for parenthesized calls) pairs from [body] starting
 * at [at].
 *
 * Strings arrive as `<|"|>value<|"|>`, ASCII `"value"`, or ASCII `'value'`, while numbers and
 * booleans arrive bare (`seconds:120`), so an unquoted value runs to the next `,` or [closeChar].
 */
private fun parseToolArguments(
    body: String,
    at: Int,
    closeChar: Char = '}',
    allowEquals: Boolean = false,
): Map<String, String> {
    val arguments = LinkedHashMap<String, String>()
    var cursor = at
    var done = false
    while (!done && cursor < body.length) {
        cursor = skipArgumentSeparators(body, cursor)
        val sep = findKeyValueSeparator(body, cursor, closeChar, allowEquals)
        val parsed = if (sep < 0) null else parseToolValue(body, sep + 1, closeChar)
        if (parsed == null) {
            done = true
        } else {
            val key =
                body
                    .substring(cursor, sep)
                    .trim()
                    .trim(',', '{', '}', '(', ')')
                    .trim()
                    .trim('"', '\'')
                    .trim()
            if (key.isNotEmpty()) arguments[key] = parsed.first
            cursor = parsed.second
            while (cursor < body.length && (body[cursor] == closeChar || body[cursor].isWhitespace())) cursor++
        }
    }
    return arguments
}

private fun findKeyValueSeparator(
    body: String,
    from: Int,
    closeChar: Char,
    allowEquals: Boolean,
): Int {
    val colon = body.indexOf(':', from)
    if (!allowEquals) return colon
    val eq = body.indexOf('=', from)
    val sep =
        when {
            colon < 0 -> eq
            eq < 0 -> colon
            else -> minOf(colon, eq)
        }
    if (sep < 0) return -1
    val closeAt = body.indexOf(closeChar, from)
    return if (closeAt in 0 until sep) -1 else sep
}

/** Skips the `,` and whitespace separators between argument pairs. */
private fun skipArgumentSeparators(
    body: String,
    from: Int,
): Int {
    var cursor = from
    while (cursor < body.length && (body[cursor] == ',' || body[cursor].isWhitespace())) cursor++
    return cursor
}

/**
 * One argument value starting at or after [from]: quoted with [GEMMA4_QUOTE], quoted with
 * ASCII `"..."` or `'...'` (supporting escaped quotes and `\\`), or bare up to the next `,`/[closeChar].
 * Returns the unquoted value and the cursor just past it, or null for an unterminated quote.
 */
private fun parseToolValue(
    body: String,
    from: Int,
    closeChar: Char = '}',
): Pair<String, Int>? {
    var valueStart = from
    while (valueStart < body.length && body[valueStart].isWhitespace()) valueStart++
    return when {
        body.startsWith(GEMMA4_QUOTE, valueStart) -> parseGemma4QuotedValue(body, valueStart)
        valueStart < body.length && (body[valueStart] == '"' || body[valueStart] == '\'') ->
            parseAsciiQuotedValue(body, valueStart, body[valueStart])
        else -> {
            var valueEnd = valueStart
            while (valueEnd < body.length && body[valueEnd] != ',' && body[valueEnd] != closeChar) valueEnd++
            body.substring(valueStart, valueEnd).trim() to valueEnd
        }
    }
}

private fun parseGemma4QuotedValue(
    body: String,
    valueStart: Int,
): Pair<String, Int>? {
    val valueEnd = body.indexOf(GEMMA4_QUOTE, valueStart + GEMMA4_QUOTE.length)
    if (valueEnd < 0) return null
    return body.substring(valueStart + GEMMA4_QUOTE.length, valueEnd) to (valueEnd + GEMMA4_QUOTE.length)
}

private fun parseAsciiQuotedValue(
    body: String,
    openQuote: Int,
    quoteChar: Char,
): Pair<String, Int>? {
    val out = StringBuilder()
    var i = openQuote + 1
    while (i < body.length) {
        val ch = body[i]
        if (ch == '\\' && i + 1 < body.length) {
            val next = body[i + 1]
            when (next) {
                quoteChar -> out.append(quoteChar)
                '\\' -> out.append('\\')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                else -> {
                    out.append('\\')
                    out.append(next)
                }
            }
            i += 2
        } else if (ch == quoteChar) {
            return out.toString() to (i + 1)
        } else {
            out.append(ch)
            i++
        }
    }
    return null
}

private const val TOOL_CALL_OPEN = "<|tool_call>call:"
private const val TOOL_CALL_CLOSE = "<tool_call|>"

/** A tool's result, in the shape the model expects to read back. */
fun renderGemma4ToolResponse(
    name: String,
    value: String,
): String = "<|tool_response>response:$name{value:${quotedGemma4(value)}}<tool_response|>"

/** Gemma's value delimiter, which is a token rather than a quotation mark. */
internal const val GEMMA4_QUOTE = "<|\"|>"

internal fun quotedGemma4(value: String): String = GEMMA4_QUOTE + value + GEMMA4_QUOTE

/**
 * Tiny memo over prompt tokenisation, so measuring a prompt and then
 * generating from it does not pay the SentencePiece encode twice.
 *
 * A chat turn first calls `positionsFor` (which tokenises the whole
 * rendered prompt) and then `generate` (which tokenises the identical
 * string again). Tokenisation is pure - the same text always yields the
 * same ids for a given tokenizer - so the second encode is wasted CPU on
 * the critical path to the first token, growing with the header (~25k
 * chars of system prompt + tool declarations) plus history.
 *
 * Bounded on purpose: at most [MAX_ENTRIES] entries and [MAX_CACHED_TOKENS]
 * total ids, evicting least-recently-used. One rendered prompt is tens of
 * KB of ids, so two entries cover the measure/generate pair (and a tool
 * round's continuation variant) without becoming a second KV cache.
 * Pure apart from the injected encode, so it is JVM-testable.
 */
internal class PromptTokenCache(
    private val encode: (String) -> IntArray,
) {
    private val entries =
        object : LinkedHashMap<String, IntArray>(MAX_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, IntArray>?): Boolean =
                size > MAX_ENTRIES || values.sumOf { it.size } > MAX_CACHED_TOKENS
        }

    /** Token ids for [text], encoding (and caching) on a miss. */
    @Synchronized
    fun tokensFor(text: String): IntArray {
        entries[text]?.let { return it }
        val ids = encode(text)
        if (ids.isNotEmpty() && ids.size <= MAX_CACHED_TOKENS) entries[text] = ids
        return ids
    }

    /** Cached entry count, for tests. */
    @Synchronized
    fun size(): Int = entries.size

    companion object {
        const val MAX_ENTRIES = 2
        const val MAX_CACHED_TOKENS = 32_768
    }
}
