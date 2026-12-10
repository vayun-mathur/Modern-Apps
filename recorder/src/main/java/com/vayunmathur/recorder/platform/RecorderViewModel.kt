package com.vayunmathur.recorder.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.recorder.data.RecorderRepository
import com.vayunmathur.recorder.data.Recording
import com.vayunmathur.recorder.domain.defaultRecordingTitle
import com.vayunmathur.recorder.domain.recordingFileName
import com.vayunmathur.recorder.domain.sanitiseTitle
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
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One-shot messages for the UI (saved / failed): collected by the list page into the messenger. */
sealed interface RecorderMessage {
    /** A take stopped and its row was saved. */
    data object Saved : RecorderMessage

    /** Starting or stopping a take failed; nothing was saved. */
    data object RecordFailed : RecorderMessage

    /** Preparing a recording for playback failed. */
    data object PlaybackFailed : RecorderMessage
}

/**
 * Owns the recordings list state and the live take (recorder + elapsed
 * ticker). Playback state lives in the detail page beside its player;
 * this ViewModel owns persistence (rename/delete/save) only.
 */
class RecorderViewModel(
    application: Application,
    private val repository: RecorderRepository,
) : AndroidViewModel(application) {
    private val audioRecorder = AudioRecorder(application)

    private val _hasLoaded = MutableStateFlow(false)
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    val recordings: StateFlow<List<Recording>> =
        repository.recordings
            .onEach { _hasLoaded.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _messages = MutableSharedFlow<RecorderMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<RecorderMessage> = _messages.asSharedFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private var ticker: Job? = null

    /** Elapsed ticker period while recording. */
    private companion object {
        const val TICK_MS = 200L
    }

    private var takeStartedAtMs: Long = 0L
    private var pendingFile: File? = null
    private var pendingFileName: String = ""

    fun recordingFlow(id: Long): Flow<Recording?> = repository.recordingFlow(id)

    suspend fun recording(id: Long): Recording? = repository.getById(id)

    /** File backing [recording], for playback and sharing. */
    fun fileFor(recording: Recording): File = repository.fileFor(recording)

    /**
     * Starts a take. The caller must already hold RECORD_AUDIO; a device
     * refusal reports [RecorderMessage.RecordFailed] and stays idle.
     */
    fun startRecording() {
        if (_isRecording.value) return
        val now = System.currentTimeMillis()
        pendingFileName = recordingFileName(now)
        val file = repository.newRecordingFile(pendingFileName)
        if (!audioRecorder.start(file)) {
            _messages.tryEmit(RecorderMessage.RecordFailed)
            return
        }
        pendingFile = file
        takeStartedAtMs = now
        _elapsedMs.value = 0L
        _isRecording.value = true
        ticker =
            viewModelScope.launch {
                while (true) {
                    delay(TICK_MS)
                    _elapsedMs.value = System.currentTimeMillis() - takeStartedAtMs
                }
            }
    }

    /** Stops the running take and saves it as a new recording row. */
    fun stopRecording() {
        if (!_isRecording.value) return
        ticker?.cancel()
        ticker = null
        _isRecording.value = false
        val fileName = pendingFileName
        viewModelScope.launch {
            val take = withContext(Dispatchers.IO) { audioRecorder.stop() }
            val file = pendingFile
            pendingFile = null
            if (take == null || file == null || !file.exists()) {
                file?.delete()
                _messages.emit(RecorderMessage.RecordFailed)
                return@launch
            }
            val createdAt = System.currentTimeMillis()
            val title = defaultRecordingTitle(dateLabel(createdAt))
            repository.upsert(
                Recording(
                    title = title,
                    createdAt = createdAt,
                    durationMs = take.durationMs,
                    fileName = fileName,
                    sizeBytes = file.length(),
                ),
            )
            _messages.emit(RecorderMessage.Saved)
        }
    }

    /** Renames a recording; blank titles are rejected without touching the row. */
    fun rename(
        id: Long,
        rawTitle: String,
    ) {
        val title = sanitiseTitle(rawTitle) ?: return
        viewModelScope.launch { repository.rename(id, title) }
    }

    /** Deletes a recording row and its audio file. */
    fun delete(id: Long) {
        viewModelScope.launch { repository.delete(id) }
    }

    /** Persists a transcript (recognizer output or a user correction). Recorder-private. */
    fun saveTranscript(
        id: Long,
        text: String,
    ) {
        viewModelScope.launch(Dispatchers.IO) { repository.updateTranscript(id, text) }
    }

    /** Reports a playback failure from the detail page through the shared message channel. */
    fun onPlaybackFailed() {
        _messages.tryEmit(RecorderMessage.PlaybackFailed)
    }

    override fun onCleared() {
        ticker?.cancel()
        if (_isRecording.value) audioRecorder.discard()
    }

    private fun dateLabel(epochMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochMillis))
}

/** Factory binding [RecorderViewModel] to the process-wide [RecorderRepository]. */
class RecorderViewModelFactory(
    private val application: Application,
    private val repository: RecorderRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = RecorderViewModel(application, repository) as T
}
