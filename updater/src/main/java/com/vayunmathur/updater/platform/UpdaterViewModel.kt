package com.vayunmathur.updater.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.updater.domain.UpdateComparison
import com.vayunmathur.updater.domain.UpdateMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ViewModel for the updater screen: current build, check state and settings. */
class UpdaterViewModel(application: Application) : AndroidViewModel(application) {

    private val store = DataStoreUtils.getInstance(application)

    private var autoInstallTouched = false
    private var meteredAllowedTouched = false
    private var manualCheckCompleted = false

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * True once initial running-build and persisted preference reads finish
     * (even when the running build is unreadable or no check has ever run).
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    var state by mutableStateOf(UpdaterUiState())
        private set

    init {
        viewModelScope.launch {
            try {
                val current = SystemBuild.current()
                val availableBuild = store.getStringAwait(UpdaterPreferences.AVAILABLE_BUILD)
                val availableDate = store.getLongAwait(UpdaterPreferences.AVAILABLE_BUILD_DATE) ?: 0L
                val persisted = if (!availableBuild.isNullOrEmpty() && availableDate > 0L) {
                    UpdateMetadata(availableBuild, availableDate)
                } else {
                    null
                }
                // Restore the update an earlier check found, but only while it is still newer
                // than what is running: after the reboot into it, the same persisted entry is
                // stale and must not be offered again. An unreadable running build proves
                // nothing either way, so nothing is offered then — the same fail-closed
                // direction UpdateChecker and SystemBuild.current take — and the persisted
                // entry is left in place for a later init that can read the build and judge
                // it. Offering it sight-unseen would offer the very build the device may
                // already have rebooted into.
                val available = persisted?.takeIf {
                    current != null && UpdateComparison.isNewer(current, it)
                }
                if (!manualCheckCompleted && persisted != null && available == null && current != null) {
                    store.setString(UpdaterPreferences.AVAILABLE_BUILD, "")
                    store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, 0L)
                }
                val loadedAutoInstall = store.getBooleanAwait(UpdaterPreferences.AUTO_INSTALL, default = true)
                val loadedMeteredAllowed = store.getBooleanAwait(
                    UpdaterPreferences.METERED_ALLOWED,
                    default = false,
                )
                val loadedLastChecked = store.getLongAwait(UpdaterPreferences.LAST_CHECKED) ?: 0L
                state = state.copy(
                    currentBuild = current?.build.orEmpty(),
                    available = if (manualCheckCompleted) state.available else available,
                    autoInstall = if (autoInstallTouched) state.autoInstall else loadedAutoInstall,
                    meteredAllowed = if (meteredAllowedTouched) state.meteredAllowed else loadedMeteredAllowed,
                    lastCheckedMillis = if (manualCheckCompleted) state.lastCheckedMillis else loadedLastChecked,
                )
            } finally {
                _hasLoaded.value = true
            }
        }
    }

    fun checkNow() {
        if (state.checking) return
        state = state.copy(checking = true, lastFailure = null)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { UpdateChecker.check() }
            val now = System.currentTimeMillis()
            state = when (result) {
                is UpdateChecker.Result.Available -> {
                    manualCheckCompleted = true
                    store.setLong(UpdaterPreferences.LAST_CHECKED, now)
                    store.setString(UpdaterPreferences.AVAILABLE_BUILD, result.metadata.build)
                    store.setLong(
                        UpdaterPreferences.AVAILABLE_BUILD_DATE,
                        result.metadata.buildDateUtcSeconds,
                    )
                    state.copy(
                        checking = false,
                        available = result.metadata,
                        lastCheckedMillis = now,
                    )
                }

                UpdateChecker.Result.UpToDate -> {
                    manualCheckCompleted = true
                    store.setLong(UpdaterPreferences.LAST_CHECKED, now)
                    store.setString(UpdaterPreferences.AVAILABLE_BUILD, "")
                    store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, 0L)
                    state.copy(
                        checking = false,
                        available = null,
                        lastCheckedMillis = now,
                    )
                }

                // A failed check learned nothing: the timestamp and any previously found
                // update stay as the last successful check left them, so a later restart
                // cannot turn this failure into "up to date".
                is UpdateChecker.Result.Failed -> state.copy(
                    checking = false,
                    lastFailure = result.reason,
                )
            }
        }
    }

    fun setAutoInstall(enabled: Boolean) {
        autoInstallTouched = true
        state = state.copy(autoInstall = enabled)
        viewModelScope.launch { store.setBoolean(UpdaterPreferences.AUTO_INSTALL, enabled) }
    }

    fun setMeteredAllowed(allowed: Boolean) {
        meteredAllowedTouched = true
        state = state.copy(meteredAllowed = allowed)
        viewModelScope.launch { store.setBoolean(UpdaterPreferences.METERED_ALLOWED, allowed) }
    }
}

/** UI state for the updater screen, including the available update, if any. */
data class UpdaterUiState(
    /** `ro.build.version.incremental`, or empty when it could not be read. */
    val currentBuild: String = "",
    val checking: Boolean = false,
    /** Non-null when a newer build exists. */
    val available: UpdateMetadata? = null,
    /** Epoch millis, or 0 when no check has ever succeeded. */
    val lastCheckedMillis: Long = 0L,
    /**
     * Why the last check failed, or null. Shown verbatim rather than flattened to "try again":
     * "could not reach https://..." and "server did not return a metadata line" are different
     * problems and the second one is ours, not the network's.
     */
    val lastFailure: String? = null,
    val autoInstall: Boolean = true,
    val meteredAllowed: Boolean = false,
)
