package com.vayunmathur.openassistant.domain

/** One model round: generate after [continuation] inside the open model turn. */
fun interface ChatGenerator {
    /** [onText] gets the cumulative raw reply; returning false stops. Null means the model failed. */
    suspend fun generate(
        continuation: String,
        onText: (String) -> Boolean,
    ): String?
}

/** Record of one tool call executed during a turn, pairing its name and raw result. */
data class ExecutedToolCall(
    val name: String,
    val result: String,
)

/** Contract for tool loop outcome. */
sealed interface ToolLoopOutcome {
    val text: String

    /** Immutable value describing finished; carries text and any executed tool results. */
    data class Finished(
        override val text: String,
        val executedTools: List<ExecutedToolCall> = emptyList(),
    ) : ToolLoopOutcome

    /** Immutable value describing halted; carries text. */
    data class Halted(
        override val text: String,
    ) : ToolLoopOutcome

    /** Immutable value describing failed; carries text. */
    data class Failed(
        override val text: String,
    ) : ToolLoopOutcome

    /** A WRITE_CONFIRM call is pending host confirmation; it was not executed. */
    data class PendingConfirmation(
        override val text: String,
        val callName: String,
        val pendingId: String,
    ) : ToolLoopOutcome
}

const val MAX_TOOL_ROUNDS = 6

/**
 * Runs generate -> tool call -> tool response rounds until the model answers in prose.
 *
 * Each call and its response are appended to the continuation so they stay inside the open
 * model turn. Malformed calls get an error response rather than ending the turn. [onVisible]
 * receives the user-visible text so far (markup stripped); returning false halts.
 */
suspend fun runToolLoop(
    generator: ChatGenerator,
    parseCall: (String) -> ParsedToolCall?,
    executeTool: suspend (ParsedToolCall) -> String,
    renderToolResponse: (name: String, value: String) -> String,
    maxRounds: Int = MAX_TOOL_ROUNDS,
    preflightCheck: (ParsedToolCall) -> String? = { null },
    pendingFor: (ParsedToolCall) -> PendingToolCall? = { null },
    onToolStart: suspend (ParsedToolCall) -> Unit = {},
    onToolEnd: suspend (ParsedToolCall, String) -> Unit = { _, _ -> },
    onVisible: (String) -> Boolean,
): ToolLoopOutcome {
    var continuation = ""
    var visible = ""
    val executedTools = mutableListOf<ExecutedToolCall>()
    for (round in 0 until maxRounds) {
        var halted = false
        val reply =
            generator.generate(continuation) { partial ->
                if (!onVisible(joinVisible(visible, stripToolMarkup(partial)))) {
                    halted = true
                    false
                } else {
                    !hasCompleteToolCall(partial)
                }
            } ?: return ToolLoopOutcome.Failed(visible)
        visible = joinVisible(visible, stripToolMarkup(reply, streaming = false))
        if (halted) return ToolLoopOutcome.Halted(visible)
        if (!hasCompleteToolCall(reply) || round == maxRounds - 1) break
        val call = parseCall(reply)
        val preflightError = if (call != null) preflightCheck(call) else null
        if (call != null && preflightError == null) {
            pendingFor(call)?.let { pending ->
                return ToolLoopOutcome.PendingConfirmation(visible, call.name, pending.id)
            }
        }
        val (name, result) =
            when {
                call == null ->
                    toolCallNameGuess(reply) to "Error: malformed tool call; use name{arg:value}"
                preflightError != null -> {
                    onToolStart(call)
                    executedTools += ExecutedToolCall(call.name, preflightError)
                    onToolEnd(call, preflightError)
                    call.name to preflightError
                }
                else -> {
                    onToolStart(call)
                    val output = executeTool(call)
                    executedTools += ExecutedToolCall(call.name, output)
                    onToolEnd(call, output)
                    call.name to output
                }
            }
        continuation += reply.substringBefore(TOOL_CALL_CLOSE) + TOOL_CALL_CLOSE +
            renderToolResponse(name, result)
    }
    return ToolLoopOutcome.Finished(visible, executedTools.toList())
}

/** Prose from successive rounds, separated by a blank line. */
fun joinVisible(
    before: String,
    after: String,
): String =
    when {
        before.isBlank() -> after.trimStart()
        after.isBlank() -> before
        else -> before.trimEnd() + "\n\n" + after.trimStart()
    }
