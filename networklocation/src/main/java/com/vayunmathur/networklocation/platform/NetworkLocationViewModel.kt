package com.vayunmathur.networklocation.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Startup state holder for `:networklocation`.
 *
 * Checks offline-database availability off the main thread so `Route.Loading`
 * resolves directly to `Route.Status` or `Route.Setup` without flashing the
 * wrong screen or performing disk I/O during composition.
 */
class NetworkLocationViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext

    private val _allDatabasesPresent = MutableStateFlow(false)

    /** Whether every required offline database is installed and valid on disk. */
    val allDatabasesPresent: StateFlow<Boolean> = _allDatabasesPresent.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once initial database presence checking completes — even when missing. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val present = withContext(Dispatchers.IO) {
                    OfflineDatabases.allPresent(appContext)
                }
                _allDatabasesPresent.value = present
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                _allDatabasesPresent.value = false
            } finally {
                _hasLoaded.value = true
            }
        }
    }
}
