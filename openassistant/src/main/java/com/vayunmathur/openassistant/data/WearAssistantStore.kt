package com.vayunmathur.openassistant.data

import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.openassistant.WearAssistantAnswer
import com.vayunmathur.openassistant.domain.WearQueryEvent
import com.vayunmathur.openassistant.domain.WearQueryState
import com.vayunmathur.openassistant.domain.reduceWearQuery
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The watch's OpenAssistant truth: the pure query state machine
 * ([WearQueryState]) plus the conduit link state. Deliberately in-memory
 * only — nothing here is usable without the phone (the model lives
 * there), so there is no offline copy to persist and no fake local
 * answer to show. A cold start honestly rests at Idle with the link
 * down until the conduit publishes otherwise.
 */
class WearAssistantStore {
    private val _linkState = MutableStateFlow<WearLinkState>(WearLinkState.Stopped)
    val linkState: StateFlow<WearLinkState> = _linkState.asStateFlow()

    /** True only while the conduit reports the paired phone reachable. */
    val linkConnected: Boolean get() = _linkState.value is WearLinkState.Connected

    private val _queryState = MutableStateFlow<WearQueryState>(WearQueryState.Idle)
    val queryState: StateFlow<WearQueryState> = _queryState.asStateFlow()

    /** Correlation id of the in-flight query; stale answers never match it. */
    @Volatile
    var pendingQueryId: String? = null
        private set

    @Synchronized
    fun setLinkState(state: WearLinkState) {
        _linkState.value = state
        if (state !is WearLinkState.Connected && _queryState.value is WearQueryState.Thinking) {
            // The link died while the phone was thinking: the answer can
            // never arrive on this session, so fail honestly instead of
            // waiting forever.
            pendingQueryId = null
            dispatch(WearQueryEvent.AnswerFailed("Phone not reachable. Check that your phone is nearby and awake."))
        }
    }

    /** Applies one event to the query state machine. */
    @Synchronized
    fun dispatch(event: WearQueryEvent) {
        _queryState.value = reduceWearQuery(_queryState.value, event)
        if (_queryState.value is WearQueryState.Idle || _queryState.value is WearQueryState.Failed) {
            pendingQueryId = null
        }
    }

    /** Marks [id] as the query whose answer the watch is waiting for. */
    @Synchronized
    fun expectAnswer(id: String) {
        pendingQueryId = id
    }

    /** Applies a phone answer; answers for any other id are stale and dropped. */
    @Synchronized
    fun applyAnswer(answer: WearAssistantAnswer) {
        if (answer.id != pendingQueryId) return
        if (answer.error.isNotBlank()) {
            dispatch(WearQueryEvent.AnswerFailed(answer.error))
        } else {
            dispatch(WearQueryEvent.AnswerReceived(answer.text))
        }
    }

    companion object {
        @Volatile
        private var instance: WearAssistantStore? = null

        /** The process-wide store (bridge and UI must agree on one). */
        fun get(): WearAssistantStore =
            instance ?: synchronized(this) {
                instance ?: WearAssistantStore().also { instance = it }
            }
    }
}
