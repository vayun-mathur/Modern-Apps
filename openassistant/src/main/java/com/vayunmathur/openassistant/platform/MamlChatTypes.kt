package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.ml.DecodeDiagnostics
import com.vayunmathur.library.ml.Gemma4Handle
import com.vayunmathur.library.ml.Sampling
import com.vayunmathur.openassistant.domain.ToolPromptFormat

/**
 * One stored message. A user turn keeps the paths of the photos attached to
 * it, so the picture stays part of the conversation: the engine re-encodes
 * them with the vision tower on each turn and [com.vayunmathur.openassistant.domain.fitConversation]
 * drops the oldest turns (images included) when the whole history no longer fits.
 */
data class HistoryTurn(
    val fromUser: Boolean,
    val text: String,
    val imagePaths: List<String> = emptyList(),
)

/** Immutable value describing chat request. */
data class ChatRequest(
    val system: String,
    val history: List<HistoryTurn>,
    val userText: String,
    val imagePaths: List<String> = emptyList(),
    val audioPath: String? = null,
    val conversationId: Long? = null,
    val toolPromptFormat: ToolPromptFormat = ToolPromptFormat.LEGACY_GEMMA4,
)

/** Contract for chat result. */
sealed interface ChatResult {
    /** Immutable value describing reply; carries text, halted, and optional empty-reply diagnostic. */
    data class Reply(
        val text: String,
        val halted: Boolean,
        val diagnostic: String? = null,
    ) : ChatResult

    /** A WRITE_CONFIRM call awaits host confirmation; nothing was executed. */
    data class Pending(
        val pendingId: String,
        val summary: String,
        val text: String = "",
    ) : ChatResult

    /** Singleton holding too long state and operations. */
    data object TooLong : ChatResult

    /** Singleton holding unavailable state and operations. */
    data object Unavailable : ChatResult
}

/** Real [MamlChatEngine.TextModel] adapter over [Gemma4Handle]. */
internal class RealTextModel(
    private val real: Gemma4Handle,
) : MamlChatEngine.TextModel {
    override val available: Boolean get() = real.isAvailable

    override fun loadPrefix(prefix: String): Boolean = real.loadPrefix(prefix)

    override fun positionsFor(
        conversation: List<Gemma4Handle.Turn>,
        system: String?,
        tools: List<Gemma4Handle.ToolDeclaration>,
        limit: Int,
    ): Int = real.positionsFor(conversation, system, tools, limit)

    override fun generate(
        conversation: List<Gemma4Handle.Turn>,
        system: String?,
        tools: List<Gemma4Handle.ToolDeclaration>,
        limit: Int,
        continuation: String,
        sampling: Sampling,
        onToken: (String) -> Boolean,
    ): String? = real.generate(conversation, system, tools, limit, continuation, sampling, onToken)

    override fun lastDecodeDiagnostics(): DecodeDiagnostics? = real.lastDecodeDiagnostics

    override fun disableIntDot(): Boolean = real.disableIntDot()

    override fun reset() = real.reset()

    override fun close() = real.close()
}
