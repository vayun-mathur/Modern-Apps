package com.vayunmathur.translate.platform

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The translator load state machine: [TranslatorLoadState.Loading] only while
 * an attempt is running, and every attempt terminates in
 * [TranslatorLoadState.Ready] or [TranslatorLoadState.Failed].
 *
 * Callers drive attempts explicitly — ViewModel init, the text/camera/image
 * pages entering (once the download gate passes), and user retry — so a
 * [TranslatorLoadState.Failed] result never auto-loops, and concurrent
 * attempts coalesce into the one already in flight instead of double-loading
 * the model.
 */
class TranslatorLoader(
    private val onFailure: (Throwable) -> Unit = {},
    private val loadAttempt: suspend () -> Boolean,
) {
    private val _state = MutableStateFlow(TranslatorLoadState.Loading)
    val state: StateFlow<TranslatorLoadState> = _state.asStateFlow()

    private val guard = Mutex()
    private var inFlight: CompletableDeferred<Boolean>? = null

    /**
     * Run one load attempt (or join the one already running) and return
     * whether the translator is ready. A `false` return — files still
     * missing, native session failed to open, or the attempt threw — lands
     * in [TranslatorLoadState.Failed], never back in Loading.
     */
    suspend fun load(): Boolean {
        val deferred: CompletableDeferred<Boolean>
        val owner: Boolean
        guard.withLock {
            if (_state.value == TranslatorLoadState.Ready) return true
            val existing = inFlight
            if (existing != null) {
                deferred = existing
                owner = false
            } else {
                deferred = CompletableDeferred()
                inFlight = deferred
                _state.value = TranslatorLoadState.Loading
                owner = true
            }
        }
        if (!owner) return deferred.await()

        val ready = runAttempt(deferred)
        guard.withLock {
            _state.value =
                if (ready) TranslatorLoadState.Ready else TranslatorLoadState.Failed
            if (inFlight === deferred) inFlight = null
        }
        deferred.complete(ready)
        return ready
    }

    // Engine/native init may throw LinkageError or undocumented RuntimeExceptions;
    // any failure reports through onFailure and terminates in Failed.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun runAttempt(deferred: CompletableDeferred<Boolean>): Boolean =
        try {
            loadAttempt()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                guard.withLock {
                    if (inFlight === deferred) inFlight = null
                    if (_state.value == TranslatorLoadState.Loading) {
                        _state.value = TranslatorLoadState.Failed
                    }
                }
            }
            deferred.cancel()
            throw e
        } catch (e: LinkageError) {
            onFailure(e)
            false
        } catch (e: Exception) {
            onFailure(e)
            false
        }
}
