package com.vayunmathur.auto.domain

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.auto.data.PinnedAppsPrefs
import com.vayunmathur.auto.platform.CarAppDiscovery
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row in the pin picker: the app plus its pinned rank (null = unpinned). */
data class PinnedAppRow(
    val app: DiscoveredApp,
    val rank: Int?,
)

/**
 * The phone pin picker state: every discovered car app plus the pinned order.
 *
 * Toggle pins/unpins (guarding the max-5 cap, reporting rejection so the UI
 * can snackbar); move reorders. Discovery runs off the main thread on
 * [Dispatchers.IO]; all writes go through [PinnedAppsPrefs].
 */
@androidx.car.app.annotations.ExperimentalCarApi
class PinnedAppsViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val context: Context get() = getApplication<Application>().applicationContext

    private val _allApps = MutableStateFlow<List<DiscoveredApp>>(emptyList())

    /** Every discovered car app, in label order. */
    val allApps: StateFlow<List<DiscoveredApp>> = _allApps

    /** Ordered pinned ids, intersected with the discovered set. */
    val pinnedIds: StateFlow<List<String>> =
        PinnedAppsPrefs
            .pinnedFlow(context)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    /** Picker rows: pinned first in dock order, then the rest in label order. */
    val rows: StateFlow<List<PinnedAppRow>> =
        combine(_allApps, pinnedIds) { apps, pinned ->
            val rankById = pinned.withIndex().associate { (index, id) -> id to index }
            val pinnedRows =
                pinned.mapNotNull { id ->
                    apps.firstOrNull { it.id == id }?.let { PinnedAppRow(it, rankById[id]) }
                }
            val unpinned = apps.filter { it.id !in rankById }.map { PinnedAppRow(it, null) }
            pinnedRows + unpinned
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    /** Emits ids the toggle rejected (dock full); the UI snackbars on these. */
    private val _rejected = MutableStateFlow<String?>(null)
    val rejected: StateFlow<String?> = _rejected

    private val _hasLoaded = MutableStateFlow(false)

    /** True once initial car-app discovery and pinned-order DataStore read finish (even when empty). */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                _allApps.value = queryAppsOffMain()
                runCatching { PinnedAppsPrefs.pinnedFlow(context).first() }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        Log.status(TAG, "initial pinned-apps read failed", err)
                    }
            } finally {
                _hasLoaded.value = true
            }
        }
    }

    /** Re-runs discovery off the main thread (package changes while the picker is open). */
    @androidx.car.app.annotations.ExperimentalCarApi
    fun refresh() {
        viewModelScope.launch {
            _allApps.value = queryAppsOffMain()
        }
    }

    /** Pins or unpins [id]; reports rejection when the dock is full. */
    fun toggle(id: String) {
        viewModelScope.launch {
            if (!PinnedAppsPrefs.toggle(context, id)) {
                _rejected.value = id
            }
        }
    }

    /** Clears a delivered rejection. */
    fun consumeRejected() {
        _rejected.value = null
    }

    /** Moves [id] one step toward the front of the dock. */
    fun moveUp(id: String) {
        viewModelScope.launch {
            PinnedAppsPrefs.moveBy(context, id, -1)
        }
    }

    /** Moves [id] one step toward the back of the dock. */
    fun moveDown(id: String) {
        viewModelScope.launch {
            PinnedAppsPrefs.moveBy(context, id, 1)
        }
    }

    @androidx.car.app.annotations.ExperimentalCarApi
    private suspend fun queryAppsOffMain(): List<DiscoveredApp> =
        withContext(Dispatchers.IO) {
            runCatching { CarAppDiscovery.queryAll(context) }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    Log.status(TAG, "car-app discovery failed", err)
                }.getOrDefault(emptyList())
        }

    private companion object {
        const val TAG = "MaAuto.PinnedAppsVm"
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
