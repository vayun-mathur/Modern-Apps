@file:SuppressLint("PackageStructure")

package com.vayunmathur.openassistant.util

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ResultReceiver
import com.vayunmathur.library.log.Log
import androidx.core.content.IntentCompat
import com.vayunmathur.library.util.SecureResultReceiver
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.downloadservice.ModelUrls
import com.vayunmathur.openassistant.platform.AssistantTools
import com.vayunmathur.openassistant.service.WearInferenceRunner
import com.vayunmathur.openassistant.service.startInferenceForegroundTask
import com.vayunmathur.openassistant.platform.AssistantCatalog
import com.vayunmathur.openassistant.platform.ChatRequest
import com.vayunmathur.openassistant.platform.ChatResult
import com.vayunmathur.openassistant.platform.HistoryTurn
import com.vayunmathur.openassistant.platform.MamlChatEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.time.Clock
import com.vayunmathur.openassistant.data.AuditRecord
import com.vayunmathur.openassistant.data.AuditRecordDao
import com.vayunmathur.openassistant.data.ConversationDao
import com.vayunmathur.openassistant.data.MemoryDao
import com.vayunmathur.openassistant.data.MessageDao
import com.vayunmathur.openassistant.data.PendingToolCallDao
import com.vayunmathur.openassistant.data.PendingToolCallEntity
import com.vayunmathur.openassistant.domain.ParsedToolCall
import com.vayunmathur.openassistant.domain.historyForCurrentTurn
import com.vayunmathur.openassistant.domain.PendingToolCall
import com.vayunmathur.openassistant.domain.redactedArgsSummary
import com.vayunmathur.openassistant.platform.A2uiTemplates
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.vayunmathur.openassistant.data.Message as DbMessage
import com.vayunmathur.openassistant.data.OpenAssistantRepository
import com.vayunmathur.openassistant.R
import com.vayunmathur.library.ml.GEMMA4_EXPECTED_BYTES
import com.vayunmathur.library.ml.Gemma4Handle
import com.vayunmathur.openassistant.domain.modelLoadException
import com.vayunmathur.openassistant.domain.hostCancelId
import com.vayunmathur.openassistant.domain.hostConfirmId
import com.vayunmathur.openassistant.domain.hostSendMsgJson
import com.vayunmathur.openassistant.domain.splitA2ui
import com.vayunmathur.openassistant.domain.withA2uiBlock
import kotlinx.coroutines.channels.Channel
import com.vayunmathur.openassistant.domain.JsonSchemaValidator
import com.vayunmathur.openassistant.domain.JsonExtractor
import com.vayunmathur.openassistant.domain.TtftTiming
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.withTimeoutOrNull
import com.vayunmathur.openassistant.domain.ReplyStreamBuffer
import com.vayunmathur.openassistant.domain.TurnGate
import com.vayunmathur.openassistant.domain.applyStreamChunks
import com.vayunmathur.openassistant.platform.copyUriToFile

/** Inference Service: a service implementation for inference service. */
// This class's fully-qualified name (com.vayunmathur.openassistant.util.InferenceService) is a
// cross-app IPC contract: sdk/openassistant and email start this service by that exact component
// name, including in already-released builds, so it cannot move to service/ without breaking them.
class InferenceService : Service() {

    /** Shared constants and helpers for InferenceService. */
    companion object {
        var newTitle: String? = null
        var halt: Boolean = false

        /** DataStore key holding the user-editable chat system prompt. */
        const val KEY_SYSTEM_PROMPT = "system_prompt"
        private const val RESULT_ERROR_CODE = -1
        private const val RESULT_OK_CODE = 0

        /**
         * Boolean intent extra marking a watch-originated spoken query:
         * with a RECEIVER and no schema, the request runs the tool-enabled
         * chat engine and answers with plain text (`text_result`) instead
         * of structured extraction. Additive: older senders never set it,
         * and the pre-existing receiver-without-schema error is unchanged
         * for everyone else.
         */
        const val EXTRA_WEAR_QUERY = "wear_query"
        private const val STANDARD_INFERENCE_TIMEOUT_MILLIS = 300_000L

        /**
         * Per-request budget for a cross-app (intent) inference. This was
         * 45 s while the SDK waited 60 s and a vision encode plus up to
         * 1,024 greedy generation tokens on device routinely takes longer
         * than both, so healthy extractions were cut off mid-generation.
         * It now matches the chat budget above; the SDK default (330 s in
         * sdk:openassistant) sits above it so this timeout's error reply is
         * what callers normally see. The budget covers the whole job —
         * queue wait, engine initialisation and generation — enforced by
         * [executeIntentInference] plus a watchdog in the job loop, so an
         * intent request always ends in a result or an explicit error.
         */
        private const val INTENT_INFERENCE_TIMEOUT_MILLIS = STANDARD_INFERENCE_TIMEOUT_MILLIS
        private const val INTENT_QUEUE_TTL_MILLIS = 45000L
        private const val DB_WRITE_INTERVAL_MILLIS = 100L
        private const val AUDIT_OUTCOME_CHARS = 200
        private const val INTENT_GATE_KEY = "intent"

        /** The system prompt used when the user has not set a custom one. */
        val DEFAULT_SYSTEM_PROMPT: String = DEFAULT_SYSTEM_PROMPT_TEXT
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val standardQueue = Channel<InferenceJob.Standard>(Channel.UNLIMITED)
    private val intentQueue = Channel<InferenceJob.Intent>(Channel.UNLIMITED)
    private val wearQueue = Channel<InferenceJob.Wear>(Channel.UNLIMITED)

    private var engine: MamlChatEngine? = null
    private val engineLock = Mutex()

    // Behavior-preserving test seams: production always uses the defaults
    // (real MamlChatEngine, repository DAOs, wall clock); tests substitute
    // fakes because the native engine and SQLCipher cannot load on the JVM.
    internal var engineFactory: (File) -> MamlChatEngine = { dir -> MamlChatEngine(dir) }
    internal var conversationDaoOverride: ConversationDao? = null
    internal var messageDaoOverride: MessageDao? = null
    internal var memoryDaoOverride: MemoryDao? = null
    internal var pendingDaoOverride: PendingToolCallDao? = null
    internal var auditDaoOverride: AuditRecordDao? = null
    internal var nowMillis: () -> Long = { System.currentTimeMillis() }

    /**
     * Terminal guard for a standard chat turn. The intent path has always had
     * a 45 s bound; the chat path had none, so a hung generation (or a tool
     * round-trip that never returns) left the "..." placeholder on screen
     * forever. Tests shorten this; production keeps a generous bound so a
     * slow-but-live reply still completes.
     */
    internal var standardInferenceTimeoutMillis: Long = STANDARD_INFERENCE_TIMEOUT_MILLIS

    /** Same seam for the cross-app intent budget; production uses [INTENT_INFERENCE_TIMEOUT_MILLIS]. */
    internal var intentInferenceTimeoutMillis: Long = INTENT_INFERENCE_TIMEOUT_MILLIS

    // Bounded turn concurrency (see TurnGate): jobs live in the service, never a screen scope.
    internal val turnGate = TurnGate()
    private val tools by lazy { AssistantTools(applicationContext, memoryDao) }

    private val repository by lazy { OpenAssistantRepository.get(applicationContext) }
    private val conversationDao get() = conversationDaoOverride ?: repository.conversationDaoRef
    private val messageDao get() = messageDaoOverride ?: repository.messageDaoRef

    private val store: MessageStore get() = MessageStore(messageDao, conversationDao)
    private val memoryDao get() = memoryDaoOverride ?: repository.memoryDaoRef
    private val pendingDao: PendingToolCallDao?
        get() = pendingDaoOverride ?: runCatching { repository.pendingToolCallDaoRef }.getOrNull()
    private val auditDao: AuditRecordDao?
        get() = auditDaoOverride ?: runCatching { repository.auditRecordDaoRef }.getOrNull()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startInferenceForegroundTask()
        serviceScope.launch {
            try {
                ensureEngineInitialized()
            } catch (expected: Exception) {
                Log.error("InferenceService", "Error pre-warming engine", expected)
            }
        }
        launchJobLoop()
        startWearRunner()
    }

    private fun launchJobLoop() {
        // Each job gets its own gated coroutine: conversations interleave, same-conversation serialises.
        serviceScope.launch {
            for (job in standardQueue) {
                serviceScope.launch {
                    try {
                        turnGate.withTurn(job.conversationId) { executeStandardInference(job) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (expected: Exception) {
                        Log.error("InferenceService", "Standard job failed", expected)
                    }
                }
            }
        }
        serviceScope.launch {
            for (job in intentQueue) {
                serviceScope.launch {
                    // Watchdog on its own coroutine: fires even when the job is stuck in native
                    // generation; the job's replied guard makes the race safe.
                    val watchdog = serviceScope.launch {
                        delay(intentInferenceTimeoutMillis)
                        job.trySendResult(
                            RESULT_ERROR_CODE,
                            Bundle().apply { putString("error", getString(R.string.error_inference_timeout)) },
                        )
                    }
                    try {
                        val remaining =
                            (job.enqueuedTime + intentInferenceTimeoutMillis - nowMillis()).coerceAtLeast(1L)
                        withTimeout(remaining) {
                            turnGate.withTurn(INTENT_GATE_KEY) { processIntentJob(job) }
                        }
                    } catch (e: TimeoutCancellationException) {
                        Log.error("InferenceService", "Intent job timed out", e)
                        job.trySendResult(
                            RESULT_ERROR_CODE,
                            Bundle().apply { putString("error", getString(R.string.error_inference_timeout)) },
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (expected: Throwable) {
                        // Never just log: a request that escapes the normal
                        // paths (an Error from the native engine, a throwing
                        // result delivery) must still answer its caller.
                        Log.error("InferenceService", "Intent job failed", expected)
                        job.trySendResult(
                            RESULT_ERROR_CODE,
                            Bundle().apply {
                                putString(
                                    "error",
                                    expected.localizedMessage ?: getString(R.string.error_ai_engine_failed),
                                )
                            },
                        )
                    } finally {
                        watchdog.cancel()
                    }
                }
            }
        }
    }

    // Watch queries run through their own runner (tool-enabled chat,
    // plain-text reply, nothing persisted); see WearInferenceRunner.
    private fun startWearRunner() {
        WearInferenceRunner(
            scope = serviceScope,
            turnGate = turnGate,
            timeoutMillis = intentInferenceTimeoutMillis,
            nowMillis = nowMillis,
            ensureEngineReady = { ensureEngineInitialized() },
            engineOrThrow = { engine ?: failEngine() },
            tools = { tools },
            systemPrompt = { systemPrompt() },
            timeoutError = { getString(R.string.error_inference_timeout) },
            emptyReplyError = { getString(R.string.error_empty_reply) },
            engineFailedError = { getString(R.string.error_ai_engine_failed) },
        ).start(wearQueue)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.debug("InferenceService", "onStartCommand received intent")
        if (intent == null) return START_STICKY
        intent.setExtrasClassLoader(SecureResultReceiver::class.java.classLoader)

        // Extras come from other processes: unmarshalling can throw (BadParcelable/ClassCast),
        // which uncaught kills the process. Read the receiver first so a later bad extra can
        // still be answered; a bad receiver itself leaves no channel, so it is only logged.
        val receiver = try {
            IntentCompat.getParcelableExtra(intent, "RECEIVER", ResultReceiver::class.java)
        } catch (expected: RuntimeException) {
            Log.error("InferenceService", "Unreadable RECEIVER extra; dropping request", expected)
            return START_STICKY
        }

        val conversationId: Long
        val userMessageId: Long
        val userText: String
        val audioPath: String?
        val schema: String?
        val imageUris: ArrayList<Uri>?
        val staticImagePaths: Array<String>
        try {
            conversationId = intent.getLongExtra("conversation_id", -1L)
            userMessageId = intent.getLongExtra("user_message_id", -1L)
            userText = intent.getStringExtra("user_text") ?: ""
            audioPath = intent.getStringExtra("audio_path")
            schema = intent.getStringExtra("schema")
            imageUris = IntentCompat.getParcelableArrayListExtra(intent, "image_uris", Uri::class.java)
            staticImagePaths = intent.getStringArrayExtra("image_paths") ?: emptyArray()
        } catch (expected: RuntimeException) {
            Log.error("InferenceService", "Unreadable intent extras; dropping request", expected)
            receiver?.send(
                RESULT_ERROR_CODE,
                Bundle().apply { putString("error", "Unreadable request extras") },
            )
            return START_STICKY
        }

        serviceScope.launch {
            // Any failure here must answer the receiver with an error, never drop it silently.
            try {
                val imagePathsFromUris = imageUris?.mapNotNull { uri ->
                    copyUriToFile(this@InferenceService, uri)?.absolutePath
                }?.toTypedArray() ?: emptyArray()

                val imagePaths = staticImagePaths + imagePathsFromUris

                if (receiver != null && schema != null) {
                    Log.status("InferenceService", "Queueing Intent Inference request")
                    intentQueue.trySend(InferenceJob.Intent(userText, imagePaths, schema, receiver, nowMillis()))
                } else if (receiver != null && intent.getBooleanExtra(EXTRA_WEAR_QUERY, false)) {
                    // Watch-originated spoken query: tool-enabled chat, plain-text
                    // reply, nothing persisted as a chat conversation.
                    Log.status("InferenceService", "Queueing Wear Inference request")
                    wearQueue.trySend(InferenceJob.Wear(userText, receiver, nowMillis()))
                } else if (conversationId != -1L) {
                    Log.dev("InferenceService", "Queueing standard inference for conversation: $conversationId")
                    standardQueue.trySend(
                        InferenceJob.Standard(conversationId, userText, imagePaths, audioPath, userMessageId, nowMillis()),
                    )
                } else if (receiver != null) {
                    Log.error("InferenceService", "Inference request with receiver but no schema; answering with error", null)
                    runCatching {
                        receiver.send(
                            RESULT_ERROR_CODE,
                            Bundle().apply { putString("error", "Malformed inference request") },
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Throwable) {
                Log.error("InferenceService", "Failed to dispatch inference request", expected)
                receiver?.let {
                    runCatching {
                        it.send(
                            RESULT_ERROR_CODE,
                            Bundle().apply {
                                putString(
                                    "error",
                                    expected.localizedMessage ?: getString(R.string.error_ai_engine_failed),
                                )
                            },
                        )
                    }
                }
            }
        }

        return START_STICKY
    }

    private suspend fun executeIntentInference(job: InferenceJob.Intent) {
        try {
            Log.debug("InferenceService", "Executing Intent Inference")
            // Budget covers engine init too: a cold load outside any timeout waited forever.
            withTimeout(intentInferenceTimeoutMillis) {
                ensureEngineInitialized()
                runIntentInference(job)
            }
        } catch (e: TimeoutCancellationException) {
            Log.error("InferenceService", "Intent inference timed out", e)
            job.trySendResult(
                RESULT_ERROR_CODE,
                Bundle().apply { putString("error", getString(R.string.error_inference_timeout)) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Throwable) {
            Log.error("InferenceService", "Error during intent inference", expected)
            job.trySendResult(
                RESULT_ERROR_CODE,
                Bundle().apply {
                    putString(
                        "error",
                        expected.localizedMessage ?: getString(R.string.error_ai_engine_failed),
                    )
                },
            )
        }
    }

    private suspend fun processIntentJob(job: InferenceJob.Intent) {
        if (nowMillis() - job.enqueuedTime > INTENT_QUEUE_TTL_MILLIS) {
            Log.status("InferenceService", "Intent job expired in queue, discarding.")
            job.trySendResult(
                RESULT_ERROR_CODE,
                Bundle().apply { putString("error", getString(R.string.error_request_expired)) },
            )
        } else {
            executeIntentInference(job)
        }
    }

    // The just-sent echo is excluded by row id (see domain historyForCurrentTurn),
    // not the old 1 s recency window that kept it text-only on slow starts (#929).
    private suspend fun loadHistory(conversationId: Long, userText: String, userMessageId: Long = -1L): List<HistoryTurn> =
        historyForCurrentTurn(store.history(conversationId), userMessageId, userText, { it.id }, { it.role == "user" }, { it.text })
            .map { HistoryTurn(it.role != "assistant", withA2uiBlock(it.text, it.a2ui), it.imagePaths) }

    private suspend fun executeStandardInference(job: InferenceJob.Standard) {
        try {
            ensureEngineInitialized()
            runInferenceLoop(job.conversationId, job.userText, job.imagePaths, job.audioPath, job.userMessageId, job.enqueuedTime)
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            Log.error("InferenceService", "Inference failed, resetting engine for retry", expected)
            retryStandardInference(job)
        }
    }

    // Last-resort retry: any engine failure is logged and surfaced, so the catch stays broad.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun retryStandardInference(job: InferenceJob.Standard) {
        engineLock.withLock {
            engine?.close()
            engine = null
        }
        try {
            ensureEngineInitialized()
            runInferenceLoop(job.conversationId, job.userText, job.imagePaths, job.audioPath, job.userMessageId, job.enqueuedTime)
        } catch (e: CancellationException) {
            throw e
        } catch (retryExpected: Exception) {
            Log.error("InferenceService", "Retry also failed", retryExpected)
            val detail = retryExpected.localizedMessage ?: ""
            store.upsert(
                DbMessage(
                    conversationId = job.conversationId,
                    text = getString(R.string.error_prefix, detail),
                    role = "assistant",
                    timestamp = Clock.System.now().toEpochMilliseconds(),
                ),
            )
        }
    }


    private suspend fun runIntentInference(job: InferenceJob.Intent) {
        val schema = job.schema
        val chat = engine ?: failEngine()
        val currentJob = currentCoroutineContext()[Job]
        var sent = false
        Log.debug("InferenceService", "Sending intent inference request (streaming for early halt)")
        val reply = chat.extract(intentSystemPrompt(schema), job.userText, job.imagePaths.toList()) { text ->
            if (currentJob?.isActive == false) return@extract false
            val candidate = JsonExtractor.largestObject(text)
            if (candidate != null && JsonSchemaValidator.validateJsonAgainstSchema(candidate, schema) == null) {
                Log.status("InferenceService", "Valid JSON extracted and verified against schema. Halting.")
                sent = job.trySendResult(RESULT_OK_CODE, Bundle().apply { putString("json_result", candidate) })
                false
            } else {
                true
            }
        }
        if (sent) return
        currentCoroutineContext()[Job]?.let {
            if (!it.isActive) throw CancellationException("intent cancelled")
        }
        if (reply == null) failEngine()

        val finalJson = JsonExtractor.largestObject(reply)
        if (finalJson != null && JsonSchemaValidator.validateJsonAgainstSchema(finalJson, schema) == null) {
            job.trySendResult(RESULT_OK_CODE, Bundle().apply { putString("json_result", finalJson) })
            Log.dev("InferenceService", "AI produced output: $finalJson")
            return
        }

        Log.error("InferenceService", "AI finished generation without providing a schema-matching JSON.")
        job.trySendResult(
            RESULT_ERROR_CODE,
            Bundle().apply { putString("error", getString(R.string.error_ai_json_schema_mismatch)) },
        )
    }

    /** Fails with the engine-failed error; keeps throw sites out of the inference paths. */
    private fun failEngine(): Nothing =
        throw IllegalStateException(getString(R.string.error_ai_engine_failed))

    private suspend fun ensureEngineInitialized() = engineLock.withLock {
        if (engine != null) return@withLock
        val dir = ModelUrls.GemmaMaml.modelDir(applicationContext)
        // Factory/load failure can be an Error (native linkage), not Exception (#928/#917).
        val created = runCatching { engineFactory(dir) }.getOrElse {
            if (it is CancellationException) throw it
            throw modelLoadFailure(dir, it.message ?: it.toString())
        }
        val loaded = runCatching { created.load() }.getOrElse {
            if (it is CancellationException) throw it
            runCatching { created.close() }
            throw modelLoadFailure(dir, it.message ?: it.toString())
        }
        if (!loaded) {
            val detail = runCatching { created.loadError() }.getOrNull()
            runCatching { created.close() }
            throw modelLoadFailure(dir, detail)
        }
        engine = created
        // Pay the header cost at pre-warm, not first send (see preparePrefix); never fatal.
        runCatching { created.preparePrefix(systemPrompt(), tools.declarations) }
            .onFailure { Log.error("InferenceService", "Prefix pre-warm failed", it) }
    }

    /** The typed load failure for [dir], classified from what is on disk (#917). */
    private fun modelLoadFailure(dir: File, detail: String?): IllegalStateException {
        val names = (Gemma4Handle.FILES + GEMMA4_EXPECTED_BYTES.keys).distinct()
        val sizes = names.associateWith { name -> File(dir, name).takeIf { it.isFile }?.length() }
        return modelLoadException(sizes, Gemma4Handle.FILES, GEMMA4_EXPECTED_BYTES, detail, dir.absolutePath)
    }

    /** The user's (or default) prompt plus the A2UI section, which custom prompts must not lose. */
    private suspend fun systemPrompt(): String {
        val stored = DataStoreUtils.getInstance(applicationContext).getStringAwait(KEY_SYSTEM_PROMPT)
        val base = if (stored.isNullOrBlank()) DEFAULT_SYSTEM_PROMPT else stored
        return base + "\n\n" + AssistantCatalog.PROMPT_SECTION
    }

    private suspend fun loadPendingDomain(id: String): PendingToolCall? {
        tools.pendingById(id)?.let { return it }
        val entity = runCatching { pendingDao?.getById(id) }.getOrNull() ?: return null
        return store.pendingToDomain(entity).also { tools.restorePending(it) }
    }

    private suspend fun persistPending(conversationId: Long, pending: PendingToolCall) {
        runCatching { pendingDao?.upsert(store.pendingToEntity(pending, conversationId)) }
            .onFailure { Log.error("InferenceService", "persistPending failed for ${pending.id}", it) }
    }

    /**
     * Composer Send (`msg.send`): creates the send confirmation card directly,
     * without a model turn — the composer already collected recipient/line/body,
     * so the only remaining step is the WRITE_CONFIRM gate. Returns true when
     * [userText] was a send marker. A malformed marker falls through to false
     * and is never executed.
     */
    private suspend fun handleHostSendMarker(conversationId: Long, userText: String): Boolean {
        val json = hostSendMsgJson(userText) ?: return false
        val args = runCatching {
            Json.parseToJsonElement(json).jsonObject
                .mapValues { it.value.jsonPrimitive.content }
        }.getOrNull() ?: return true
        val pending = tools.createPending(ParsedToolCall("send_message_v2", args))
        if (pending == null) {
            store.upsert(
                DbMessage(
                    conversationId = conversationId,
                    text = "That message could not be sent: missing address, line or body.",
                    role = "assistant",
                    timestamp = Clock.System.now().toEpochMilliseconds(),
                ),
            )
            return true
        }
        persistPending(conversationId, pending)
        val id = store.upsert(
            DbMessage(
                conversationId = conversationId,
                text = "Please confirm sending this message.",
                role = "assistant",
                timestamp = Clock.System.now().toEpochMilliseconds(),
            ),
        )
        store.updateMessage(id, "Please confirm sending this message.", A2uiTemplates.confirmCard(pending))
        return true
    }

    /** Returns the model-turn text for a host marker, or null when [userText] is not one. */
    private suspend fun handleHostMarker(conversationId: Long, userText: String): String? {
        val confirmId = hostConfirmId(userText)
        val cancelId = hostCancelId(userText)
        if (cancelId != null) {
            val pending = loadPendingDomain(cancelId)
            tools.removePending(cancelId)
            runCatching { pendingDao?.deleteById(cancelId) }
                .onFailure { Log.error("InferenceService", "delete pending $cancelId failed", it) }
            return "[Cancelled \"${pending?.name ?: "tool"}\"]"
        }
        if (confirmId == null) return null
        val pending = loadPendingDomain(confirmId)
            ?: return "[Confirmed tool call could not be completed: Error: pending tool call not found]"
        val wasValid = !pending.consumed && !pending.isExpired(nowMillis())
        val result = tools.invokeConfirmed(confirmId)
        if (!wasValid) {
            return "[Confirmed \"${pending.name}\" could not be completed: $result]"
        }
        runCatching {
            auditDao?.upsert(
                AuditRecord(
                    toolName = pending.name,
                    argsSummary = redactedArgsSummary(pending.args),
                    outcome = result.take(AUDIT_OUTCOME_CHARS),
                    timestamp = nowMillis(),
                ),
            )
        }
        runCatching {
            pendingDao?.upsert(store.pendingToEntity(pending.copy(consumed = true), conversationId))
        }.onFailure { Log.error("InferenceService", "mark pending ${pending.id} consumed failed", it) }
        store.upsert(
            DbMessage(
                conversationId = conversationId,
                text = "Confirmed \"${pending.name}\": $result",
                role = "assistant",
                timestamp = Clock.System.now().toEpochMilliseconds(),
            ),
        )
        return "[Confirmed \"${pending.name}\": $result]"
    }

    // The chat call needs cleanup-and-rethrow on any engine failure, so the catch stays broad.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun runInferenceLoop(
        conversationId: Long,
        userText: String,
        imagePaths: Array<String>,
        audioPath: String?,
        userMessageId: Long = -1L,
        sendTimeMillis: Long = nowMillis(),
    ) {
        if (handleHostSendMarker(conversationId, userText)) return
        val chat = engine ?: failEngine()
        val effectiveUserText = handleHostMarker(conversationId, userText) ?: userText
        val request = ChatRequest(
            system = systemPrompt(),
            history = loadHistory(conversationId, userText, userMessageId),
            userText = effectiveUserText,
            imagePaths = imagePaths.toList(),
            audioPath = audioPath?.takeIf { File(it).exists() },
        )

        val aiMsgId = store.upsert(
            DbMessage(
                conversationId = conversationId,
                text = "...",
                role = "assistant",
                timestamp = Clock.System.now().toEpochMilliseconds(),
            ),
        )

        val job = currentCoroutineContext()[Job]
        val stream = ReplyStreamBuffer()
        // First chunk wakes the writer at once (see launchReplyWriter); later chunks keep its cadence.
        val firstChunkSignal = Channel<Unit>(Channel.CONFLATED)
        val timing = TtftTiming { nowMillis() }
        timing.markSend(sendTimeMillis)
        timing.markEngineReady()
        val firstChunkSeen = AtomicBoolean(false)
        val writer = launchReplyWriter(conversationId, aiMsgId, stream, firstChunkSignal)
        val result = try {
            withTimeout(standardInferenceTimeoutMillis) {
                chat.chat(request, tools) { text ->
                    if (halt || job?.isActive == false) {
                        false
                    } else {
                        // Chunk-at-a-time: queue a delta for the writer
                        // instead of re-splitting the whole reply per token.
                        stream.offer(text)
                        if (firstChunkSeen.compareAndSet(false, true)) {
                            timing.markFirstToken()
                            Log.status("InferenceService", timing.summary())
                            firstChunkSignal.trySend(Unit)
                        }
                        true
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            // Terminal guard: resolve the "..." placeholder with an error, never leave it spinning.
            Log.error("InferenceService", "Standard inference timed out", e)
            withContext(NonCancellable) {
                store.updateMessage(
                    aiMsgId,
                    getString(R.string.error_prefix, getString(R.string.error_inference_timeout)),
                )
            }
            return
        } catch (e: Exception) {
            withContext(NonCancellable) { messageDao.deleteById(aiMsgId) }
            throw e
        } finally {
            withContext(NonCancellable) { writer.cancelAndJoin() }
        }
        flushTitle(conversationId)
        handleInferenceResult(conversationId, aiMsgId, result)
    }

    private suspend fun handleInferenceResult(
        conversationId: Long,
        aiMsgId: Long,
        result: ChatResult,
    ) {
        when (result) {
            is ChatResult.Reply -> if (result.halted || halt) {
                halt = false
                messageDao.deleteById(aiMsgId)
                Log.status("InferenceService", "Standard inference halted successfully.")
            } else if (result.text.isNotBlank()) {
                store.storeReply(aiMsgId, result.text)
            } else {
                // An empty reply is still a terminal state: never leave the
                // "..." placeholder standing in for an answer that arrived.
                store.updateMessage(
                    aiMsgId,
                    getString(R.string.error_prefix, getString(R.string.error_empty_reply)),
                )
            }
            is ChatResult.Pending -> {
                val pending = tools.pendingById(result.pendingId) ?: PendingToolCall(
                    id = result.pendingId,
                    name = "tool",
                    args = emptyMap(),
                    summary = result.summary,
                    createdAtMillis = nowMillis(),
                )
                persistPending(conversationId, pending)
                val shown = result.text.ifBlank { "Please confirm to continue." }
                store.updateMessage(aiMsgId, shown, A2uiTemplates.confirmCard(pending))
            }
            ChatResult.TooLong -> store.updateMessage(
                aiMsgId,
                getString(
                    R.string.error_prefix,
                    "the message is too long for the model's context",
                ),
            )
            ChatResult.Unavailable -> {
                messageDao.deleteById(aiMsgId)
                failEngine()
            }
        }
    }


    /** Periodically flushes the streaming reply and any new title to the DB. */
    private fun launchReplyWriter(
        conversationId: Long,
        aiMsgId: Long,
        stream: ReplyStreamBuffer,
        firstChunkSignal: Channel<Unit>? = null,
    ) = serviceScope.launch {
        val live = StringBuilder()
        var written = ""
        var firstFlushDone = false
        while (isActive) {
            // Publish before waiting; token one also wakes via [firstChunkSignal], bypassing the
            // 100 ms tick. Later flushes keep that cadence; A2UI split runs here, not per token.
            flushTitle(conversationId)
            applyStreamChunks(live, stream.drain())
            if (live.isNotEmpty()) {
                val text = splitA2ui(live.toString()).visible
                if (text.isNotBlank() && text != written) {
                    store.updateMessage(aiMsgId, text)
                    written = text
                    firstFlushDone = true
                }
            }
            if (!firstFlushDone && firstChunkSignal != null) {
                withTimeoutOrNull(DB_WRITE_INTERVAL_MILLIS) { firstChunkSignal.receive() }
            } else {
                delay(DB_WRITE_INTERVAL_MILLIS)
            }
        }
    }
    private suspend fun flushTitle(conversationId: Long) {
        val title = newTitle ?: return
        newTitle = null
        store.updateTitle(conversationId, title)
    }

    /** Stores a finished reply: the prose as its text, any A2UI block beside it. */

    override fun onDestroy() {
        serviceScope.cancel()
        engine?.close()
        engine = null
        super.onDestroy()
    }
}

