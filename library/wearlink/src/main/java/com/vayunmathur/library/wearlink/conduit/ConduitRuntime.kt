package com.vayunmathur.library.wearlink.conduit

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Immutable snapshot of conduit health for the Watch status screens. */
data class ConduitSnapshot(
    val linkState: String = ConduitProtocol.STATUS_STOPPED,
    val peerLabel: String? = null,
    val reason: String? = null,
    val registeredApps: Set<String> = emptySet(),
    val registeredPackages: Map<String, String> = emptyMap(),
    val counters: Map<String, ConduitCounters> = emptyMap(),
    val cachedDataItems: Int = 0,
)

/** Process-wide conduit status, written by the host service and read by the Watch UI. */
object ConduitRuntime {
    private val _state = MutableStateFlow(ConduitSnapshot())
    val state: StateFlow<ConduitSnapshot> = _state.asStateFlow()

    fun update(snapshot: ConduitSnapshot) {
        _state.value = snapshot
    }
}
