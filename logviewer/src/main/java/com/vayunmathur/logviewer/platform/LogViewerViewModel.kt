package com.vayunmathur.logviewer.platform

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogDocument
import com.vayunmathur.logviewer.domain.LogLevel
import com.vayunmathur.logviewer.provider.BlobProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.PrintStream

/**
 * Holds the loaded log and the parts of the screen the user changes: active logcat filters, font
 * size, and any save-error stack trace.
 *
 * ViewModel survives rotation, and [savedStateHandle] persists active logcat filters, pinched font
 * size, and any displayed save-error trace across process death.
 *
 * Loading happens off the main thread via [runInterruptible] on [Dispatchers.IO], so a superseded
 * filter reload interrupts an in-flight `logcat` subprocess promptly.
 */
internal class LogViewerViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(application) {
    private val _state =
        MutableStateFlow(
            LogViewerUiState(stackTrace = savedStateHandle[KEY_STACK_TRACE]),
        )
    val state: StateFlow<LogViewerUiState> = _state.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * True once the initial logcat buffer or error report load settles (whether
     * loaded with lines, loaded empty, or unavailable).
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private var document: LogDocument? = null
    private var started = false
    private var loadJob: Job? = null

    /** The parts of the chrome that depend on what was actually loaded. */
    data class Chrome(
        val showReportButton: Boolean = false,
        val extraActions: List<ExtraAction> = emptyList(),
        val logcat: LogcatFilters? = null,
    )

    /** Restores previously saved logcat filters after process recreation, or null if none exist. */
    fun savedLogcatFilters(): LogcatFilters? {
        val buffers = savedStateHandle.get<ArrayList<String>>(KEY_LOGCAT_BUFFERS) ?: return null
        val levelPriority = savedStateHandle.get<Int>(KEY_LOGCAT_LEVEL) ?: return null
        val filterRegex = savedStateHandle.get<String>(KEY_LOGCAT_FILTER_REGEX).orEmpty()
        val validBuffers = buffers.filter { it in LogcatReader.ALL_BUFFERS }.ifEmpty { LogcatReader.DEFAULT_BUFFERS }
        val safeRegex = if (LogcatReader.isValidFilterRegex(filterRegex)) filterRegex else ""
        return LogcatFilters(
            buffers = validBuffers,
            level = LogLevel.ofPriority(levelPriority),
            filterRegex = safeRegex,
        )
    }

    fun start(
        loader: suspend () -> LogLoadResult,
        chrome: suspend (LogDocument) -> Chrome,
    ) {
        if (started) return
        started = true
        load(loader, chrome)
    }

    /**
     * Re-reads logcat with new [filters] in place. The current log stays on screen under a progress
     * bar until the new one arrives, and a newer change cancels one still in flight.
     */
    fun reload(
        filters: LogcatFilters,
        loader: suspend () -> LogLoadResult,
        chrome: suspend (LogDocument) -> Chrome,
    ) {
        persistFilters(filters)
        _state.update { it.copy(logcat = filters, refreshing = true) }
        load(loader, chrome)
    }

    private fun load(
        loader: suspend () -> LogLoadResult,
        chrome: suspend (LogDocument) -> Chrome,
    ) {
        loadJob?.cancel()
        loadJob =
            viewModelScope.launch {
                // Both run on IO: `chrome` decides whether "More info" applies, which means reading
                // /data/tombstones.
                val loadedOutcome =
                    withContext(Dispatchers.IO) {
                        when (val result = loader()) {
                            is LogLoadResult.Unavailable -> result to null
                            is LogLoadResult.Loaded -> result to chrome(result.document)
                        }
                    }
                when (val result = loadedOutcome.first) {
                    is LogLoadResult.Unavailable ->
                        _state.update {
                            it.copy(
                                loading = false,
                                refreshing = false,
                                unavailable = true,
                                unavailableMessageRes = result.messageRes,
                            )
                        }

                    is LogLoadResult.Loaded -> {
                        val loaded = result.document
                        document = loaded
                        val resolved = loadedOutcome.second ?: Chrome()
                        resolved.logcat?.let(::persistFilters)
                        val previous = _state.value
                        val savedFont = savedStateHandle.get<Float>(KEY_FONT_SIZE_SP)?.coerceIn(MIN_SP, MAX_SP)
                        val fontSize =
                            when {
                                !previous.loading -> previous.fontSizeSp
                                savedFont != null -> savedFont
                                else -> loaded.kind.initialFontSizeSp
                            }
                        _state.value =
                            LogViewerUiState(
                                loading = false,
                                title = loaded.title,
                                sourcePackage = loaded.sourcePackage,
                                lines = loaded.lines,
                                kind = loaded.kind,
                                fontSizeSp = fontSize,
                                showReportButton = resolved.showReportButton,
                                snapshotFileName = LogDocument.snapshotFileName(loaded.title),
                                logcat = resolved.logcat,
                                extraActions = resolved.extraActions,
                                stackTrace = previous.stackTrace,
                            )
                    }
                }
                _hasLoaded.value = true
            }
    }

    fun zoom(factor: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        _state.update {
            val next = (it.fontSizeSp * factor).coerceIn(MIN_SP, MAX_SP)
            savedStateHandle[KEY_FONT_SIZE_SP] = next
            it.copy(fontSizeSp = next)
        }
    }

    fun dismissStackTrace() {
        savedStateHandle.remove<String>(KEY_STACK_TRACE)
        _state.update { it.copy(stackTrace = null) }
    }

    /** The clipboard text, or null if nothing is loaded. Truncation is reported by the caller. */
    fun clipText(): LogDocument.ClipText? = document?.clipText()

    /** Off the main thread: compressing a multi-megabyte log is long enough to drop frames. */
    suspend fun shareUri(): Uri? {
        val loaded = document ?: return null
        val fileName = _state.value.snapshotFileName
        return withContext(Dispatchers.Default) {
            try {
                BlobProvider.getUri(fileName) { out ->
                    out.bufferedWriter(Charsets.UTF_8).use { loaded.writeSnapshot(it) }
                }
            } catch (e: IOException) {
                Log.error(TAG, "unable to prepare shared log snapshot", e)
                null
            }
        }
    }

    /**
     * Writes the log to the document the user picked.
     *
     * Failures are shown as a dialog with the stack trace in it rather than a one-line message,
     * because the interesting part of "could not write" is which exception it was.
     */
    fun save(uri: Uri) {
        val loaded = document ?: return
        val fileName = _state.value.snapshotFileName
        val context = getApplication<Application>()
        viewModelScope.launch {
            val failure =
                withContext(Dispatchers.IO) {
                    try {
                        val stream =
                            context.contentResolver.openOutputStream(uri)
                                ?: return@withContext OpenFailed
                        stream.bufferedWriter(Charsets.UTF_8).use { loaded.writeSnapshot(it) }
                        null
                    } catch (e: IOException) {
                        Log.error(TAG, "unable to save log to $uri", e)
                        e
                    } catch (e: SecurityException) {
                        Log.error(TAG, "permission denied saving log to $uri", e)
                        e
                    } catch (e: IllegalArgumentException) {
                        Log.error(TAG, "invalid destination uri $uri", e)
                        e
                    }
                }
            when (failure) {
                null -> AppMessages.show(context.getString(R.string.toast_saved, fileName))
                OpenFailed -> AppMessages.show(context.getString(R.string.toast_unable_to_open_file))
                else -> {
                    val trace = stackTraceOf(failure)
                    savedStateHandle[KEY_STACK_TRACE] = trace.take(MAX_SAVED_STACK_TRACE_CHARS)
                    _state.update { it.copy(stackTrace = trace) }
                }
            }
        }
    }

    private fun persistFilters(filters: LogcatFilters) {
        savedStateHandle[KEY_LOGCAT_BUFFERS] = ArrayList(filters.buffers)
        savedStateHandle[KEY_LOGCAT_LEVEL] = filters.level.priority
        savedStateHandle[KEY_LOGCAT_FILTER_REGEX] = filters.filterRegex
    }

    private companion object {
        const val TAG = "LogViewerViewModel"
        const val MIN_SP = 2f
        const val MAX_SP = 24f
        const val MAX_SAVED_STACK_TRACE_CHARS = 16_384

        const val KEY_LOGCAT_BUFFERS = "logcat_buffers"
        const val KEY_LOGCAT_LEVEL = "logcat_level"
        const val KEY_LOGCAT_FILTER_REGEX = "logcat_filter_regex"
        const val KEY_FONT_SIZE_SP = "font_size_sp"
        const val KEY_STACK_TRACE = "stack_trace"

        /** A `null` ParcelFileDescriptor is not an exception, but it is still a failure. */
        val OpenFailed = IOException("openOutputStream returned null")

        fun stackTraceOf(t: Throwable): String {
            val out = java.io.ByteArrayOutputStream(1000)
            t.printStackTrace(PrintStream(out))
            return out.toString()
        }
    }
}
