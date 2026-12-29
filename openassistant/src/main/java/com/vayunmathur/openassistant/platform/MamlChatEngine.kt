package com.vayunmathur.openassistant.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ml.DecodeDiagnostics
import com.vayunmathur.library.ml.Gemma4AudioHandle
import com.vayunmathur.library.ml.Gemma4Handle
import com.vayunmathur.library.ml.Gemma4VisionHandle
import com.vayunmathur.library.ml.Sampling
import com.vayunmathur.library.ml.shortFiles
import com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS
import com.vayunmathur.openassistant.domain.ChatGenerator
import com.vayunmathur.openassistant.domain.ParsedToolCall
import com.vayunmathur.openassistant.domain.RuntimeContext
import com.vayunmathur.openassistant.domain.ToolCallNormalizer
import com.vayunmathur.openassistant.domain.ToolLoopOutcome
import com.vayunmathur.openassistant.domain.ToolPromptFormat
import com.vayunmathur.openassistant.domain.ToolPromptFormatter
import com.vayunmathur.openassistant.domain.ToolResultFallback
import com.vayunmathur.openassistant.domain.TtftTiming
import com.vayunmathur.openassistant.domain.containsDegenerateUnusedTokens
import com.vayunmathur.openassistant.domain.decodeWavMono16k
import com.vayunmathur.openassistant.domain.fitConversation
import com.vayunmathur.openassistant.domain.prefixHeader
import com.vayunmathur.openassistant.domain.runToolLoop
import com.vayunmathur.openassistant.domain.stripToolMarkup
import com.vayunmathur.openassistant.domain.withA2uiBlock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gemma 4 on the maml runtime, replacing LiteRT-LM's Engine/Conversation.
 *
 * The handles are not thread-safe, so every JNI call runs on one dedicated thread and a
 * [Mutex] covers each model call (setup, each generation round, extraction). It is NOT
 * held across tool execution: a turn waiting on a web fetch or an IPC tool must not stop
 * another conversation from generating. Correctness across interleaved turns comes from
 * [Gemma4Handle.generate] re-feeding the whole prompt each round - the shared-cache reuse
 * is only an optimisation and simply misses after another conversation ran. The vision
 * and audio towers load on first use and close after [TOWER_IDLE_MILLIS] without one.
 */
open class MamlChatEngine(
    private val modelDir: File,
) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "maml-engine") }
    private val engineThread = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val closed = AtomicBoolean(false)

    private var handle: TextModel? = null

    /**
     * Behavior-preserving test seam: production opens the real Gemma4 handle
     * via [openRealTextModel]; tests inject a Kotlin fake because the native
     * model cannot load on the JVM. Null factory result means unavailable,
     * with the second element carrying the load error to surface.
     */
    internal var textModelOpener: ((File) -> Pair<TextModel?, String?>)? = null

    /**
     * Behavior-preserving test seam for the vision tower: production leaves
     * this null and encodes through [Gemma4VisionHandle]; tests substitute a
     * fake encoder because the tower cannot load on the JVM. A null result
     * drops that image, like a failed encode does in production.
     */
    internal var imageEncoder: ((String) -> FloatArray?)? = null

    /**
     * Behavior-preserving test seam for one tower encode at a given soft-token
     * budget: production leaves this null and encodes through
     * [Gemma4VisionHandle]; tests substitute a fake because the tower cannot
     * load on the JVM. A null result means that budget failed, like a failed
     * encode in production.
     */
    internal var towerEncoder: ((Bitmap, Int) -> FloatArray?)? = null

    /** Behavior-preserving test seam for the current date injected into chat context. */
    internal var todayProvider: () -> LocalDate = { LocalDate.now() }

    /** The text-generation surface [MamlChatEngine] needs from the model. */
    internal interface TextModel {
        val available: Boolean

        fun loadPrefix(prefix: String): Boolean

        fun positionsFor(
            conversation: List<Gemma4Handle.Turn>,
            system: String?,
            tools: List<Gemma4Handle.ToolDeclaration>,
            limit: Int,
        ): Int

        fun generate(
            conversation: List<Gemma4Handle.Turn>,
            system: String?,
            tools: List<Gemma4Handle.ToolDeclaration>,
            limit: Int,
            continuation: String,
            sampling: Sampling,
            onToken: (String) -> Boolean,
        ): String?

        fun lastDecodeDiagnostics(): DecodeDiagnostics? = null

        fun disableIntDot(): Boolean = false

        fun reset() {}

        fun close()
    }

    private fun openRealTextModel(dir: File): Pair<TextModel?, String?> {
        val opened = Gemma4Handle.inDirectory(dir)
        if (!opened.isAvailable) {
            val short =
                shortFiles(dir)
                    .takeIf { it.isNotEmpty() }
                    ?.let { "short files: ${it.joinToString()}" }
            val error = listOfNotNull(short, opened.loadError).joinToString("; ")
            opened.close()
            return null to error
        }
        return RealTextModel(opened) to null
    }

    // Bounded vision-encode cache: a kept photo used to be re-encoded by the
    // vision tower on every turn of its conversation. Soft tokens are
    // 280 x 1536 floats (~1.7 MB) per photo, so the cache holds at most
    // MAX_CACHED_IMAGES entries (~7 MB) and evicts least-recently-used.
    private val imageCache =
        object : LinkedHashMap<String, FloatArray>(MAX_CACHED_IMAGES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?): Boolean =
                size > MAX_CACHED_IMAGES
        }

    private fun imageCacheKey(path: String): String {
        val file = File(path)
        return if (file.isFile) "$path|${file.length()}|${file.lastModified()}" else path
    }

    private var vision: Gemma4VisionHandle? = null
    private var audio: Gemma4AudioHandle? = null
    private var towerIdleJob: Job? = null
    private var prefixKey: Int? = null
    private var bypassBakedPrefix: Boolean = false

    // Declared-tools string for the last tool set seen: building it walks
    // all 78 declarations (sorting each parameter list), and it only changes
    // when the tool set or the system prompt does, so it is built once and
    // reused across turns instead of on every send.
    private var declaredCache: Pair<Int, String>? = null

    /** TTFT marks for the turn in flight; read by tests, logged per turn. */
    internal var lastTiming: TtftTiming? = null
        private set

    private suspend fun <T> onEngineThread(
        fallback: T,
        block: () -> T,
    ): T {
        if (closed.get()) return fallback
        return try {
            withContext(engineThread) {
                if (closed.get()) fallback else block()
            }
        } catch (_: RejectedExecutionException) {
            fallback
        }
    }

    /** Loads the model if needed; false when it cannot come up. */
    open suspend fun load(): Boolean = mutex.withLock { onEngineThread(false) { model() != null } }

    /**
     * Prepares the fixed system header off the send path, at service
     * pre-warm: loads the model, then seeds the prefix.
     *
     * Seeding first tries the baked `gemma4_prefix.kv`, which ships in the
     * model download set. When no baked cache matches (a custom system
     * prompt, or a header that changed after the bake), seeding
     * instead pre-fills the header with a one-token warm generation: the
     * native KV cache keeps the shared header positions, and the first real
     * turn's prompt reuses exactly that prefix (see Gemma4Handle's shared
     * cache reuse), feeding only its own user turn. The header prefill -
     * ~1,870 positions at the baked tool count, more at today's 78 tools,
     * measured at ~14 s for 1,870 positions on a Tensor G4 in the bake
     * tool's notes - is paid at app start instead of on the first send.
     * Warm-up failure is never fatal: the turn simply prefills then.
     */
    open suspend fun preparePrefix(
        system: String,
        tools: List<Gemma4Handle.ToolDeclaration>,
    ) {
        mutex.withLock {
            onEngineThread(Unit) {
                val model = model() ?: return@onEngineThread
                seedPrefix(model, system, tools, warmIfNoBaked = true)
            }
        }
    }

    /** Why the last load failed, for the error the user sees. Null when loaded. */
    open suspend fun loadError(): String? = mutex.withLock { lastLoadError }

    open suspend fun chat(
        request: ChatRequest,
        tools: AssistantTools,
        onText: (String) -> Boolean,
    ): ChatResult {
        val timing = TtftTiming { System.currentTimeMillis() }
        timing.markSend()
        lastTiming = timing
        // A stashed render_ui card belongs to the turn that produced it: the loop
        // below either consumes it into that turn's reply (Finished) or discards it
        // on every other outcome. Discarding here too keeps a card stashed outside
        // a finishing turn (e.g. by a confirmed tool whose follow-up turn then
        // cannot run) from being attached to an unrelated later reply.
        val (effectiveSystem, declarations, activeToolNames) =
            when (request.toolPromptFormat) {
                ToolPromptFormat.LEGACY_GEMMA4 ->
                    Triple(
                        request.system,
                        tools.declarations,
                        tools.declarations.map { it.name },
                    )
                ToolPromptFormat.COMPACT, ToolPromptFormat.COMPACT_ROUTED -> {
                    val formatted =
                        ToolPromptFormatter.buildHeader(
                            system = request.system,
                            specs = ASSISTANT_TOOL_SPECS,
                            format = request.toolPromptFormat,
                            query = request.userText,
                        )
                    Triple(
                        request.system + formatted.declaredTools,
                        emptyList(),
                        formatted.selectedSpecs.map { it.name },
                    )
                }
            }
        val runtimeDate = if (RuntimeContext.appliesToTools(activeToolNames)) todayProvider() else null
        val userMessages =
            buildList {
                add(request.userText)
                for (i in request.history.indices.reversed()) {
                    val turn = request.history[i]
                    if (turn.fromUser) add(turn.text)
                }
            }
        // Setup under the lock, on the engine thread: loading the model,
        // encoding kept photos with the vision tower and measuring the
        // prompt all touch handles that are not thread-safe.
        val prepared =
            mutex.withLock {
                val model =
                    onEngineThread(null) { model() } ?: run {
                        tools.consumePendingRenderUi()
                        return ChatResult.Unavailable
                    }
                val turns =
                    onEngineThread(null) {
                        val builtHistory = request.history.map { historyTurn(it) }
                        currentTurn(request) to builtHistory
                    } ?: run {
                        tools.consumePendingRenderUi()
                        return ChatResult.Unavailable
                    }
                val (current, history) = turns
                val conversation =
                    onEngineThread(null) {
                        seedPrefix(model, effectiveSystem, declarations)
                        val ceiling = Gemma4Handle.promptCeiling(CHAT_REPLY_LIMIT)
                        fitConversation(history, current, { it.role == Gemma4Handle.Role.USER }) { candidate ->
                            val withContext = withRuntimeContext(candidate, runtimeDate)
                            model.positionsFor(withContext, effectiveSystem, declarations, CHAT_REPLY_LIMIT) <= ceiling
                        }?.let { withRuntimeContext(it, runtimeDate) }
                    } ?: run {
                        tools.consumePendingRenderUi()
                        return if (closed.get()) ChatResult.Unavailable else ChatResult.TooLong
                    }
                Triple(model, conversation, history)
            }
        timing.markEngineReady()
        val (model, conversation, history) = prepared
        if (conversation.size < history.size + 1) {
            Log.status(TAG, "dropped ${history.size + 1 - conversation.size} oldest turns to fit")
        }
        val sampling = Sampling.Chat.copy(seed = System.nanoTime())
        val generator =
            ChatGenerator { continuation, onRaw ->
                // One model round under the lock; tool execution between rounds
                // (below) runs unlocked so other turns can generate meanwhile.
                timing.markPrefillStart()
                mutex.withLock {
                    onEngineThread(null) {
                        model.generate(
                            conversation,
                            effectiveSystem,
                            declarations,
                            CHAT_REPLY_LIMIT,
                            continuation,
                            sampling,
                        ) { raw ->
                            // First raw token of the turn: the prefill paid for
                            // above plus one decode step produced it.
                            timing.markFirstToken()
                            onRaw(raw)
                        }
                    }
                }
            }
        val outcome =
            runToolLoop(
                generator = generator,
                parseCall = { reply ->
                    Gemma4Handle.parseToolCall(reply)?.let {
                        ToolCallNormalizer.normalizeToolCall(ParsedToolCall(it.name, it.arguments), userMessages)
                    }
                },
                executeTool = { call ->
                    // Emit progress the moment a tool starts, not when its
                    // whole round-trip returns: a web search can sit on
                    // socket timeouts for most of a minute, and without this
                    // the first visible feedback waited for the tool result
                    // plus the next generation round. The next generated
                    // token overwrites this with the cumulative reply text.
                    onText(toolProgressLabel(call.name))
                    withContext(
                        Dispatchers.IO +
                            com.vayunmathur.openassistant.util.ConversationTitleRouter.contextElement(
                                request.conversationId,
                            ),
                    ) {
                        tools.invoke(call)
                    }.also {
                        Log.status(TAG, "tool ${call.name} -> ${it.take(LOG_CHARS)}")
                    }
                },
                renderToolResponse = Gemma4Handle::renderToolResponse,
                pendingFor = { call -> tools.createPending(call) },
                onVisible = onText,
            )
        Log.status(TAG, timing.summary())
        return when (outcome) {
            is ToolLoopOutcome.Finished -> {
                // A render_ui call stashed its envelope on the tools (it cannot write
                // the DB); append it as an a2ui fence so storeReply/splitA2ui persists
                // it on this assistant message.
                val pendingUi = tools.consumePendingRenderUi()
                val text = if (pendingUi != null) withA2uiBlock(outcome.text, pendingUi) else outcome.text
                val degenerate = containsDegenerateUnusedTokens(text)
                if (text.isNotBlank() && !degenerate) {
                    ChatResult.Reply(text, halted = false)
                } else {
                    val toolFallback = ToolResultFallback.format(outcome.executedTools)
                    if (toolFallback != null) {
                        Log.status(TAG, "post-tool reply blank/degenerate; formatting executed tool result directly")
                        val fallbackText =
                            if (pendingUi != null) withA2uiBlock(toolFallback, pendingUi) else toolFallback
                        onText(toolFallback)
                        ChatResult.Reply(fallbackText, halted = false)
                    } else {
                        if (degenerate) {
                            Log.status(TAG, "degenerate <unused> output detected; retrying cleanly")
                        }
                        recoverBlankReply(
                            model,
                            conversation,
                            request.system,
                            onText,
                            forceDisableAccelerators = degenerate,
                        )
                    }
                }
            }
            is ToolLoopOutcome.Halted -> {
                tools.consumePendingRenderUi()
                ChatResult.Reply(outcome.text, halted = true)
            }
            is ToolLoopOutcome.Failed -> {
                tools.consumePendingRenderUi()
                val diag = mutex.withLock { onEngineThread(null) { model.lastDecodeDiagnostics() } }
                if (diag?.nonFiniteLogits == true) {
                    recoverBlankReply(
                        model,
                        conversation,
                        request.system,
                        onText,
                        forceDisableAccelerators = true,
                    )
                } else {
                    ChatResult.Unavailable
                }
            }
            is ToolLoopOutcome.PendingConfirmation -> {
                // The confirmation card replaces any card this turn rendered;
                // keeping the stash would attach it to the follow-up reply.
                tools.consumePendingRenderUi()
                ChatResult.Pending(
                    pendingId = outcome.pendingId,
                    summary = tools.pendingById(outcome.pendingId)?.summary ?: outcome.callName,
                    text = outcome.text,
                )
            }
        }
    }

    /**
     * Plain-text fallback when the tool-enabled loop finished with no visible prose (e.g.
     * exhausted tool rounds, emitted an unclosed tool call, or returned only stripped markup).
     * Retries once greedily without tool declarations so the model answers directly in text
     * rather than surfacing "Error: Empty reply."
     */
    private suspend fun recoverBlankReply(
        model: TextModel,
        conversation: List<Gemma4Handle.Turn>,
        system: String,
        onText: (String) -> Boolean,
        forceDisableAccelerators: Boolean = false,
    ): ChatResult {
        Log.status(TAG, "tool-enabled turn produced no visible text; retrying once without tools")
        var halted = false
        var initialDiag: DecodeDiagnostics? = null
        val reply =
            mutex.withLock {
                onEngineThread(null) {
                    val diag = model.lastDecodeDiagnostics()
                    initialDiag = diag
                    prefixKey = null
                    val shouldFallback =
                        forceDisableAccelerators ||
                            diag?.nonFiniteLogits == true ||
                            diag?.bakedPrefix == true ||
                            diag?.intDot == true
                    if (shouldFallback) {
                        Log.status(
                            TAG,
                            "retrying cleanly without baked prefix or int8_dot " +
                                "(${diag?.compactSummary() ?: "forced"})",
                        )
                        bypassBakedPrefix = true
                        model.disableIntDot()
                        model.reset()
                    }
                    model.generate(
                        conversation,
                        system,
                        emptyList(),
                        CHAT_REPLY_LIMIT,
                        "",
                        Sampling.Greedy,
                    ) { raw ->
                        val visible = stripToolMarkup(raw)
                        if (!onText(visible)) {
                            halted = true
                            false
                        } else {
                            true
                        }
                    }
                }
            } ?: return ChatResult.Unavailable
        val clean = stripToolMarkup(reply, streaming = false)
        if (clean.isNotBlank() && !containsDegenerateUnusedTokens(clean)) {
            return ChatResult.Reply(clean, halted = halted)
        }
        val finalDiag =
            mutex.withLock {
                onEngineThread(initialDiag) { model.lastDecodeDiagnostics() ?: initialDiag }
            }
        return ChatResult.Reply("", halted = halted, diagnostic = finalDiag?.compactSummary())
    }

    /** Single-turn structured extraction: greedy, no tools, no history. Null when unavailable. */
    open suspend fun extract(
        system: String,
        userText: String,
        imagePaths: List<String>,
        onText: (String) -> Boolean,
    ): String? =
        mutex.withLock {
            onEngineThread(null) {
                val model = model() ?: return@onEngineThread null
                val turn = currentTurn(ChatRequest(system, emptyList(), userText, imagePaths))
                model.generate(listOf(turn), system, emptyList(), EXTRACT_REPLY_LIMIT, "", Sampling.Greedy, onText)
            }
        }

    private fun model(): TextModel? {
        handle?.takeIf { it.available }?.let { return it }
        handle?.close()
        // Carry the cause here so the failure the user sees says *which*
        // file broke, not just that the directory did not load (#901's
        // undifferentiated error): short-file sizes first, then whatever
        // native logged (already in logcat) via the handle's report.
        val (opened, error) = (textModelOpener ?: { dir -> openRealTextModel(dir) })(modelDir)
        if (opened == null) {
            handle = null
            lastLoadError = error
            return null
        }
        handle = opened
        lastLoadError = null
        prefixKey = null
        return opened
    }

    /**
     * Why the last [model] attempt failed, for the error the user sees.
     * Null when the model is up or no load has been attempted yet.
     */
    var lastLoadError: String? = null
        private set

    /** Declared-tools string for [tools], built once per distinct tool set. */
    private fun declaredFor(tools: List<Gemma4Handle.ToolDeclaration>): String {
        val key = tools.hashCode()
        declaredCache?.takeIf { it.first == key }?.let { return it.second }
        val declared = Gemma4Handle.declareTools(tools)
        declaredCache = key to declared
        return declared
    }

    private fun seedPrefix(
        model: TextModel,
        system: String,
        tools: List<Gemma4Handle.ToolDeclaration>,
        warmIfNoBaked: Boolean = false,
    ) {
        val declared = declaredFor(tools)
        val key = (system + "\u0000" + declared).hashCode()
        if (key == prefixKey) return
        prefixKey = key
        if (!bypassBakedPrefix && model.loadPrefix(prefixHeader(system, declared))) return
        Log.status(TAG, "no matching baked prefix; the system block will be prefilled")
        if (!warmIfNoBaked) return
        // No baked cache on this device: pay the header prefill now, at
        // pre-warm, instead of inside the first send. One greedy token is
        // enough - generation prefills the whole prompt (header + warm
        // turn) into the KV cache, and the next turn reuses the header
        // prefix of it, feeding only what diverges after it.
        runCatching {
            model.generate(
                listOf(Gemma4Handle.Turn(Gemma4Handle.Role.USER, WARM_TURN_TEXT)),
                system,
                tools,
                WARM_REPLY_LIMIT,
                "",
                Sampling.Greedy,
            ) { false }
        }.onFailure { Log.status(TAG, "prefix warm-up failed; first turn will prefill: $it") }
    }

    /** Prepends [RuntimeContext] once to the first user turn in [turns], when [date] is non-null. */
    private fun withRuntimeContext(
        turns: List<Gemma4Handle.Turn>,
        date: LocalDate?,
    ): List<Gemma4Handle.Turn> {
        if (date == null) return turns
        val firstUser = turns.indexOfFirst { it.role == Gemma4Handle.Role.USER }
        if (firstUser < 0) return turns
        val target = turns[firstUser]
        val prefixed = RuntimeContext.prependToUserTurn(target.text, date)
        if (prefixed == target.text) return turns
        return turns.mapIndexed { index, turn ->
            if (index == firstUser) turn.copy(text = prefixed) else turn
        }
    }

    private fun currentTurn(request: ChatRequest): Gemma4Handle.Turn {
        val images = if (request.imagePaths.isEmpty()) emptyList() else encodeImages(request.imagePaths)
        val clips = request.audioPath?.let { encodeAudio(it) }?.let { listOf(it) } ?: emptyList()
        if (request.imagePaths.isNotEmpty() || request.audioPath != null) scheduleTowerUnload()
        return Gemma4Handle.Turn(Gemma4Handle.Role.USER, request.userText, images, clips)
    }

    /** A stored turn as the model sees it, attached photos encoded as vision inputs. */
    private fun historyTurn(turn: HistoryTurn): Gemma4Handle.Turn {
        val images = if (turn.imagePaths.isEmpty()) emptyList() else encodeImages(turn.imagePaths)
        if (turn.imagePaths.isNotEmpty()) scheduleTowerUnload()
        return Gemma4Handle.Turn(
            if (turn.fromUser) Gemma4Handle.Role.USER else Gemma4Handle.Role.MODEL,
            turn.text,
            images,
        )
    }

    private fun encodeImages(paths: List<String>): List<FloatArray> {
        return paths.mapNotNull { path ->
            val key = imageCacheKey(path)
            synchronized(imageCache) { imageCache[key] }?.let { return@mapNotNull it }
            val encoded = encodeImageUncached(path) ?: return@mapNotNull null
            synchronized(imageCache) { imageCache[key] = encoded }
            encoded
        }
    }

    private fun encodeImageUncached(path: String): FloatArray? {
        imageEncoder?.let { encode -> return encode(path) }
        val bitmap =
            decodeDownscaled(path) ?: run {
                Log.status(TAG, "cannot decode $path; dropping the attached photo")
                return null
            }
        // One attempt at the reference budget was the whole story: the
        // tower's scratch cost is quadratic in the budget, so an encode that
        // fails at 280 soft tokens on a device often succeeds at 140 or 70 —
        // but the null came back here and the photo was dropped without a
        // word, so the model answered as if none had been sent and asked
        // for one, on every retry (#929). Walk the accepted budgets down
        // before giving up, and log whichever way it ends.
        try {
            towerEncoder?.let { encode -> return encodeWithBudgetFallback(path) { encode(bitmap, it) } }
            val existingVision = vision
            val tower =
                if (existingVision != null && existingVision.isAvailable) {
                    existingVision
                } else {
                    existingVision?.close()
                    Gemma4VisionHandle.inDirectory(modelDir).also { vision = it }
                }
            if (!tower.isAvailable) {
                tower.close()
                vision = null
                Log.status(TAG, "vision tower unavailable; dropping image $path")
                return null
            }
            return encodeWithBudgetFallback(path) { tower.encode(bitmap, it) }
        } finally {
            bitmap.recycle()
        }
    }

    /** [encode] at each of [IMAGE_ENCODE_BUDGETS] in turn; the first success wins, null when all fail. */
    private fun encodeWithBudgetFallback(
        path: String,
        encode: (Int) -> FloatArray?,
    ): FloatArray? {
        for (budget in IMAGE_ENCODE_BUDGETS) {
            val encoded = encode(budget) ?: continue
            if (budget != IMAGE_ENCODE_BUDGETS.first()) {
                Log.status(TAG, "vision tower encoded $path at $budget soft tokens after a larger budget failed")
            }
            return encoded
        }
        Log.status(TAG, "vision tower could not encode $path at any budget; dropping the attached photo")
        return null
    }

    /** Cached photo count, for tests. */
    internal fun cachedImageCount(): Int = synchronized(imageCache) { imageCache.size }

    private fun encodeAudio(path: String): FloatArray? {
        val file = File(path)
        if (!file.isFile) return null
        val samples = runCatching { decodeWavMono16k(file.readBytes()) }.getOrNull()
        if (samples == null) {
            Log.status(TAG, "$path is not 16 kHz mono 16-bit PCM")
            return null
        }
        val existingAudio = audio
        val tower =
            if (existingAudio != null && existingAudio.isAvailable) {
                existingAudio
            } else {
                existingAudio?.close()
                Gemma4AudioHandle.inDirectory(modelDir).also { audio = it }
            }
        if (!tower.isAvailable) {
            tower.close()
            audio = null
            Log.status(TAG, "audio tower unavailable; dropping the clip")
            return null
        }
        return tower.encode(samples)
    }

    private fun scheduleTowerUnload() {
        towerIdleJob?.cancel()
        towerIdleJob =
            scope.launch {
                delay(TOWER_IDLE_MILLIS)
                mutex.withLock {
                    onEngineThread(Unit) {
                        vision?.close()
                        vision = null
                        audio?.close()
                        audio = null
                    }
                }
            }
    }

    /**
     * Closes native handles and waits (bounded by [CLOSE_AWAIT_MILLIS]) for the dedicated engine
     * thread to finish tearing them down before a retry allocates a replacement engine and VRAM.
     */
    open suspend fun closeAndAwait() {
        close()
        if (executor.isShutdown) {
            withContext(Dispatchers.IO) {
                runCatching { executor.awaitTermination(CLOSE_AWAIT_MILLIS, TimeUnit.MILLISECONDS) }
            }
        }
    }

    open override fun close() {
        if (!closed.compareAndSet(false, true)) return
        scope.cancel()
        try {
            executor.execute {
                vision?.close()
                audio?.close()
                handle?.close()
                vision = null
                audio = null
                handle = null
            }
        } catch (_: RejectedExecutionException) {
            // Executor already shut down.
        }
        executor.shutdown()
    }

    internal companion object {
        /** Short progress line shown while [toolName] executes, before its result streams back. */
        internal fun toolProgressLabel(toolName: String): String =
            when (toolName) {
                "web_search" -> "Searching the web…"
                "web_read", "web_read_result" -> "Reading a page…"
                "get_memories" -> "Checking memory…"
                else -> "Using a tool…"
            }

        const val TAG = "MamlChatEngine"

        /** Throwaway user turn whose only job is to prefill the header at pre-warm. */
        const val WARM_TURN_TEXT = "Hello."

        /** Warm-up needs the prefill, not a reply: a single-token budget. */
        const val WARM_REPLY_LIMIT = 1
        const val CHAT_REPLY_LIMIT = 1024
        const val EXTRACT_REPLY_LIMIT = 1024
        const val TOWER_IDLE_MILLIS = 3 * 60_000L
        const val CLOSE_AWAIT_MILLIS = 5_000L
        const val MAX_IMAGE_SIDE = 1024
        const val LOG_CHARS = 120
        const val MAX_CACHED_IMAGES = 4

        /**
         * Budgets one photo encode walks down, largest first: the reference
         * default, then every smaller budget the tower accepts. A smaller
         * budget is a coarser picture, never a missing one.
         */
        internal val IMAGE_ENCODE_BUDGETS: List<Int> =
            Gemma4VisionHandle.SOFT_TOKEN_BUDGETS
                .filter { it <= Gemma4VisionHandle.SOFT_TOKENS_DEFAULT }
                .sortedDescending()

        internal fun decodeDownscaled(path: String): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                Log.status(TAG, "cannot decode $path")
                return null
            }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_IMAGE_SIDE) sample *= 2
            val options =
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            return runCatching { BitmapFactory.decodeFile(path, options) }.getOrNull()
        }
    }
}
