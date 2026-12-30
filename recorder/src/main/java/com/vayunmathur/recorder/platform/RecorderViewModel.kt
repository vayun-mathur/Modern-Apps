package com.vayunmathur.recorder.platform

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.data.RecorderRepository
import com.vayunmathur.recorder.data.Recording
import com.vayunmathur.recorder.data.RecordingStore
import com.vayunmathur.recorder.domain.appendWaveformSample
import com.vayunmathur.recorder.domain.defaultRecordingTitle
import com.vayunmathur.recorder.domain.normalizeAmplitude
import com.vayunmathur.recorder.domain.recordingFileName
import com.vayunmathur.recorder.domain.sanitiseTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One-shot messages for the UI (saved / failed / interrupted): collected by the list page into the messenger. */
sealed interface RecorderMessage {
    /** A take stopped and its row was saved. */
    data object Saved : RecorderMessage

    /** Starting or stopping a take failed; nothing was saved. */
    data object RecordFailed : RecorderMessage

    /** A prior in-progress take was interrupted by process death and its partial file cleaned up. */
    data object RecordingInterrupted : RecorderMessage
}

/**
 * Owns the recordings list state and the live take (recorder + monotonic
 * elapsed ticker). Search query and active-take recovery survive process
 * death via [SavedStateHandle]. Playback state lives in the detail page
 * beside its player; this ViewModel owns persistence (rename/delete/save).
 */
class RecorderViewModel internal constructor(
    application: Application,
    private val repository: RecordingStore,
    private val savedStateHandle: SavedStateHandle,
    private val audioRecorder: RecordingCapture,
) : AndroidViewModel(application) {
    constructor(
        application: Application,
        repository: RecorderRepository,
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ) : this(application, repository, savedStateHandle, AudioRecorder(application))

    private val recordingMutex = Mutex()

    private val _hasLoaded = MutableStateFlow(false)
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    val recordings: StateFlow<List<Recording>> =
        repository.recordings
            .onEach { _hasLoaded.value = true }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val searchQuery: StateFlow<String> = savedStateHandle.getStateFlow(KEY_SEARCH_QUERY, "")

    fun setSearchQuery(query: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = query
    }

    private val _messages = MutableSharedFlow<RecorderMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<RecorderMessage> = _messages.asSharedFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val _waveformLevels = MutableStateFlow<List<Float>>(emptyList())
    val waveformLevels: StateFlow<List<Float>> = _waveformLevels.asStateFlow()

    private var ticker: Job? = null
    private var waveformSampler: Job? = null
    private var takeStartedAtElapsedMs: Long = 0L
    private var pendingFile: File? = null
    private var pendingFileName: String = ""

    init {
        val interruptedFile = savedStateHandle.get<String>(KEY_ACTIVE_RECORDING_FILE)
        if (!interruptedFile.isNullOrBlank()) {
            savedStateHandle.remove<String>(KEY_ACTIVE_RECORDING_FILE)
            viewModelScope.launch {
                cleanupInterruptedRecording(interruptedFile)
            }
        }
    }

    fun recordingFlow(id: Long): Flow<Recording?> = repository.recordingFlow(id)

    suspend fun recording(id: Long): Recording? = repository.getById(id)

    /** Validated file backing [recording], or null if its filename is unsafe. */
    fun fileFor(recording: Recording): File? = repository.fileFor(recording)

    /**
     * Starts a take off the main thread. The caller must already hold
     * RECORD_AUDIO; a device refusal reports [RecorderMessage.RecordFailed]
     * and stays idle.
     */
    fun startRecording() {
        viewModelScope.launch {
            recordingMutex.withLock {
                if (_isRecording.value) return@withLock
                val now = System.currentTimeMillis()
                val fileName = recordingFileName(now)
                val file = withContext(Dispatchers.IO) { repository.newRecordingFile(fileName) }
                if (file == null) {
                    _messages.emit(RecorderMessage.RecordFailed)
                    return@withLock
                }
                val started =
                    try {
                        withContext(Dispatchers.IO) { audioRecorder.start(file) }
                    } catch (expected: CancellationException) {
                        audioRecorder.discard()
                        throw expected
                    }
                if (!started) {
                    _messages.emit(RecorderMessage.RecordFailed)
                    return@withLock
                }
                pendingFile = file
                pendingFileName = fileName
                savedStateHandle[KEY_ACTIVE_RECORDING_FILE] = fileName
                takeStartedAtElapsedMs = SystemClock.elapsedRealtime()
                _elapsedMs.value = 0L
                _waveformLevels.value = emptyList()
                _isRecording.value = true
                startTicker()
                startWaveformSampler()
            }
        }
    }

    /** Stops the running take off the main thread and saves it as a new recording row. */
    fun stopRecording() {
        viewModelScope.launch {
            recordingMutex.withLock {
                if (!_isRecording.value) return@withLock
                stopTicker()
                stopWaveformSampler()
                _waveformLevels.value = emptyList()
                _isRecording.value = false
                val fileName = pendingFileName
                val file = pendingFile
                pendingFile = null
                pendingFileName = ""
                savedStateHandle.remove<String>(KEY_ACTIVE_RECORDING_FILE)
                val take =
                    try {
                        withContext(Dispatchers.IO) { audioRecorder.stop() }
                    } catch (expected: CancellationException) {
                        audioRecorder.discard()
                        throw expected
                    }
                val sizeBytes =
                    if (take != null && file != null) {
                        withContext(Dispatchers.IO) { if (file.isFile) file.length() else -1L }
                    } else {
                        -1L
                    }
                if (take == null || file == null || sizeBytes <= 0L) {
                    deleteFileQuietly(file)
                    _messages.emit(RecorderMessage.RecordFailed)
                    return@withLock
                }
                saveFinishedTake(file, fileName, take.durationMs, sizeBytes)
            }
        }
    }

    /** Renames a recording; blank titles are rejected without touching the row. */
    fun rename(
        id: Long,
        rawTitle: String,
    ) {
        val title = sanitiseTitle(rawTitle) ?: return
        viewModelScope.launch {
            runStorageAction("rename recording id=$id") {
                repository.rename(id, title)
            }
        }
    }

    /** Deletes a recording row and its audio file. */
    fun delete(id: Long) {
        viewModelScope.launch {
            runStorageAction("delete recording id=$id") {
                repository.delete(id)
            }
        }
    }

    /** Persists a transcript (recognizer output or a user correction). Recorder-private. */
    fun saveTranscript(
        id: Long,
        text: String,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runStorageAction("save transcript for recording id=$id") {
                repository.updateTranscript(id, text)
            }
        }
    }

    override fun onCleared() {
        stopTicker()
        stopWaveformSampler()
        _waveformLevels.value = emptyList()
        if (_isRecording.value || audioRecorder.isRecording) {
            audioRecorder.discard()
        }
    }

    private fun startTicker() {
        stopTicker()
        ticker =
            viewModelScope.launch {
                while (true) {
                    delay(TICK_MS)
                    _elapsedMs.value = (SystemClock.elapsedRealtime() - takeStartedAtElapsedMs).coerceAtLeast(0L)
                }
            }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    private fun startWaveformSampler() {
        stopWaveformSampler()
        waveformSampler =
            viewModelScope.launch {
                while (true) {
                    val raw = withContext(Dispatchers.IO) { audioRecorder.readAmplitude() }
                    _waveformLevels.value = appendWaveformSample(_waveformLevels.value, normalizeAmplitude(raw))
                    delay(WAVEFORM_SAMPLE_MS)
                }
            }
    }

    private fun stopWaveformSampler() {
        waveformSampler?.cancel()
        waveformSampler = null
    }

    private suspend fun cleanupInterruptedRecording(fileName: String) {
        try {
            repository.deleteOrphanFile(fileName)
            _messages.emit(RecorderMessage.RecordingInterrupted)
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: RuntimeException) {
            Log.error(TAG, "Failed cleaning up interrupted recording file", expected)
        }
    }

    private suspend fun saveFinishedTake(
        file: File,
        fileName: String,
        durationMs: Long,
        sizeBytes: Long,
    ) {
        val createdAt = System.currentTimeMillis()
        val title = defaultRecordingTitle(dateLabel(createdAt))
        try {
            repository.upsert(
                Recording(
                    title = title,
                    createdAt = createdAt,
                    durationMs = durationMs,
                    fileName = fileName,
                    sizeBytes = sizeBytes,
                ),
            )
            _messages.emit(RecorderMessage.Saved)
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: RuntimeException) {
            Log.error(TAG, "Failed saving recording row", expected)
            deleteFileQuietly(file)
            _messages.emit(RecorderMessage.RecordFailed)
        }
    }

    private suspend fun deleteFileQuietly(file: File?) {
        if (file == null) return
        withContext(Dispatchers.IO) {
            if (file.exists() && !file.delete()) {
                Log.status(TAG, "Failed to delete unsaved recording file")
            }
        }
    }

    private suspend fun runStorageAction(
        label: String,
        action: suspend () -> Unit,
    ) {
        try {
            action()
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: IOException) {
            Log.error(TAG, "I/O error during $label", expected)
            AppMessages.show(getApplication<Application>().getString(R.string.storage_error))
        } catch (expected: RuntimeException) {
            Log.error(TAG, "Storage error during $label", expected)
            AppMessages.show(getApplication<Application>().getString(R.string.storage_error))
        }
    }

    private fun dateLabel(epochMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochMillis))

    /** State-survival keys and ticker periods for [RecorderViewModel]. */
    companion object {
        private const val TAG = "RecorderViewModel"
        private const val TICK_MS = 200L
        private const val WAVEFORM_SAMPLE_MS = 60L

        /** SavedStateHandle key preserving the in-app search query across process death. */
        const val KEY_SEARCH_QUERY = "search_query"

        /** SavedStateHandle key recording an active take's filename for orphan cleanup on process death. */
        const val KEY_ACTIVE_RECORDING_FILE = "active_recording_file"
    }
}

/** Factory binding [RecorderViewModel] to [RecorderRepository] and [SavedStateHandle]. */
class RecorderViewModelFactory(
    private val application: Application,
    private val repository: RecorderRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(
        modelClass: Class<T>,
        extras: CreationExtras,
    ): T {
        require(modelClass.isAssignableFrom(RecorderViewModel::class.java)) {
            "Unexpected ViewModel class: $modelClass"
        }
        return RecorderViewModel(application, repository, extras.createSavedStateHandle()) as T
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(RecorderViewModel::class.java)) {
            "Unexpected ViewModel class: $modelClass"
        }
        return RecorderViewModel(application, repository) as T
    }
}
