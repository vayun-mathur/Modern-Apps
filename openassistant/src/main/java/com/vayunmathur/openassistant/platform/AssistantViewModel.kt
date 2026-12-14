package com.vayunmathur.openassistant.platform

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.downloadservice.ModelUrls
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.data.Conversation
import com.vayunmathur.openassistant.data.Memory
import com.vayunmathur.openassistant.data.Message
import com.vayunmathur.openassistant.data.OpenAssistantPrefs
import com.vayunmathur.openassistant.data.OpenAssistantRepository
import com.vayunmathur.openassistant.domain.hostCancelId
import com.vayunmathur.openassistant.domain.hostConfirmId
import com.vayunmathur.openassistant.domain.hostSendMsgJson
import com.vayunmathur.openassistant.network.AssistantWebTools
import com.vayunmathur.openassistant.service.WakeWordController
import com.vayunmathur.openassistant.util.InferenceService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.time.Clock

/**
 * ViewModel for the OpenAssistant app.
 *
 * Owns:
 *  - filtered chat-message stream per conversation (via [OpenAssistantRepository])
 *  - all-conversations and all-memories flows backed by the repository
 *  - audio recorder + recording-state lifecycle (mic permission still lives in
 *    composables since it uses [androidx.activity.compose.rememberLauncherForActivityResult])
 *  - inference-service lifecycle: pre-warm on init and dispatch per-message
 *    inference requests via [requestInference]
 *  - one-time on-disk migration of the legacy gemma4 model file
 */
class AssistantViewModel(
    application: Application,
    private val repository: OpenAssistantRepository,
    // Behavior-preserving test seams: null (production) reads/writes the
    // repository; tests inject in-memory flows/writers because the
    // SQLCipher-backed Room database cannot open on the JVM.
    private val conversationsSource: Flow<List<Conversation>>? = null,
    private val memoriesSource: Flow<List<Memory>>? = null,
    private val messagesSource: ((Long) -> Flow<List<Message>>)? = null,
    private val conversationSource: ((Long) -> Flow<Conversation?>)? = null,
    private val conversationUpserter: (suspend (Conversation) -> Long)? = null,
    private val messageUpserter: (suspend (Message) -> Long)? = null,
    private val conversationDeleter: ((Conversation) -> Unit)? = null,
    private val memoryDeleter: ((Memory) -> Unit)? = null,
) : AndroidViewModel(application) {

    private val _isRecording = MutableStateFlow(false)
    /** True while the [WavRecorder] is actively capturing microphone audio. */
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordedAudioPath = MutableStateFlow<String?>(null)
    /** Absolute path of the most recent recording, or null if none is pending send. */
    val recordedAudioPath: StateFlow<String?> = _recordedAudioPath.asStateFlow()

    private var audioRecorder: WavRecorder? = null

    /**
     * Screen contents captured by the Assist API (see
     * [com.vayunmathur.openassistant.service.OpenAssistantSession]) when the app was
     * invoked as the default digital assistant. Prepended to the next inference
     * request as context so the model can answer about what is on screen, then
     * cleared so it only seeds a single turn.
     */
    private var pendingScreenContext: String? = null

    /** Stores screen text captured by the Assist API for the next inference turn. */
    fun setScreenContext(text: String?) {
        pendingScreenContext = text?.takeIf { it.isNotBlank() }
    }

    private val _hasLoadedConversations = MutableStateFlow(false)
    private val _hasLoadedMemories = MutableStateFlow(false)

    /**
     * Flips true once initial Room snapshots for conversations and memories
     * have emitted at least once (even when empty), so `Route.Loading` never
     * resolves to a premature empty state.
     */
    val hasLoaded: StateFlow<Boolean> = combine(
        _hasLoadedConversations,
        _hasLoadedMemories,
    ) { conversationsLoaded, memoriesLoaded ->
        conversationsLoaded && memoriesLoaded
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** All conversations, newest first. */
    val conversations: StateFlow<List<Conversation>> = (conversationsSource ?: repository.conversationsFlow())
        .onEach { _hasLoadedConversations.value = true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** All memories. */
    val memories: StateFlow<List<Memory>> = (memoriesSource ?: repository.memoriesFlow())
        .onEach { _hasLoadedMemories.value = true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Renders the A2UI surfaces on assistant messages; their events come back as user turns. */
    val a2ui = A2uiController(
        application,
        viewModelScope,
        onAction = { conversationId, text ->
            viewModelScope.launch {
                val userMessageId = upsertMessage(Message(conversationId, text, "user"))
                requestInference(conversationId, text, emptyList(), null, userMessageId)
            }
        },
        onHostAction = { conversationId, eventName, context ->
            handleHostAction(conversationId, eventName, context)
        },
        onSurfaceData = { messageId, dataJson ->
            viewModelScope.launch {
                val existing = try {
                    repository.getMessage(messageId)
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Throwable) {
                    Log.error(TAG, "Failed to read message $messageId for A2UI data snapshot", expected)
                    null
                }
                if (existing != null && existing.a2uiData != dataJson) {
                    upsertMessage(existing.copy(a2uiData = dataJson))
                }
            }
        },
    )

    /**
     * Intercepts host actions before they become model turns.
     * confirm/cancel: InferenceService detects the [HostConfirm]/[HostCancel]
     * marker, executes (or discards) the stored call exactly once, then runs
     * the model turn. web.open opens the URL in the browser/web app. web.read
     * fetches the page host-side and injects the extraction as the user turn,
     * saving a model round-trip through web_read_result.
     */
    private fun handleHostAction(
        conversationId: Long,
        eventName: String,
        context: Map<String, Any?>,
    ): Boolean = when (eventName) {
        "msg.send" -> handleHostSendMessage(conversationId, context)
        "handoff.shop_checkout", "handoff.food_checkout" ->
            openUrlFromContext(context, "deepLink", HANDOFF_URL_SCHEMES)
        "open.conversation" -> openConversationFromContext(context)
        "web.open" -> openUrlFromContext(context, "url", WEB_URL_SCHEMES)
        "web.read" -> handleHostWebRead(conversationId, context)
        "confirm.tool", "cancel.tool" -> handleHostToolGate(conversationId, eventName, context)
        else -> false
    }

    private fun handleHostSendMessage(
        conversationId: Long,
        context: Map<String, Any?>,
    ): Boolean {
        val address = context["address"]?.toString().orEmpty()
        val body = context["body"]?.toString().orEmpty()
        if (address.isBlank() || body.isBlank()) return false
        val line = context["line"]?.toString().orEmpty()
        val threadRemoteId = context["thread_remote_id"]?.toString().orEmpty()
        val payload = buildJsonObject {
            put("address", address)
            put("line", line)
            put("body", body)
            if (threadRemoteId.isNotBlank()) put("thread_remote_id", threadRemoteId)
        }.toString()
        val text = "[HostSendMsg $payload]"
        viewModelScope.launch {
            val userMessageId = upsertMessage(Message(conversationId, text, "user"))
            requestInference(conversationId, text, emptyList(), null, userMessageId)
        }
        return true
    }

    private fun openUrlFromContext(
        context: Map<String, Any?>,
        key: String,
        allowedSchemes: Set<String>,
    ): Boolean {
        val url = context[key]?.toString().orEmpty().trim()
        if (url.isBlank()) return false
        val scheme = runCatching { url.toUri().scheme?.lowercase() }.getOrNull()
        if (scheme == null || scheme !in allowedSchemes) {
            Log.status(TAG, "Refused disallowed URL scheme '$scheme' from A2UI action")
            return false
        }
        launchExternalView(getApplication(), url.toUri(), R.string.error_open_link_failed)
        return true
    }

    private fun openConversationFromContext(context: Map<String, Any?>): Boolean {
        val address = context["address"]?.toString().orEmpty().trim()
        if (address.isBlank()) return false
        launchExternalView(
            getApplication(),
            Uri.fromParts("sms", address, null),
            R.string.error_open_app_failed,
        )
        return true
    }

    private fun handleHostWebRead(
        conversationId: Long,
        context: Map<String, Any?>,
    ): Boolean {
        val index = extractContextIndex(context) ?: return false
        viewModelScope.launch {
            // Fresh instance: NetworkClient is already inited in
            // MainActivity, and the last-search slot is process-wide
            // (see AssistantWebTools), so index resolution works here.
            val fetched = AssistantWebTools().webReadResultText(index)
            val text = "[Web read $index: $fetched]"
            val userMessageId = upsertMessage(Message(conversationId, text, "user"))
            requestInference(conversationId, text, emptyList(), null, userMessageId)
        }
        return true
    }

    private fun handleHostToolGate(
        conversationId: Long,
        eventName: String,
        context: Map<String, Any?>,
    ): Boolean {
        val marker = if (eventName == "confirm.tool") "HostConfirm" else "HostCancel"
        val id = context["id"]?.toString().orEmpty()
        if (id.isBlank()) return false
        val text = "[$marker $id]"
        viewModelScope.launch {
            val userMessageId = upsertMessage(Message(conversationId, text, "user"))
            requestInference(conversationId, text, emptyList(), null, userMessageId)
        }
        return true
    }

    init {
        cleanupLegacyModelFile()
        cleanupStaleSiglipModels()
        // Pre-warm the inference engine so the first user prompt is responsive.
        val context = getApplication<Application>()
        startInferenceServiceSafely(context, Intent(context, InferenceService::class.java))
    }

    /**
     * Returns a flow of messages belonging to [conversationId], sorted by
     * timestamp.
     */
    fun messagesFor(conversationId: Long): Flow<List<Message>> =
        messagesSource?.invoke(conversationId) ?: repository.messagesForConversationFlow(conversationId)

    /**
     * Composable State that tracks the [Conversation] with [id], or null if it
     * doesn't exist (e.g. a fresh conversation that hasn't been persisted yet).
     */
    @Composable
    fun conversationByIdState(id: Long): State<Conversation?> {
        val flow = remember(id) { conversationSource?.invoke(id) ?: repository.conversationByIdFlow(id) }
        return flow.collectAsState(initial = null)
    }

    // ---------- Mutations ----------

    fun deleteConversation(conversation: Conversation) {
        conversationDeleter?.let { it(conversation); return }
        viewModelScope.launch(Dispatchers.IO) { repository.deleteConversation(conversation) }
    }

    /** Suspending upsert returning the persisted row id. */
    suspend fun upsertConversation(conversation: Conversation): Long =
        conversationUpserter?.invoke(conversation)
            ?: kotlinx.coroutines.withContext(Dispatchers.IO) { repository.upsertConversation(conversation) }

    /** Suspending upsert returning the persisted row id. */
    suspend fun upsertMessage(message: Message): Long =
        messageUpserter?.invoke(message)
            ?: kotlinx.coroutines.withContext(Dispatchers.IO) { repository.upsertMessage(message) }

    fun deleteMemory(memory: Memory) {
        memoryDeleter?.let { it(memory); return }
        viewModelScope.launch(Dispatchers.IO) { repository.deleteMemory(memory) }
    }

    /** Persists the custom system prompt on [viewModelScope] so leaving Settings never cancels it. */
    fun saveSystemPrompt(prompt: String) {
        val context = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            OpenAssistantPrefs.setSystemPrompt(context, prompt)
        }
    }

    /** Persists the wake-word opt-in and applies it to a bound voice-interaction service. */
    fun setWakeWordEnabled(enabled: Boolean) {
        val context = getApplication<Application>()
        WakeWordController.onEnabledChanged(context, enabled)
    }

    /**
     * Starts a new microphone capture into the app cache. Caller is expected
     * to have already obtained [android.Manifest.permission.RECORD_AUDIO];
     * if recording fails to initialize, [isRecording] stays false.
     */
    fun startRecording() {
        if (_isRecording.value) return
        val context = getApplication<Application>()
        val file = File(context.cacheDir, "recording_${Clock.System.now().toEpochMilliseconds()}.wav")
        try {
            audioRecorder = WavRecorder(context, file, viewModelScope).apply { start() }
            _recordedAudioPath.value = file.absolutePath
            _isRecording.value = true
        } catch (expected: Exception) {
            Log.error(TAG, "Failed to start recording", expected)
            audioRecorder = null
            _recordedAudioPath.value = null
            _isRecording.value = false
        }
    }

    /** Stops the current recording (if any) but keeps [recordedAudioPath] for send. */
    fun stopRecording() {
        audioRecorder?.stop()
        _isRecording.value = false
    }

    /**
     * The recording's path once the file is actually on disk, or null if none arrived.
     *
     * [stopRecording] ends the capture but the WAV is written afterwards, by the coroutine
     * `WavRecorder.start` launched. Reading [recordedAudioPath] straight after stopping therefore
     * yields a path to a file that does not exist yet, and the attachment is dropped downstream
     * without a word - which is indistinguishable from the assistant not supporting audio.
     *
     * Send waits on this instead. Clearing the path when nothing arrived is deliberate: a stale
     * path is worse than none, because everything downstream treats it as an attachment the user
     * made and the model is told a clip could not be heard when there was no clip.
     */
    suspend fun awaitRecordedAudio(): String? {
        val recorder = audioRecorder ?: return _recordedAudioPath.value
        val written = recorder.finish()
        audioRecorder = null
        if (written == null) {
            Log.status(TAG, "recording produced no file: ${_recordedAudioPath.value}")
            _recordedAudioPath.value = null
        }
        return _recordedAudioPath.value
    }

    /** Stops recording and discards the pending audio file path and file on disk. */
    fun cancelRecording() {
        val recorder = audioRecorder
        val path = _recordedAudioPath.value
        audioRecorder = null
        _recordedAudioPath.value = null
        _isRecording.value = false
        recorder?.stop()
        if (recorder != null || path != null) {
            viewModelScope.launch(Dispatchers.IO) {
                recorder?.finish()
                if (path != null) File(path).delete()
            }
        }
    }

    /** Clears the recorded-audio reference without stopping a live recording. */
    fun consumeRecordedAudio() {
        _recordedAudioPath.value = null
    }

    /**
     * Copies a picked image [uri] into app cache on [viewModelScope] so leaving
     * the composer screen while Send is awaiting the copy never cancels it.
     */
    fun copyImageAsync(uri: Uri): Deferred<File?> {
        val context = getApplication<Application>()
        return viewModelScope.async(Dispatchers.IO) { copyUriToFile(context, uri) }
    }

    /**
     * Persists a chat message (creating a new conversation when [conversationId] is 0),
     * dispatches inference, and only then notifies [onConversationCreated] so navigating
     * away from ConversationPage(0) never cancels the send coroutine mid-flight.
     */
    fun submitChatMessage(
        conversationId: Long,
        newConversationTitle: String,
        text: String,
        pendingImageCopies: List<Deferred<File?>>,
        onConversationCreated: (Long) -> Unit,
    ) {
        if (_isRecording.value) stopRecording()
        viewModelScope.launch {
            val audioPath = awaitRecordedAudio()
            if (audioPath != null && _recordedAudioPath.value == audioPath) {
                consumeRecordedAudio()
            }
            val imagePaths = pendingImageCopies.awaitAll().filterNotNull().map { it.absolutePath }
            var currentId = conversationId
            val isNew = currentId == 0L
            if (isNew) {
                currentId = upsertConversation(Conversation(newConversationTitle))
            }
            val userMessageId = upsertMessage(
                Message(currentId, text, "user", imagePaths, audioPath != null),
            )
            requestInference(currentId, text, imagePaths, audioPath, userMessageId)
            if (isNew) onConversationCreated(currentId)
        }
    }

    /**
     * Dispatches a standard inference request to [InferenceService] for the
     * given conversation. The service owns its own queue, history fetch, and
     * streaming response writes back to the database.
     */
    fun requestInference(
        conversationId: Long,
        userText: String,
        imagePaths: List<String>,
        audioPath: String?,
        // Row id of the already-persisted user message, so the service can
        // name that exact echo (and any later queued sends) in its history
        // load instead of matching by text. Null for senders with no row.
        userMessageId: Long? = null,
    ) {
        val isHostMarker = hostSendMsgJson(userText) != null ||
            hostConfirmId(userText) != null ||
            hostCancelId(userText) != null
        val screenContext = if (isHostMarker) {
            null
        } else {
            pendingScreenContext.also { pendingScreenContext = null }
        }
        val effectiveText = if (screenContext != null) {
            "Current screen contents:\n$screenContext\n\nUser request: $userText"
        } else {
            userText
        }
        val context = getApplication<Application>()
        startInferenceServiceSafely(
            context,
            Intent(context, InferenceService::class.java).apply {
                putExtra("conversation_id", conversationId)
                putExtra("user_text", effectiveText)
                putExtra("image_paths", imagePaths.toTypedArray())
                putExtra("audio_path", audioPath)
                if (userMessageId != null) putExtra("user_message_id", userMessageId)
            },
        )
    }

    /**
     * Deletes the retired single-file Gemma models (and their `.part` leftovers) at the root of
     * the external files dir, but only once the maml set in `gemma4/` is complete, so an
     * upgrading user never ends up with neither. `gemma4/` itself is a directory and is skipped.
     */
    private fun cleanupLegacyModelFile() {
        val context = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!ModelUrls.GemmaMaml.isDownloaded(context)) return@launch
                val externalDir = context.getExternalFilesDir(null) ?: return@launch
                val legacy = externalDir.listFiles { file -> file.isFile && file.name.startsWith("gemma4") }
                for (file in legacy.orEmpty()) {
                    if (file.delete()) Log.status(TAG, "Deleted legacy model file ${file.name}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.error(TAG, "Error cleaning up legacy model file", expected)
            }
        }
    }

    override fun onCleared() {
        audioRecorder?.stop()
        audioRecorder = null
    }

    /** Deletes the SigLIP2 files and their download records left by versions that served image search. */
    private fun cleanupStaleSiglipModels() {
        val context = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val externalDir = context.getExternalFilesDir(null)
                for (name in LEGACY_SIGLIP_FILES) {
                    externalDir?.let { File(it, name).delete(); File(it, "$name.part").delete() }
                }
                OpenAssistantPrefs.removeLegacySiglipKeys(context, LEGACY_SIGLIP_FILES)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.error(TAG, "Error deleting legacy SigLIP2 model files", expected)
            }
        }
    }

    /** Shared constants and helpers for AssistantViewModel. */
    companion object {
        private const val TAG = "AssistantViewModel"
        private val WEB_URL_SCHEMES = setOf("http", "https")
        private val HANDOFF_URL_SCHEMES = setOf("http", "https", "shop", "fooddelivery")
        private val LEGACY_SIGLIP_FILES = listOf(
            "siglip2_vision_model_fp16.onnx",
            "siglip2_text_model_int8.onnx",
            "siglip2_tokenizer.model",
        )
    }
}

/** Factory for constructing [AssistantViewModel] with the repository. */
class AssistantViewModelFactory(
    private val application: Application,
    private val repository: OpenAssistantRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(AssistantViewModel::class.java)) {
            "Unexpected ViewModel class: $modelClass"
        }
        return AssistantViewModel(application, repository) as T
    }
}

private fun extractContextIndex(context: Map<String, Any?>): Int? {
    val raw = context["index"] ?: return null
    return (raw as? Number)?.toInt() ?: raw.toString().toDoubleOrNull()?.toInt()
}

private fun launchExternalView(
    app: Application,
    uri: Uri,
    fallbackErrorRes: Int,
) {
    try {
        if (!ExternalIntents.launch(app, Intent(Intent.ACTION_VIEW, uri))) {
            Log.status("AssistantViewModel", "No app available to open $uri")
        }
    } catch (expected: SecurityException) {
        Log.status("AssistantViewModel", "Failed to open $uri", expected)
        AppMessages.show(app.getString(fallbackErrorRes))
    }
}

private fun startInferenceServiceSafely(
    app: Application,
    intent: Intent,
) {
    try {
        app.startService(intent)
    } catch (expected: IllegalStateException) {
        Log.error("AssistantViewModel", "Failed to start InferenceService", expected)
    } catch (expected: SecurityException) {
        Log.error("AssistantViewModel", "Permission denied starting InferenceService", expected)
    }
}
