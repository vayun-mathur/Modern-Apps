package com.vayunmathur.openassistant.domain

import com.vayunmathur.library.ml.parseGemma4ToolCall
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ToolLoopTest {
    private class FakeGenerator(
        private val replies: List<String>,
    ) : ChatGenerator {
        val continuations = mutableListOf<String>()

        override suspend fun generate(
            continuation: String,
            onText: (String) -> Boolean,
        ): String? {
            continuations += continuation
            val reply = replies.getOrNull(continuations.size - 1) ?: return null
            var out = ""
            for (ch in reply) {
                out += ch
                if (!onText(out)) return out
            }
            return out
        }
    }

    private val parse = { reply: String -> parseGemma4ToolCall(reply)?.let { ParsedToolCall(it.name, it.arguments) } }

    private val render = { name: String, value: String -> "<R:$name=$value>" }

    @Test
    fun callThenTextRunsTheToolAndContinuesInsideTheTurn() =
        runBlocking<Unit> {
            val generator =
                FakeGenerator(
                    listOf("<|tool_call>call:set_timer{seconds:60}<tool_call|><|tool_response>", "Timer set."),
                )
            val calls = mutableListOf<ParsedToolCall>()
            val shown = mutableListOf<String>()
            val outcome =
                runToolLoop(generator, parse, {
                    calls += it
                    "ok"
                }, render) {
                    shown += it
                    true
                }
            assertEquals(
                ToolLoopOutcome.Finished("Timer set.", listOf(ExecutedToolCall("set_timer", "ok"))),
                outcome,
            )
            assertEquals(listOf(ParsedToolCall("set_timer", mapOf("seconds" to "60"))), calls)
            assertEquals(
                "<|tool_call>call:set_timer{seconds:60}<tool_call|><R:set_timer=ok>",
                generator.continuations[1],
            )
            assertTrue(shown.none { "<" in it })
        }

    @Test
    fun stopsGeneratingAsSoonAsACallCloses() =
        runBlocking<Unit> {
            val generator = FakeGenerator(listOf("<|tool_call>call:get_notes{}<tool_call|> trailing junk", "done"))
            runToolLoop(generator, parse, { "[]" }, render) { true }
            assertEquals("<|tool_call>call:get_notes{}<tool_call|><R:get_notes=[]>", generator.continuations[1])
        }

    @Test
    fun roundCapEndsTheTurn() =
        runBlocking<Unit> {
            val call = "<|tool_call>call:get_notes{}<tool_call|>"
            val generator = FakeGenerator(List(10) { call })
            var executed = 0
            val outcome =
                runToolLoop(generator, parse, {
                    executed++
                    "x"
                }, render, maxRounds = 6) { true }
            val finished = assertIs<ToolLoopOutcome.Finished>(outcome)
            assertEquals(6, generator.continuations.size)
            assertEquals(5, executed)
            assertEquals(5, finished.executedTools.size)
            assertTrue(finished.executedTools.all { it == ExecutedToolCall("get_notes", "x") })
        }

    @Test
    fun malformedCallGetsAnErrorResponseNotACrash() =
        runBlocking<Unit> {
            val generator = FakeGenerator(listOf("<|tool_call>call:oops<tool_call|>", "Sorry."))
            var executed = 0
            val outcome =
                runToolLoop(generator, parse, {
                    executed++
                    "x"
                }, render) { true }
            assertEquals(ToolLoopOutcome.Finished("Sorry."), outcome)
            assertEquals(0, executed)
            assertTrue(generator.continuations[1].contains("<R:oops=Error: malformed tool call"))
        }

    @Test
    fun haltStopsTheLoop() =
        runBlocking<Unit> {
            val generator = FakeGenerator(listOf("Hello there", "unused"))
            val outcome = runToolLoop(generator, parse, { "x" }, render) { it.length < 5 }
            assertEquals(ToolLoopOutcome.Halted("Hello"), outcome)
            assertEquals(1, generator.continuations.size)
        }

    @Test
    fun proseFromEveryRoundIsKept() =
        runBlocking<Unit> {
            val generator = FakeGenerator(listOf("Checking.<|tool_call>call:get_notes{}<tool_call|>", "You have none."))
            val outcome = runToolLoop(generator, parse, { "[]" }, render) { true }
            assertEquals(
                ToolLoopOutcome.Finished("Checking.\n\nYou have none.", listOf(ExecutedToolCall("get_notes", "[]"))),
                outcome,
            )
        }

    @Test
    fun streamEndingWithoutToolSentinelStillCompletes() =
        runBlocking<Unit> {
            // The stream just ends: no closing <tool_call|> sentinel ever arrives.
            // That is a finished answer, not a hang — the loop must resolve with
            // the prose it has (markup fragment stripped) instead of waiting for
            // a terminator the provider never sends.
            val generator = FakeGenerator(listOf("Done.<|tool_call>call:get_notes{"))
            var executed = 0
            val outcome =
                runToolLoop(generator, parse, {
                    executed++
                    "x"
                }, render) { true }
            assertEquals(ToolLoopOutcome.Finished("Done."), outcome)
            assertEquals(0, executed)
            assertEquals(1, generator.continuations.size)
        }

    @Test
    fun generatorFailureIsReported() =
        runBlocking<Unit> {
            val outcome = runToolLoop(FakeGenerator(emptyList()), parse, { "x" }, render) { true }
            assertIs<ToolLoopOutcome.Failed>(outcome)
        }

    @Test
    fun pendingForShortCircuitsWithoutExecuting() =
        runBlocking<Unit> {
            val generator = FakeGenerator(listOf("<|tool_call>call:create_note{title:T,content:C}<tool_call|>"))
            var executed = 0
            val pending = PendingToolCall("p1", "create_note", mapOf("title" to "T"), "create_note: title=T", 0L)
            val outcome =
                runToolLoop(
                    generator,
                    parse,
                    {
                        executed++
                        "ok"
                    },
                    render,
                    pendingFor = { pending },
                ) { true }
            val pendingOutcome = assertIs<ToolLoopOutcome.PendingConfirmation>(outcome)
            assertEquals("create_note", pendingOutcome.callName)
            assertEquals("p1", pendingOutcome.pendingId)
            assertEquals(0, executed)
            assertEquals(1, generator.continuations.size)
        }

    @Test
    fun invokesToolLifecycleCallbacksAroundExecutionOnly() =
        runBlocking<Unit> {
            val generator =
                FakeGenerator(
                    listOf(
                        "<|tool_call>call:web_search{query:test}<tool_call|>",
                        "<|tool_call>call:oops<tool_call|>",
                        "Done.",
                    ),
                )
            val events = mutableListOf<String>()
            val outcome =
                runToolLoop(
                    generator,
                    parse,
                    { call ->
                        events += "exec:${call.name}"
                        "ok"
                    },
                    render,
                    onToolStart = { call -> events += "start:${call.name}" },
                    onToolEnd = { call, result -> events += "end:${call.name}=$result" },
                ) { true }
            assertIs<ToolLoopOutcome.Finished>(outcome)
            assertEquals(listOf("start:web_search", "exec:web_search", "end:web_search=ok"), events)
        }

    @Test
    fun preflightCheckShortCircuitsPendingAndFeedsResultToModel() =
        runBlocking<Unit> {
            val generator =
                FakeGenerator(
                    listOf(
                        "<|tool_call>call:create_note{title:T,content:C}<tool_call|>",
                        "Notes is not installed.",
                    ),
                )
            var executed = 0
            var pendingCalls = 0
            val pending = PendingToolCall("p1", "create_note", mapOf("title" to "T"), "create_note: title=T", 0L)
            val outcome =
                runToolLoop(
                    generator,
                    parse,
                    {
                        executed++
                        "ok"
                    },
                    render,
                    preflightCheck = { "The Notes app is required but not installed." },
                    pendingFor = {
                        pendingCalls++
                        pending
                    },
                ) { true }
            val finished = assertIs<ToolLoopOutcome.Finished>(outcome)
            assertEquals("Notes is not installed.", finished.text)
            assertEquals(0, executed)
            assertEquals(0, pendingCalls)
            assertEquals(
                listOf(ExecutedToolCall("create_note", "The Notes app is required but not installed.")),
                finished.executedTools,
            )
            assertTrue(generator.continuations[1].contains("The Notes app is required but not installed."))
        }
}
