package com.vayunmathur.library.ml

import com.vayunmathur.library.log.Log
import java.io.File
import java.text.Normalizer

/**
 * Gemma 4 E2B, running on this repo's Vulkan compute runtime.
 *
 * Replaces `com.google.ai.edge.litertlm`, and with it the 19.83 MB `liblitertlm_jni.so`. The
 * weights are the same model, converted to `.maml` by `scripts/ml/maml_convert.py --graph
 * gemma4_text` and `--graph gemma4_embed`, quantised to int4 with a per-block scale.
 *
 * # What moved out of the SDK and into here
 *
 * litertlm owned the chat template, the tool protocol, sampling and the streaming loop, and none
 * of that was visible from this repo. All four now live in Kotlin, which is the point: the
 * template is [render], the tool protocol is [declareTools] and [parseToolCall], the loop is
 * [generate]. Native's boundary is one token.
 *
 * # Behavioural differences from litertlm, which are real
 *
 * * **Sampling is the caller's.** litertlm used `top_k` 64 and `top_p` 0.95. [generate] steps
 *   greedily by default and samples through [MlNative.logitsGemma4] when a [Sampling] config is
 *   passed - chat turns use [Sampling.Chat] for the old behaviour, extraction stays greedy.
 * * **No speculative decoding**, which litertlm had enabled. [Gemma4NgramDraft] is the unwired
 *   spike: the drafter without the native parallel-scoring pass that would make it a win.
 * * **A hard context limit** of [MAX_CONTEXT] positions, where litertlm's was implicit.
 * * **Audio is fitted, not refused.** A clip past the reply reserve is trimmed from its end
 *   rather than failing the turn - see [fitAudio]. At this window a full 30 s clip fits against
 *   any realistic prefix, so a trim means a very long conversation, not a big prefix.
 *
 * # Threading
 *
 * Not thread-safe, and more sharply than [NllbHandle]: one handle holds one KV cache and one
 * position, so two concurrent turns would interleave their tokens into the same conversation.
 * The caller must hold a lock across a whole turn, not merely across a call.
 */
class Gemma4Handle private constructor(internal val directory: File) : MlHandle(MlNative::destroyGemma4) {

    init {
        handle = if (MlNative.isAvailable) create(directory) else 0L
    }

    /**
     * Why the last construction failed, for the error the user sees.
     *
     * The short-file report when a file is truncated, else native's own
     * message (already in logcat under `ModelRunner`), else null when the
     * handle came up. Read by the hosting app's load-error path (#901).
     */
    val loadError: String? = if (handle != 0L) {
        null
    } else if (MlNative.isAvailable) {
        // Native ran and refused: prefer its message, which names the header,
        // graph id, or span that failed rather than just the file.
        MlNative.lastGemma4Error()
    } else {
        "libmodelrunner.so did not load on this device"
    }

    /**
     * The token ids the KV cache currently holds, or null when it holds something unmatchable.
     *
     * Null after a reset, after a multimodal turn, and after any failure - all the cases where
     * the next turn must not assume anything about what is in the arena.
     */
    internal var cachedIds: IntArray? = null

    /**
     * Token ids of the leading text segment of the last multimodal prompt (everything before
     * its first image/audio part), or null when no such segment was fed. Soft tokens cannot be
     * recorded as ids, so a multimodal turn used to leave no record at all and the next turn
     * re-prefilled even the identical system header; this keeps the text head matchable. It is
     * never extended with generated tokens: those sit after the soft positions, so appending
     * them would describe positions the cache does not hold as text.
     */
    internal var cachedLeadingIds: IntArray? = null

    /** Whether the current KV cache was seeded from the baked `gemma4_prefix.kv` file. */
    internal var usedBakedPrefix: Boolean = false

    /** Last baked prefix text loaded successfully; reloaded on seek miss after ring eviction. */
    internal var lastBakedPrefixText: String? = null

    /** Non-PII diagnostics from the most recent [generate] call, for empty-reply recovery/reporting. */
    var lastDecodeDiagnostics: DecodeDiagnostics? = null
        internal set

    /** Disables `int8_dot` on the shared Vulkan context and resets the KV cache for clean retry. */
    fun disableIntDot(): Boolean {
        cachedIds = null
        cachedLeadingIds = null
        usedBakedPrefix = false
        lastBakedPrefixText = null
        return handle != 0L && MlNative.disableIntDotGemma4(handle) == 1
    }

    // benchmark() and loadPrefix() live in Gemma4Prefix.kt and delegate back here.
    fun benchmark() = runBenchmark()

    /**
     * Load the baked cache for [prefix], if it is present and matches. Returns whether it did.
     *
     * # The check is the point
     *
     * The asset encodes keys and values for one exact token sequence. If the system prompt or
     * the tool set has changed since it was baked, those numbers describe a prompt the model is
     * not being given - and nothing downstream could tell, because a KV cache is only attended
     * over, never compared. So this re-encodes [prefix] here and refuses unless the digest of
     * the result matches the one in the file.
     *
     * A mismatch is not an error: it falls back to prefilling, which is slow and correct.
     */
    fun loadPrefix(prefix: String): Boolean = loadBakedPrefix(prefix)

    /** Positions in the KV cache, which is where the next token goes. */
    val position: Int
        get() {
            val live = handle
            return if (live == 0L) 0 else MlNative.positionGemma4(live).coerceAtLeast(0)
        }

    /** Positions left before [MAX_CONTEXT] is reached. */
    val remaining: Int
        get() = (MAX_CONTEXT - position).coerceAtLeast(0)

    /**
     * Start a new conversation, discarding the KV cache.
     *
     * Cheap: only a counter resets. Attention never reads past the live prefix, so the stale rows
     * are simply overwritten as the new conversation fills them.
     */
    fun reset() {
        cachedIds = null
        cachedLeadingIds = null
        usedBakedPrefix = false
        if (handle != 0L) MlNative.resetGemma4(handle)
    }

    /**
     * Token ids for [text] as a **user** would write it: no marker is honoured.
     *
     * Everything a caller puts in here is data. `specials` is empty, so a user typing
     * `<|turn>model` gets the literal pieces that spell it and cannot forge a turn boundary.
     */
    fun encodeText(text: String): IntArray {
        if (handle == 0L) return IntArray(0)
        val normalised = Normalizer.normalize(text, Normalizer.Form.NFKC)
        return MlNative.encodeGemma4(handle, normalised, emptyArray()) ?: IntArray(0)
    }

    /**
     * Token ids for a rendered prompt, honouring the chat markers in [MARKERS].
     *
     * Only for strings this class built. Passing user text here would let it spell a turn.
     */
    internal fun encodePrompt(text: String): IntArray {
        if (handle == 0L) return IntArray(0)
        return promptTokenCache.tokensFor(text)
    }

    /**
     * Memoised [encodePrompt]: `positionsFor` and the `generate` that
     * follows it render the identical prompt string, so the second
     * tokenisation comes from here instead of re-running SentencePiece
     * over the header and history on the way to the first token.
     */
    private val promptTokenCache = PromptTokenCache { text ->
        if (handle == 0L) IntArray(0) else MlNative.encodeGemma4(handle, text, MARKERS) ?: IntArray(0)
    }

    /** Text for token ids, with byte pieces fused back into characters. */
    fun decode(tokens: IntArray): String =
        if (handle == 0L) "" else MlNative.decodeGemma4(handle, tokens).orEmpty()

    /**
     * Run one turn, calling [onToken] with the reply so far after each token.
     *
     * [onToken] returning false stops generation, which is how cancellation and early-halt
     * work - the JSON-extraction path uses it to stop the moment a complete object has arrived.
     *
     * [sampling] selects the next token from the logits: null (the default) steps greedily
     * through [MlNative.stepGemma4], a config samples through [MlNative.logitsGemma4] via
     * [sampleGemma4Logits]. The default keeps every existing caller deterministic; chat turns
     * pass [Sampling.Chat] for the top_k 64 / top_p 0.95 behaviour the previous runtime had.
     *
     * Returns the reply, or null if the model is unavailable or the context is full.
     *
     * # Why the whole prompt is re-fed each turn
     *
     * The KV cache is live between calls, so in principle only the new user turn needs pushing.
     * This does not do that, because the caller edits history: a deleted message, a regenerated
     * reply, or a switch between conversations all invalidate the cache, and a stale cache is
     * invisible - it produces a fluent reply to a conversation that never happened. Re-feeding
     * costs one forward pass per prompt token, which at these speeds is well under a second for
     * a normal conversation, and it cannot be wrong.
     */
    fun generate(
        conversation: List<Turn>,
        system: String?,
        tools: List<ToolDeclaration> = emptyList(),
        limit: Int = DEFAULT_REPLY,
        continuation: String = "",
        sampling: Sampling? = null,
        onToken: (String) -> Boolean = { true },
    ): String? {
        if (handle == 0L) return null
        val parts = fitted(conversation, system, tools, limit, continuation)
        val tail = validatePromptTail(parts) ?: return null
        val prepared = prepareCache(parts, limit) ?: return null
        val length = prepared.length
        logPromptParts(parts, length, conversation, tools, limit)
        val flat = flattenTextParts(parts, length)
        val leading = if (flat == null) leadingTokenIds(parts) else null
        val reused = reuseSharedCache(flat, length, leading)
        if (!feedPromptParts(parts, flat, reused, leading)) return null
        return generateTokens(tail, limit, sampling, onToken)
    }

    /** Last text part of the prompt, or null (with a log) when the prompt is empty. */
    private fun validatePromptTail(parts: List<Part>): Part.Tokens? {
        // The last part is always the generation prompt, so it is text and it is not empty.
        val tail = parts.lastOrNull() as? Part.Tokens
        if (tail == null || tail.ids.isEmpty()) {
            Log.status(TAG, "an empty prompt")
            return null
        }
        return tail
    }

    /** Cache capacity after growing, or null (with a log) when the prompt cannot fit. */
    private fun prepareCache(parts: List<Part>, limit: Int): PreparedPrompt? {
        val length = parts.sumOf { it.positions }
        // Grow the cache if this turn has outgrown it. Conversations start at the smallest
        // tier, so most never allocate more than 19 MB; the ones that keep going climb.
        val wantedPositions = length + limit + PromptConstants.PROMPT_SLACK_POSITIONS
        var capacity = MlNative.capacityGemma4(handle)
        if (capacity in 1 until wantedPositions) {
            val grown = MlNative.growGemma4(handle, wantedPositions)
            if (grown > capacity) {
                // `cachedIds` deliberately survives. Growing used to empty the cache, so this
                // cleared the record to match; it now copies the contents into the new arena and
                // keeps the position, so clearing here would throw away a cache that is still
                // there - which is exactly what made the precomputed prefix look useless: it
                // loaded, the first turn grew to make room for a reply, and the whole prefix
                // was then prefilled again anyway.
                capacity = grown
            }
        }
        if (capacity in 1 until (length + PromptConstants.PROMPT_SLACK_POSITIONS)) {
            Log.status(TAG, "a prompt of $length positions does not fit a $capacity cache")
            return null
        }
        return PreparedPrompt(length, capacity)
    }

    private data class PreparedPrompt(val length: Int, val capacity: Int)

    private fun logPromptParts(
        parts: List<Part>,
        length: Int,
        conversation: List<Turn>,
        tools: List<ToolDeclaration>,
        limit: Int
    ) {
        // What the model actually receives. A reply that reads as nonsense is either the model's
        // doing or the prompt's, and those are indistinguishable from the outside - so the
        // prompt is logged rather than guessed at. `fitted` truncates to make room for the
        // reply, and a prompt that lost its instructions to that truncation looks exactly like
        // a broken tokenizer.
        Log.status(
            TAG,
            "prompt $length positions in ${parts.size} parts, " +
                "${conversation.size} turns, ${tools.size} tools, reply budget $limit",
        )
        for ((index, part) in parts.withIndex()) {
            val what = when (part) {
                is Part.Tokens -> "text ${part.ids.size}: " +
                    decode(part.ids.take(PromptConstants.PROMPT_LOG_IDS).toIntArray())
                        .replace("\n", "\\n").take(PromptConstants.PROMPT_LOG_CHARS)
                is Part.Image -> "image ${part.positions}"
                is Part.Audio -> "audio ${part.positions}"
                // Untokenised text should never survive `fitted`, so seeing one here is itself
                // the bug rather than a case to render nicely.
                is Part.Text -> "UNTOKENISED ${part.text.take(PromptConstants.PROMPT_LOG_CHARS / 2)}"
            }
            Log.status(TAG, "  part $index  $what")
        }
    }

    private object PromptConstants {
        const val PROMPT_SLACK_POSITIONS = 2
        const val PROMPT_LOG_IDS = 40
        const val PROMPT_LOG_CHARS = 160
    }

    /** Flattened token ids for text-only prompts, or null when media is present. */
    private fun flattenTextParts(parts: List<Part>, length: Int): IntArray? {
        // Text-only prompts only. An image or audio part contributes soft tokens rather than
        // ids, so deciding whether two of them are "the same" means comparing megabytes of
        // floats - and getting that wrong does not fail, it answers a conversation that never
        // happened. A multimodal prompt therefore matches only its leading text segment
        // (see [leadingTokenIds]) and re-feeds everything from its first soft part on.
        if (parts.any { it !is Part.Tokens }) return null
        return IntArray(length).also { out ->
            var at = 0
            for (part in parts) {
                val ids = (part as Part.Tokens).ids
                ids.copyInto(out, at)
                at += ids.size
            }
        }
    }

    /**
     * Reuse whatever of the cache this prompt shares with the last one, returning how many
     * leading positions were kept.
     *
     * A turn's prompt is nearly all of the previous turn's: the same system block, the same
     * tool declarations, the same history. Only the tail differs - the new user turn and the
     * generation prompt. The KV cache for the shared part is still in the arena and still
     * correct, because the tokens that produced it have not changed.
     */
    private fun reuseSharedCache(flat: IntArray?, length: Int, leading: IntArray?): Int {
        // A multimodal prompt (flat == null) cannot be matched past its first soft part:
        // soft tokens have no ids to compare. Its leading text segment still can, and that
        // segment carries the system header — the most expensive part to re-prefill — so a
        // multimodal prompt reuses as much of it as matches, against either the previous
        // text record or the previous multimodal head. Anything less than a full match
        // still lands in the reset branch below when nothing matches: returning early here
        // used to skip the reset, so the re-rendered prompt was appended after the previous
        // turn's cache and the model attended over the old conversation plus a second copy
        // of the history, at shifted positions.
        var reused = if (flat != null) {
            // A text turn after a multimodal one may still keep the multimodal head:
            // the previous text record is gone, but the head ids describe real positions.
            maxOf(
                reuseLength(cachedIds, flat),
                minOf(prefixReuseLength(cachedLeadingIds, flat), flat.size - 1),
            )
        } else {
            leadingReuseLength(cachedIds, cachedLeadingIds, leading)
        }
        if (reused > 0 && MlNative.seekGemma4(handle, reused) == reused) {
            Log.status(TAG, "reused $reused of $length positions, feeding ${length - reused}")
        } else {
            // If sliding-window ring eviction blocked a long rewind, reload the baked prefix when
            // available so switching conversations still skips the header prefill.
            val reloaded = lastBakedPrefixText?.let { loadBakedPrefix(it) } == true
            val reloadedReuse = if (reloaded) {
                if (flat != null) reuseLength(cachedIds, flat) else leadingReuseLength(cachedIds, null, leading)
            } else {
                0
            }
            if (reloadedReuse > 0 && MlNative.seekGemma4(handle, reloadedReuse) == reloadedReuse) {
                reused = reloadedReuse
                Log.status(TAG, "reloaded baked prefix: reused $reused of $length positions")
            } else {
                reused = 0
                reset()
            }
        }
        cachedIds = null
        cachedLeadingIds = null
        return reused
    }

    /** Feeds every part but the final token into the cache; returns false on failure. */
    private fun feedPromptParts(
        parts: List<Part>,
        flat: IntArray?,
        reused: Int,
        leading: IntArray?,
    ): Boolean {
        // Everything but the very last token only fills the cache; its logits would be discarded.
        if (flat != null) {
            val feed = flat.copyOfRange(reused, flat.size - 1)
            if (feed.isNotEmpty() && MlNative.pushGemma4(handle, feed) < 0) {
                logPromptFeedFailure()
                return false
            }
            // What the cache holds now. The reply's own tokens are appended as they are
            // generated, so the next turn matches against the whole exchange.
            cachedIds = flat.copyOfRange(0, flat.size - 1)
            return true
        }
        // Multimodal: the first [reused] positions are already in the cache as the leading
        // text segment, so feeding starts after them. [reused] never crosses a soft part —
        // it is bounded by the leading segment — so the skip is spent inside the leading
        // Tokens parts before any Image/Audio part is reached.
        var skip = reused
        for ((index, part) in parts.withIndex()) {
            val fed = when (part) {
                is Part.Image -> MlNative.pushSoftGemma4(handle, part.soft)
                is Part.Audio -> MlNative.pushSoftGemma4(handle, part.soft)
                is Part.Tokens -> {
                    var ids = if (index == parts.lastIndex) part.ids.dropLast(1).toIntArray()
                    else part.ids
                    if (skip > 0) {
                        val dropped = minOf(skip, ids.size)
                        ids = ids.copyOfRange(dropped, ids.size)
                        skip -= dropped
                    }
                    if (ids.isEmpty()) 0 else MlNative.pushGemma4(handle, ids)
                }
                is Part.Text -> -1
            }
            if (fed < 0) {
                logPromptFeedFailure()
                return false
            }
        }
        // Record the head for the next turn; the soft positions after it stay unrecorded,
        // which is what stops the next match at the first soft part.
        cachedLeadingIds = leading
        return true
    }

    private fun logPromptFeedFailure() {
        val diag = buildDecodeDiagnostics(
            0, -1, -1, "feed_error", usedBakedPrefix, MlNative.gemma4Diagnostics(handle),
        )
        lastDecodeDiagnostics = diag
        Log.status(TAG, "prompt feed failed at position $position (${diag.compactSummary()})")
    }

    /** Generates up to [limit] tokens from the fed prompt, recording them in the cache. */
    @Suppress("LoopWithTooManyJumpStatements")
    private fun generateTokens(
        tail: Part.Tokens,
        limit: Int,
        sampling: Sampling?,
        onToken: (String) -> Boolean
    ): String? {
        val safeLimit = limit.coerceAtLeast(0)
        val capacity = MlNative.capacityGemma4(handle)
        val room = gemma4GenerationRoom(safeLimit, position, capacity)
        if (safeLimit > 0 && room <= 0) {
            Log.status(TAG, "no room to generate at position $position (capacity $capacity)")
            lastDecodeDiagnostics = buildDecodeDiagnostics(
                0, -1, -1, "no_room", usedBakedPrefix, MlNative.gemma4Diagnostics(handle),
            )
            return null
        }
        val produced = ArrayList<Int>(safeLimit)
        val fed = ArrayList<Int>(safeLimit)
        var next = tail.ids.last()
        var step = 0
        var failed = false
        var firstTokenId = -1
        var stopTokenId = -1
        var stopReason = "limit"
        var decoded = ""
        while (step < room) {
            // Keep STOP and <pad>/<bos> forbidden until non-whitespace text appears (up to
            // MAX_LEADING_STOP_GUARD tokens) so a leading newline or <pad> followed by <turn|>
            // never terminates with a blank reply.
            val forbidden = if (shouldGuardLeadingStop(produced.size, decoded)) {
                LEADING_FORBIDDEN_TOKENS
            } else {
                EMPTY_FORBIDDEN
            }
            val token = nextToken(next, sampling, step, forbidden)
            if (token == null) {
                failed = true
                stopReason = "native_error"
                break
            }
            if (firstTokenId < 0) firstTokenId = token
            fed.add(next)
            if (token in STOP) {
                stopTokenId = token
                stopReason = "stop"
                break
            }
            produced.add(token)
            next = token
            decoded = decode(produced.toIntArray())
            if (!onToken(decoded)) {
                stopReason = "halted"
                break
            }
            step++
        }
        cachedIds = if (failed) null else cachedIds?.let { it + fed.toIntArray() }
        if (failed) cachedLeadingIds = null
        lastDecodeDiagnostics = buildDecodeDiagnostics(
            produced.size, firstTokenId, stopTokenId, stopReason, usedBakedPrefix,
            MlNative.gemma4Diagnostics(handle),
        )
        if (failed && produced.isEmpty()) {
            val summary = lastDecodeDiagnostics?.compactSummary().orEmpty()
            Log.status(TAG, "generation failed before producing any token at position $position ($summary)")
            return null
        }
        return decoded
    }

    /** One generation step: greedy native step, or a sampled draw from native candidates. */
    private fun nextToken(
        next: Int,
        sampling: Sampling?,
        step: Int,
        forbidden: IntArray = EMPTY_FORBIDDEN,
    ): Int? {
        val effectiveSampling = if (sampling == null && forbidden.isNotEmpty()) Sampling.Greedy else sampling
        val token = when {
            effectiveSampling == null -> MlNative.stepGemma4(handle, next)
            effectiveSampling.topK in 1..GEMMA4_TOP_K_CANDIDATES -> {
                val before = MlNative.positionGemma4(handle)
                val candidates = MlNative.topKGemma4(handle, next, GEMMA4_TOP_K_CANDIDATES)
                when {
                    candidates != null && candidates.size >= 2 ->
                        sampleGemma4Candidates(candidates, effectiveSampling, step, forbidden)
                    // Only when the failed call did not consume the token: feeding it again
                    // after it reached the cache would put it there twice.
                    MlNative.positionGemma4(handle) == before -> {
                        val logits = MlNative.logitsGemma4(handle, next) ?: return null
                        sampleGemma4Logits(logits, effectiveSampling, step, forbidden)
                    }
                    else -> return null
                }
            }
            else -> {
                val logits = MlNative.logitsGemma4(handle, next) ?: return null
                sampleGemma4Logits(logits, effectiveSampling, step, forbidden)
            }
        }
        return if (token < 0) null else token
    }

    /**
     * A prompt is not one string once an image is in it.
     *
     * An image has no token id to encode, so it cannot be spelled into the prompt and tokenised
     * with the rest. It arrives as the vision tower's `[n, 1536]` block and is pushed as an
     * embedding, which means the prompt has to be fed in order as a sequence of parts rather than
     * as one array.
     */
    internal sealed interface Part {
        /** How many positions in the KV cache this part occupies. */
        val positions: Int

        /** Text, before it has been tokenised. */
        data class Text(val text: String) : Part {
            override val positions: Int get() = 0
        }

        /** Text, tokenised. */
        data class Tokens(val ids: IntArray) : Part {
            override val positions: Int get() = ids.size

            override fun equals(other: Any?): Boolean =
                this === other || (other is Tokens && ids.contentEquals(other.ids))

            override fun hashCode(): Int = ids.contentHashCode()
        }

        /** One image's soft tokens, `n * 1536` from [Gemma4VisionHandle.encode]. */
        data class Image(val soft: FloatArray) : Part {
            override val positions: Int get() = soft.size / SOFT_TOKEN_WIDTH

            override fun equals(other: Any?): Boolean =
                this === other || (other is Image && soft.contentEquals(other.soft))

            override fun hashCode(): Int = soft.contentHashCode()
        }

        /**
         * One clip's soft tokens, `n * 1536` from [Gemma4AudioHandle.encode].
         *
         * Distinct from [Image] despite carrying the same shape and being pushed the same way,
         * because the two are bracketed by different markers and a clip in an image's brackets
         * is a prompt the model was never trained on. Collapsing them into one variant would
         * make that a one-character mistake.
         */
        data class Audio(val soft: FloatArray) : Part {
            override val positions: Int get() = soft.size / SOFT_TOKEN_WIDTH

            override fun equals(other: Any?): Boolean =
                this === other || (other is Audio && soft.contentEquals(other.soft))

            override fun hashCode(): Int = soft.contentHashCode()
        }
    }

    /**
     * [render]'s output, cut at every image and every clip.
     *
     * Media sits at the head of the turn that carries it, bracketed by [BOI]/[EOI] or
     * [BOA]/[EOA] the way the reference processor's `replace_image_token` and
     * `replace_audio_token` bracket their runs of placeholders. The placeholders themselves are
     * not emitted: their whole purpose is to reserve positions for the tower's rows, and the
     * rows are pushed directly.
     *
     * Images come before audio within a turn, which is the reference processor's own order.
     */
    private fun renderParts(
        conversation: List<Turn>,
        system: String?,
        tools: List<ToolDeclaration>,
        continuation: String = "",
    ): List<Part> {
        val builder = PromptBuilder()
        builder.appendHeader(system, declareTools(tools))
        for (turn in conversation) {
            builder.appendTurn(turn)
        }
        builder.appendModelOpen(continuation)
        return builder.build()
    }

    /** Incrementally assembles the prompt's text/media parts in order. */
    private class PromptBuilder {
        private val parts = ArrayList<Part>()
        private val text = StringBuilder()

        init {
            text.append("<bos>")
        }

        fun appendHeader(system: String?, declared: String) {
            if (!system.isNullOrBlank() || declared.isNotEmpty()) {
                text.append("<|turn>system\n")
                if (!system.isNullOrBlank()) text.append(system)
                text.append(declared)
                text.append("<turn|>\n")
            }
        }

        fun appendTurn(turn: Turn) {
            text.append("<|turn>").append(turn.role.marker).append('\n')
            for (image in turn.images) {
                if (image.isEmpty() || image.size % SOFT_TOKEN_WIDTH != 0) continue
                parts.add(Part.Text(text.toString() + BOI_MARKER))
                text.clear()
                parts.add(Part.Image(image))
                text.append(EOI_MARKER)
            }
            for (clip in turn.audio) {
                if (clip.isEmpty() || clip.size % SOFT_TOKEN_WIDTH != 0) continue
                parts.add(Part.Text(text.toString() + BOA_MARKER))
                text.clear()
                parts.add(Part.Audio(clip))
                text.append(EOA_MARKER)
            }
            text.append(turn.text)
            text.append("<turn|>\n")
        }

        fun appendModelOpen(continuation: String) {
            text.append("<|turn>model\n")
            // A tool call and its result belong **inside** the open model turn. Appending them
            // as a finished turn instead - `<|turn>model ... <turn|>` then a fresh `<|turn>model`
            // - made the model see its own turn ended and a new one begin, which reads as the
            // start of a conversation: it greeted instead of answering. Only the first message
            // showed it, because that is the one the system prompt forces a tool call on.
            text.append(continuation)
        }

        fun build(): List<Part> {
            if (text.isNotEmpty()) {
                parts.add(Part.Text(text.toString()))
                text.clear()
            }
            return parts
        }
    }

    override fun toString(): String = "Gemma 4 E2B in $directory"

    /**
     * One message in a conversation.
     *
     * [images] are [Gemma4VisionHandle.encode]'s output and [audio] is
     * [Gemma4AudioHandle.encode]'s, one entry per item, each occupying `size / 1536` positions at
     * the head of the turn. Pass them unscaled - the reference scatters both towers' rows into
     * the decoder's embeddings as they are.
     */
    data class Turn(
        val role: Role,
        val text: String,
        val images: List<FloatArray> = emptyList(),
        val audio: List<FloatArray> = emptyList(),
    )

    /** Who spoke. Gemma's own names, not OpenAI's: the model turn is `model`, not `assistant`. */
    enum class Role(internal val marker: String) {
        USER("user"),
        MODEL("model"),
    }

    /** A tool the model may call, in the shape [declareTools] serialises. */
    data class ToolDeclaration(
        val name: String,
        val description: String,
        val parameters: List<Parameter>,
    ) {
        /** One argument. [type] is Gemma's spelling: `STRING`, `NUMBER`, `BOOLEAN`. */
        data class Parameter(
            val name: String,
            val description: String,
            val type: String,
            val required: Boolean = true,
        )
    }

    /**
     * The prompt [generate] would build, with audio already fitted into what the reply leaves.
     *
     * One budget for the window, computed once, with the reply reserve and the audio trim both
     * reading from it - so the two cannot each reserve the space the other reserved.
     *
     * The reply is reserved here rather than left to `remaining - 1` in [generate]. That
     * expression hands the reply every position the prompt did not use, so a turn that spends its
     * budget leaves nothing for the turn after it and the conversation dies.
     *
     * Derived from the prompt in hand on every call, never from a constant: the fixed cost is
     * dominated by the tool declarations and moves whenever those do.
     */
    private fun fitted(
        conversation: List<Turn>,
        system: String?,
        tools: List<ToolDeclaration>,
        limit: Int,
        continuation: String = "",
    ): List<Part> {
        val rendered = renderParts(conversation, system, tools, continuation).map { part ->
            when (part) {
                is Part.Text -> Part.Tokens(encodePrompt(part.text))
                is Part.Image, is Part.Audio, is Part.Tokens -> part
            }
        }
        val fixed = rendered.sumOf { if (it is Part.Audio) 0 else it.positions }
        return fitAudio(rendered, promptCeiling(limit) - fixed)
    }

    /**
     * Positions the prompt for [conversation] would occupy, so a caller can drop history before
     * [generate] refuses it.
     *
     * Exists because [generate] cannot fix an over-long conversation itself: trimming audio is a
     * decision about one attachment, but deciding which turns a user may lose is the caller's.
     * This is the same arithmetic [generate] performs, so the two cannot disagree about whether
     * something fits - compare it against [promptCeiling] with the same `limit`.
     *
     * Zero when the model is unavailable, which reads as "fits" rather than stranding a caller
     * in a loop dropping turns that would never have been sent.
     */
    fun positionsFor(
        conversation: List<Turn>,
        system: String?,
        tools: List<ToolDeclaration> = emptyList(),
        limit: Int = DEFAULT_REPLY,
    ): Int {
        if (handle == 0L) return 0
        return fitted(conversation, system, tools, limit).sumOf { it.positions }
    }

    /** A call the model asked for, as [parseToolCall] found it. */
    data class ToolCall(val name: String, val arguments: Map<String, String>)

    /** Context-window constants and reply-reserve helpers for [Gemma4Handle]. */
    companion object {
        internal const val TAG = "Gemma4Handle"

        /**
         * Reply positions [generate] reserves unless a caller says otherwise.
         *
         * One constant so the reserve and anything measuring against it cannot drift apart.
         */
        const val DEFAULT_REPLY = 512

        /**
         * The most positions a prompt may occupy while still leaving [limit] for the reply.
         *
         * The guard's own bound and the reply reserve are not additive - they compete for the
         * same tail of the window, so the binding constraint is the larger of the two. `maxOf`
         * says that directly; subtracting both would give back one position fewer than the model
         * could have used, at every limit.
         */
        fun promptCeiling(limit: Int = DEFAULT_REPLY): Int =
            MAX_CONTEXT - maxOf(limit, MIN_REPLY_RESERVE)

        private const val MIN_REPLY_RESERVE = 3

        /**
         * [parts] with its audio trimmed to at most [budget] positions in total.
         *
         * A clip is trimmed from its end, so the model hears the start of a recording rather
         * than a window out of the middle of it, and earlier clips are served before later ones.
         *
         * A clip trimmed to nothing is dropped. The `<|audio>` brackets [renderParts] put around
         * it stay, because they are already tokenised into the neighbouring text by the time this
         * runs and two positions do not justify a second tokenisation pass to reclaim.
         *
         * Returns [parts] itself when there is no audio, so a text turn is untouched by all of
         * this - the budget can only ever take positions away from a clip, never from the prompt.
         *
         * Pure, and `internal` rather than private, so the unit tests can show the trim actually
         * firing. A guard that cannot fire is worse than no guard, and this one is invisible from
         * outside. The caller does the logging: keeping `android.util.Log` out of here is what
         * lets it be tested on the JVM at all.
         */
        internal fun fitAudio(parts: List<Part>, budget: Int): List<Part> {
            if (parts.none { it is Part.Audio }) return parts
            var left = budget.coerceAtLeast(0)
            val out = ArrayList<Part>(parts.size)
            for (part in parts) {
                if (part !is Part.Audio) {
                    out.add(part)
                    continue
                }
                val want = part.positions
                val keep = want.coerceAtMost(left)
                left -= keep
                when {
                    keep == want -> out.add(part)
                    keep > 0 -> out.add(Part.Audio(part.soft.copyOf(keep * SOFT_TOKEN_WIDTH)))
                }
            }
            return out
        }

        /**
         * How many leading positions of [flat] the cache may keep from [prior].
         *
         * Zero for a multimodal prompt ([flat] null: its soft tokens cannot be compared
         * against recorded ids, so the turn re-feeds after a reset) and when there is no
         * record. Never the final token: its logits are the prediction the turn needs,
         * so it has to be fed through `stepGemma4` rather than sat in the cache.
         *
         * Pure and `internal`, like [fitAudio], so the unit tests can pin the multimodal
         * case on the JVM — a `Gemma4Handle` itself cannot be constructed there.
         */
        internal fun reuseLength(prior: IntArray?, flat: IntArray?): Int {
            if (prior == null || flat == null) return 0
            val ceiling = minOf(prior.size, flat.size - 1)
            var reused = 0
            while (reused < ceiling && prior[reused] == flat[reused]) reused++
            return reused
        }

        /** The decoder. Native checks its graph id, so a wrong file fails at load. */
        const val TEXT = "gemma4_text.maml"

        /** The two embedding tables, host-gathered. */
        const val EMBED = "gemma4_embed.maml"

        /** The GPU logits head (16 int8 chunks alone). Optional: native falls
         * back to the host head when it is absent, so old downloads without
         * it keep working — they just pay the ~2 s/token host SGEMV. */
        const val HEAD = "gemma4_head.maml"

        /** `scripts/ml/gemma4_tokenizer.py`'s output. */
        const val TOKENIZER = "gemma4_tokenizer.spm1"

        /** The files [inDirectory] needs, for a caller checking a download is complete. */
        val FILES: List<String> = listOf(TEXT, EMBED, TOKENIZER)

        /** The full set including the optional head, for a caller warming the download. */
        val FILES_WITH_HEAD: List<String> = listOf(TEXT, EMBED, HEAD, TOKENIZER)

        /** Positions the runtime offers. Mirrors `nets::gemma4::MAX_CONTEXT`. */
        const val MAX_CONTEXT = 16384

        /** Channels in one soft token, which is the decoder's `hidden_size`. */
        const val SOFT_TOKEN_WIDTH = 1536

        /**
         * The marker that opens an image, `boi_token` in the checkpoint's tokenizer config.
         *
         * The run of `<|image|>` placeholders the reference puts between this and [EOI_MARKER] is
         * **not** emitted here. Those exist to reserve positions for the tower's rows, and this
         * pushes the rows themselves - so spelling the placeholders as well would double every
         * image's cost in context and feed the model a run of embeddings it was never shown.
         */
        const val BOI_MARKER = "<|image>"

        /** The marker that closes an image, `eoi_token`. See [BOI_MARKER]. */
        const val EOI_MARKER = "<image|>"

        /**
         * The marker that opens a clip, `boa_token`, id 256000.
         *
         * Read off the tokenizer rather than assumed to mirror [BOI_MARKER]: the two families do
         * turn out to share a shape, `<|x>` opening and `<x|>` closing, but they interleave in
         * id order - image 255999, audio 256000, then `<|image|>` 258880, `<|audio|>` 258881,
         * `<image|>` 258882, `<audio|>` 258883 - so neither pair can be derived from the other.
         *
         * As with images, the `<|audio|>` placeholders the reference emits between these are
         * **not** written here: they exist to reserve positions for the tower's rows, and this
         * pushes the rows themselves.
         */
        const val BOA_MARKER = "<|audio>"

        /** The marker that closes a clip, `eoa_token`. See [BOA_MARKER]. */
        const val EOA_MARKER = "<audio|>"

        /**
         * Ids that end a reply, from the checkpoint's `generation_config.json`.
         *
         * Three, not one. `<eos>` is 1, but an instruction-tuned Gemma ends its reply with
         * `<turn|>` (106) and `<eos>` almost never appears - stopping only on 1 would let the
         * model run on emitting turn markers until the token budget stopped it instead.
         */
        val STOP = intArrayOf(1, 106, 50)
        private val EMPTY_FORBIDDEN = IntArray(0)

        /**
         * The markers [encodePrompt] honours, and which user text therefore cannot spell.
         *
         * Read off the checkpoint's `chat_template.jinja`, plus the image and audio brackets,
         * which are markers for the same reason the turn tags are: a user who could spell
         * [BOI_MARKER] could claim to have sent a picture.
         *
         * **Every marker [renderParts] emits must be in here.** A marker that is emitted but not
         * declared is encoded as literal characters instead of its own id, which is not an error
         * anywhere - the prompt still tokenises, the turn still runs, and the decoder simply
         * never sees the `boa` 256000 or `eoa` 258883 it was trained to bracket soft tokens
         * with. The audio pair was emitted for some hours before it was declared here.
         *
         * `internal` rather than private so `Gemma4MarkersTest` can enforce that coupling, which
         * nothing else does.
         */
        internal val MARKERS = arrayOf(
            "<bos>", "<eos>", "<|turn>", "<turn|>",
            "<|tool>", "<tool|>", "<|tool_call>", "<tool_call|>",
            "<|tool_response>", "<tool_response|>", "<|\"|>",
            BOI_MARKER, EOI_MARKER, BOA_MARKER, EOA_MARKER,
        )

        /**
         * A conversation as the prompt string Gemma was trained on.
         *
         * Ported from `chat_template.jinja` by rendering it and matching the output exactly.
         * The implementation lives in [renderGemma4Prompt]; this wrapper keeps existing
         * call sites working.
         */
        fun render(
            conversation: List<Turn>,
            system: String?,
            tools: List<ToolDeclaration> = emptyList(),
            continuation: String = "",
        ): String = renderGemma4Prompt(conversation, system, tools, continuation)

        /**
         * Tool declarations in the template's own syntax. Implemented in
         * [declareGemma4Tools]; this wrapper keeps existing call sites working.
         */
        fun declareTools(tools: List<ToolDeclaration>): String = declareGemma4Tools(tools)

        /**
         * The tool call in [reply], or null if there is not a complete one.
         * Implemented in [parseGemma4ToolCall]; this wrapper keeps existing call sites working.
         */
        fun parseToolCall(reply: String): ToolCall? = parseGemma4ToolCall(reply)

        /** A tool's result, in the shape the model expects to read back. */
        fun renderToolResponse(name: String, value: String): String =
            renderGemma4ToolResponse(name, value)

        /** Gemma's value delimiter, which is a token rather than a quotation mark. */
        private const val QUOTE = "<|\"|>"

        private fun quoted(value: String): String = QUOTE + value + QUOTE

        /**
         * The model in a folder on disk, which is the only place it lives.
         *
         * Construction never throws: a missing file or an unsupported device leaves
         * [isAvailable] false and the assistant simply off.
         */
        fun inDirectory(directory: File): Gemma4Handle = Gemma4Handle(directory)

        // Native handle construction (create, fd close, cache budget) lives in Gemma4Prefix.kt.
        private fun create(directory: File): Long = createGemma4Handle(directory)

        /** The baked prefix cache, beside the weights. Optional. */
        const val PREFIX_CACHE = "gemma4_prefix.kv"

        /** `GKV1` + positions + stride + a 32-byte digest. */
        internal const val HEADER = 4 + 4 + 4 + 32

        internal fun readInt(bytes: ByteArray, at: Int): Int =
            (bytes[at].toInt() and BYTE_MASK) or
                ((bytes[at + 1].toInt() and BYTE_MASK) shl BYTE_SHIFT_1) or
                ((bytes[at + 2].toInt() and BYTE_MASK) shl BYTE_SHIFT_2) or
                ((bytes[at + BYTE_OFFSET_3].toInt() and BYTE_MASK) shl BYTE_SHIFT_3)

        private const val BYTE_MASK = 0xFF
        private const val BYTE_SHIFT_1 = 8
        private const val BYTE_SHIFT_2 = 16
        private const val BYTE_SHIFT_3 = 24
        private const val BYTE_OFFSET_3 = 3

        /**
         * The digest `bake_gemma4_prefix` writes: FNV-1a over the token bytes, four times with
         * different seeds to fill 32 bytes.
         */
        internal fun digest(tokens: IntArray): ByteArray = gemma4PrefixDigest(tokens)
    }
}
