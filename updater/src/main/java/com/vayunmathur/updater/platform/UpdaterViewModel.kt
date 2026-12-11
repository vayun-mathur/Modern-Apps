package com.vayunmathur.updater.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.updater.R
import com.vayunmathur.updater.domain.UpdateComparison
import com.vayunmathur.updater.domain.UpdateMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private const val TAG = "UpdaterViewModel"
private const val KEY_LAST_FAILURE = "last_failure"

/** ViewModel for the updater screen: current build, check state and settings. */
class UpdaterViewModel
    @JvmOverloads
    constructor(
        application: Application,
        private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ) : AndroidViewModel(application) {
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

        var state by mutableStateOf(
            UpdaterUiState(lastFailure = savedStateHandle[KEY_LAST_FAILURE]),
        )
            private set

        init {
            viewModelScope.launch {
                try {
                    val current = withContext(Dispatchers.IO) { SystemBuild.current() }
                    loadPersistedState(current)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.error(TAG, "failed to load persisted updater state", e)
                } finally {
                    _hasLoaded.value = true
                }
            }
        }

        private suspend fun loadPersistedState(current: UpdateComparison.CurrentBuild?) {
            val available = restoreAvailableUpdate(current)
            val loadedAutoInstall =
                store.getBooleanAwait(UpdaterPreferences.AUTO_INSTALL, default = true)
            val loadedMeteredAllowed =
                store.getBooleanAwait(UpdaterPreferences.METERED_ALLOWED, default = false)
            val loadedLastChecked =
                (store.getLongAwait(UpdaterPreferences.LAST_CHECKED) ?: 0L).coerceAtLeast(0L)
            state =
                state.copy(
                    currentBuild = current?.build.orEmpty(),
                    available = if (manualCheckCompleted) state.available else available,
                    autoInstall = if (autoInstallTouched) state.autoInstall else loadedAutoInstall,
                    meteredAllowed =
                        if (meteredAllowedTouched) state.meteredAllowed else loadedMeteredAllowed,
                    lastCheckedMillis =
                        if (manualCheckCompleted) state.lastCheckedMillis else loadedLastChecked,
                )
        }

        private suspend fun restoreAvailableUpdate(current: UpdateComparison.CurrentBuild?): UpdateMetadata? {
            val availableBuild = store.getStringAwait(UpdaterPreferences.AVAILABLE_BUILD)
            val availableDate = store.getLongAwait(UpdaterPreferences.AVAILABLE_BUILD_DATE) ?: 0L
            val validBuild = availableBuild?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            val persisted =
                if (validBuild != null && availableDate > 0L) {
                    UpdateMetadata(validBuild, availableDate)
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
            val available =
                persisted?.takeIf {
                    current != null && UpdateComparison.isNewer(current, it)
                }
            val isStalePersisted = persisted != null && current != null && available == null
            if (!manualCheckCompleted && isStalePersisted) {
                store.setString(UpdaterPreferences.AVAILABLE_BUILD, "")
                store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, 0L)
            }
            return available
        }

        fun checkNow() {
            if (state.checking) return
            savedStateHandle[KEY_LAST_FAILURE] = null
            state = state.copy(checking = true, lastFailure = null)
            viewModelScope.launch {
                try {
                    val result = withContext(Dispatchers.IO) { UpdateChecker.check() }
                    applyCheckResult(result)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.error(TAG, "failed to persist update check result", e)
                    state = state.copy(checking = false)
                    AppMessages.show(getApplication<Application>().getString(R.string.error_save_preferences))
                }
            }
        }

        private suspend fun applyCheckResult(result: UpdateChecker.Result) {
            val now = System.currentTimeMillis()
            state =
                when (result) {
                    is UpdateChecker.Result.Available -> {
                        manualCheckCompleted = true
                        savedStateHandle[KEY_LAST_FAILURE] = null
                        persistCheckOutcome(now, result.metadata.build, result.metadata.buildDateUtcSeconds)
                        state.copy(
                            checking = false,
                            available = result.metadata,
                            lastCheckedMillis = now,
                            lastFailure = null,
                        )
                    }

                    UpdateChecker.Result.UpToDate -> {
                        manualCheckCompleted = true
                        savedStateHandle[KEY_LAST_FAILURE] = null
                        persistCheckOutcome(now, "", 0L)
                        state.copy(
                            checking = false,
                            available = null,
                            lastCheckedMillis = now,
                            lastFailure = null,
                        )
                    }

                    // A failed check learned nothing: the timestamp and any previously found
                    // update stay as the last successful check left them, so a later restart
                    // cannot turn this failure into "up to date".
                    is UpdateChecker.Result.Failed -> {
                        savedStateHandle[KEY_LAST_FAILURE] = result.reason
                        state.copy(
                            checking = false,
                            lastFailure = result.reason,
                        )
                    }
                }
        }

        private suspend fun persistCheckOutcome(
            checkedAtMillis: Long,
            availableBuild: String,
            availableBuildDate: Long,
        ) {
            try {
                store.setLong(UpdaterPreferences.LAST_CHECKED, checkedAtMillis)
                store.setString(UpdaterPreferences.AVAILABLE_BUILD, availableBuild)
                store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, availableBuildDate)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.error(TAG, "could not persist update check outcome", e)
                AppMessages.show(getApplication<Application>().getString(R.string.error_save_preferences))
            }
        }

        fun setAutoInstall(enabled: Boolean) {
            autoInstallTouched = true
            state = state.copy(autoInstall = enabled)
            persistPreference(UpdaterPreferences.AUTO_INSTALL, enabled)
        }

        fun setMeteredAllowed(allowed: Boolean) {
            meteredAllowedTouched = true
            state = state.copy(meteredAllowed = allowed)
            persistPreference(UpdaterPreferences.METERED_ALLOWED, allowed)
        }

        private fun persistPreference(
            key: String,
            value: Boolean,
        ) {
            viewModelScope.launch {
                try {
                    store.setBoolean(key, value)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.error(TAG, "could not save preference $key", e)
                    AppMessages.show(getApplication<Application>().getString(R.string.error_save_preferences))
                }
            }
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
