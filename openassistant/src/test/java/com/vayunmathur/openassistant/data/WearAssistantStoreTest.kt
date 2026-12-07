package com.vayunmathur.openassistant.data

import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.openassistant.WearAssistantAnswer
import com.vayunmathur.openassistant.domain.WearQueryEvent
import com.vayunmathur.openassistant.domain.WearQueryState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearAssistantStoreTest {
    @Test
    fun onlyThePendingAnswerApplies() {
        val store = WearAssistantStore()
        store.dispatch(WearQueryEvent.MicTapped)
        store.dispatch(WearQueryEvent.FinalReceived("hello"))
        store.expectAnswer("q1")
        // Stale answer for another query: dropped, still thinking.
        store.applyAnswer(WearAssistantAnswer(id = "other", text = "stale"))
        assertEquals(WearQueryState.Thinking("hello"), store.queryState.value)
        store.applyAnswer(WearAssistantAnswer(id = "q1", text = "Hi there."))
        assertEquals(WearQueryState.Speaking("hello", "Hi there."), store.queryState.value)
    }

    @Test
    fun errorAnswerFailsTheQuery() {
        val store = WearAssistantStore()
        store.dispatch(WearQueryEvent.MicTapped)
        store.dispatch(WearQueryEvent.FinalReceived("hello"))
        store.expectAnswer("q1")
        store.applyAnswer(WearAssistantAnswer(id = "q1", error = "Inference timed out."))
        assertEquals(WearQueryState.Failed("Inference timed out."), store.queryState.value)
    }

    @Test
    fun linkDeathWhileThinkingFailsHonestly() {
        val store = WearAssistantStore()
        store.setLinkState(WearLinkState.Connected("Pixel"))
        assertTrue(store.linkConnected)
        store.dispatch(WearQueryEvent.MicTapped)
        store.dispatch(WearQueryEvent.FinalReceived("hello"))
        store.expectAnswer("q1")
        store.setLinkState(WearLinkState.Unavailable)
        assertFalse(store.linkConnected)
        assertEquals(
            WearQueryState.Failed("Phone not reachable. Check that your phone is nearby and awake."),
            store.queryState.value,
        )
    }

    @Test
    fun linkDeathWhileIdleKeepsRestingState() {
        val store = WearAssistantStore()
        store.setLinkState(WearLinkState.NotInstalled)
        assertEquals(WearQueryState.Idle, store.queryState.value)
        assertFalse(store.linkConnected)
    }
}
