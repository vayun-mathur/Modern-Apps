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
 * This exists because the load used to be a single check in
 * `TranslateViewModel.init`: the ViewModel is created before the
 * `InitialModelDownloadChecker` gate in MainActivity finishes, so on a first
 * run (or any run where the model arrives after the ViewModel) that one check
 * read "not downloaded yet", latched `translationAvailable = false`, and
 * nothing ever checked again — the text screen then showed
 * "Loading translator…" forever, with no error and no retry. The same latch
 * wedged an engine whose native session failed to open: one failure, never
 * re-attempted.
 *
 * Callers drive attempts explicitly — ViewModel init, the text page entering
 * (i.e. the download gate having just passed), and the user's retry — so a
 * [Failed] result never auto-loops, and concurrent attempts coalesce into
 * the one already in flight instead of double-loading the model.
 */
class TranslatorLoader(private val loadAttempt: suspend () -> Boolean) {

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

        val ready = try {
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
        } catch (e: Throwable) {
            // An engine load that throws (including native linkage Errors)
            // is an init failure, not a hang: surface it as the same
            // terminal Failed state as a false return.
            false
        }
        guard.withLock {
            _state.value =
                if (ready) TranslatorLoadState.Ready else TranslatorLoadState.Failed
            if (inFlight === deferred) inFlight = null
        }
        deferred.complete(ready)
        return ready
    }
}
