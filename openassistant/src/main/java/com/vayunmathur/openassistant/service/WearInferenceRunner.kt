package com.vayunmathur.openassistant.service

import android.os.Bundle
import com.vayunmathur.library.log.Log
import com.vayunmathur.openassistant.domain.CAR_VOICE_SYSTEM_HINT
import com.vayunmathur.openassistant.domain.TurnGate
import com.vayunmathur.openassistant.domain.splitA2ui
import com.vayunmathur.openassistant.platform.AssistantTools
import com.vayunmathur.openassistant.platform.ChatRequest
import com.vayunmathur.openassistant.platform.ChatResult
import com.vayunmathur.openassistant.platform.MamlChatEngine
import com.vayunmathur.openassistant.util.ConversationTitleRouter
import com.vayunmathur.openassistant.util.InferenceJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Runs watch-originated spoken queries for
 * [com.vayunmathur.openassistant.util.InferenceService]: the same
 * tool-enabled chat engine the phone chat uses (own tool loop, streamed
 * chunks discarded — the watch speaks only the finished text), answering
 * with plain text and persisting nothing, so a watch query never becomes
 * a phone conversation. A result needing on-phone confirmation is
 * reported as such, never executed silently from the watch.
 *
 * Every job terminates exactly once (the job's replied guard): the
 * generation, the timeout and the watchdog race, the first reply wins.
 * Engine access, the tool registry and the error strings are supplied
 * by the service, which owns them; this runner owns only the wear job
 * discipline, keeping `InferenceService` reviewable.
 */
internal class WearInferenceRunner(
    private val scope: CoroutineScope,
    private val turnGate: TurnGate,
    private val timeoutMillis: () -> Long,
    private val nowMillis: () -> Long,
    private val ensureEngineReady: suspend () -> Unit,
    private val engineOrThrow: () -> MamlChatEngine,
    private val tools: () -> AssistantTools,
    private val systemPrompt: suspend () -> String,
    private val timeoutError: () -> String,
    private val emptyReplyError: () -> String,
    private val engineFailedError: () -> String,
    private val carConfirmError: () -> String = { "Please confirm that on your phone when it is safe to do so." },
) {
    /** Consumes [queue] until the owning scope is cancelled. */
    fun start(queue: ReceiveChannel<InferenceJob.Wear>) {
        scope.launch {
            for (job in queue) {
                scope.launch {
                    val budget = timeoutMillis()
                    // Watchdog on its own coroutine: fires even when the
                    // job is stuck in native generation.
                    val watchdog =
                        scope.launch {
                            delay(budget)
                            job.trySendResult(
                                RESULT_ERROR_CODE,
                                Bundle().apply { putString("error", timeoutError()) },
                            )
                        }
                    try {
                        val remaining = (job.enqueuedTime + budget - nowMillis()).coerceAtLeast(1L)
                        val gateKey = if (job.isCarVoice) CAR_GATE_KEY else GATE_KEY
                        withTimeout(remaining) {
                            turnGate.withTurn(gateKey) { execute(job, budget) }
                        }
                    } catch (e: TimeoutCancellationException) {
                        Log.error(TAG, "Wear job timed out", e)
                        job.trySendResult(
                            RESULT_ERROR_CODE,
                            Bundle().apply { putString("error", timeoutError()) },
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (expected: Throwable) {
                        Log.error(TAG, "Wear job failed", expected)
                        job.trySendResult(
                            RESULT_ERROR_CODE,
                            Bundle().apply {
                                putString("error", expected.localizedMessage ?: engineFailedError())
                            },
                        )
                    } finally {
                        watchdog.cancel()
                    }
                }
            }
        }
    }

    private suspend fun execute(
        job: InferenceJob.Wear,
        budget: Long,
    ) {
        try {
            withTimeout(budget) {
                ensureEngineReady()
                val currentJob = currentCoroutineContext()[Job]
                val effectiveUserText =
                    if (job.isCarVoice) "$CAR_VOICE_SYSTEM_HINT\n${job.userText}" else job.userText
                val result =
                    engineOrThrow().chat(
                        ChatRequest(
                            system = systemPrompt(),
                            history = emptyList(),
                            userText = effectiveUserText,
                            conversationId = ConversationTitleRouter.EPHEMERAL_CONVERSATION_ID,
                        ),
                        tools(),
                    ) { currentJob?.isActive != false }
                when (result) {
                    is ChatResult.Reply -> {
                        val spoken = splitA2ui(result.text, streaming = false).visible
                        when {
                            result.halted ->
                                job.trySendResult(
                                    RESULT_ERROR_CODE,
                                    Bundle().apply {
                                        putString("error", "Request cancelled")
                                    },
                                )
                            spoken.isBlank() ->
                                job.trySendResult(
                                    RESULT_ERROR_CODE,
                                    Bundle().apply { putString("error", emptyReplyError()) },
                                )
                            else ->
                                job.trySendResult(
                                    RESULT_OK_CODE,
                                    Bundle().apply { putString("text_result", spoken) },
                                )
                        }
                    }
                    is ChatResult.Pending ->
                        job.trySendResult(
                            RESULT_ERROR_CODE,
                            Bundle().apply {
                                val message =
                                    if (job.isCarVoice) carConfirmError() else "Confirm on phone: ${result.summary}"
                                putString("error", message)
                            },
                        )
                    ChatResult.TooLong ->
                        job.trySendResult(
                            RESULT_ERROR_CODE,
                            Bundle().apply { putString("error", "Question too long") },
                        )
                    ChatResult.Unavailable ->
                        job.trySendResult(
                            RESULT_ERROR_CODE,
                            Bundle().apply { putString("error", engineFailedError()) },
                        )
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.error(TAG, "Wear inference timed out", e)
            job.trySendResult(
                RESULT_ERROR_CODE,
                Bundle().apply { putString("error", timeoutError()) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Throwable) {
            Log.error(TAG, "Error during wear inference", expected)
            job.trySendResult(
                RESULT_ERROR_CODE,
                Bundle().apply {
                    putString("error", expected.localizedMessage ?: engineFailedError())
                },
            )
        }
    }

    private companion object {
        const val TAG = "WearInference"
        const val GATE_KEY = "wear"
        const val CAR_GATE_KEY = "car"
        const val RESULT_ERROR_CODE = -1
        const val RESULT_OK_CODE = 0
    }
}
