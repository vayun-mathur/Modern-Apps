package com.vayunmathur.rewind.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.rewind.data.RewindPrefs
import com.vayunmathur.rewind.data.RewindRepository
import com.vayunmathur.rewind.data.Segment
import com.vayunmathur.rewind.service.CaptureService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class RewindViewModel(
    app: Application,
    repo: RewindRepository,
    private val prefs: RewindPrefs,
) : AndroidViewModel(app) {
    private val _loaded = MutableStateFlow(false)
    val hasLoaded: StateFlow<Boolean> = _loaded.asStateFlow()
    val segments: StateFlow<List<Segment>> =
        repo.segments.onEach { _loaded.value = true }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val captureEnabled: StateFlow<Boolean> =
        prefs.captureEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()
    fun setQuery(value: String) { _query.value = value }
    fun setCapture(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setEnabled(enabled)
            if (enabled) CaptureService.start(getApplication()) else CaptureService.stop(getApplication())
        }
    }
}

class RewindViewModelFactory(private val app: Application) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return RewindViewModel(app, RewindRepository.get(app), RewindPrefs.get(app)) as T
    }
}
