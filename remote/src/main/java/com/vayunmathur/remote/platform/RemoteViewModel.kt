package com.vayunmathur.remote.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.remote.R
import com.vayunmathur.remote.data.RemotePrefs
import com.vayunmathur.remote.domain.ConnectionStatus
import com.vayunmathur.remote.domain.DiscoveredTv
import com.vayunmathur.remote.domain.InputMode
import com.vayunmathur.remote.domain.PairingUiState
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.SavedTv
import com.vayunmathur.remote.domain.TvKeyCode
import com.vayunmathur.remote.domain.TvSessionState
import com.vayunmathur.remote.network.Networking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Coordinates local TV preferences, mDNS discovery, pairing, and live remote sessions. */
class RemoteViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val prefs = RemotePrefs(application)
    private val networking = Networking(application, prefs)

    private val _hasLoaded = MutableStateFlow(false)
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val _initialDeviceId = MutableStateFlow<String?>(null)
    val initialDeviceId: StateFlow<String?> = _initialDeviceId.asStateFlow()

    private val _pendingOpenDeviceId = MutableStateFlow<String?>(null)
    val pendingOpenDeviceId: StateFlow<String?> = _pendingOpenDeviceId.asStateFlow()

    val savedTvs: StateFlow<List<SavedTv>> =
        prefs.savedTvs.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val discoveredTvs: StateFlow<List<DiscoveredTv>> = networking.discoveredTvs
    val isRefreshing: StateFlow<Boolean> = networking.isRefreshing
    val localNetworkBlocked: StateFlow<Boolean> = networking.localNetworkBlocked
    val sessionState: StateFlow<TvSessionState> = networking.sessionState
    val pairingState: StateFlow<PairingUiState> = networking.pairingState

    val inputMode: StateFlow<InputMode> =
        prefs.inputMode.stateIn(viewModelScope, SharingStarted.Eagerly, InputMode.DPAD)

    val hardwareVolumeKeys: StateFlow<Boolean> =
        prefs.hardwareVolumeKeys.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val nearbyUnpairedTvs: StateFlow<List<DiscoveredTv>> =
        combine(savedTvs, discoveredTvs) { saved, discovered ->
            val savedHosts = saved.map { "${it.host}:${it.port}" }.toSet()
            discovered.filterNot { "${it.host}:${it.port}" in savedHosts }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch {
            val snap = prefs.readStartupSnapshot()
            _initialDeviceId.value = snap.lastDeviceId?.takeIf { id -> snap.savedTvs.any { it.id == id } }
            _hasLoaded.value = true
        }
    }

    fun setDiscoveryActive(active: Boolean) {
        if (active) networking.startDiscovery() else networking.stopDiscovery()
    }

    fun refreshDiscovery() {
        networking.restartDiscovery()
    }

    fun requestOpenDevice(deviceId: String?) {
        if (!deviceId.isNullOrBlank()) {
            _pendingOpenDeviceId.value = deviceId
        }
    }

    fun consumeOpenDevice() {
        _pendingOpenDeviceId.value = null
    }

    fun connectTo(deviceId: String) {
        val tv = savedTvs.value.firstOrNull { it.id == deviceId } ?: return
        if (sessionState.value.deviceId == tv.id &&
            sessionState.value.status in
            setOf(ConnectionStatus.CONNECTED, ConnectionStatus.CONNECTING)
        ) {
            return
        }
        viewModelScope.launch { prefs.setLastDeviceId(tv.id) }
        networking.connect(tv)
    }

    fun reconnectCurrent(deviceId: String) {
        val tv = savedTvs.value.firstOrNull { it.id == deviceId } ?: return
        networking.connect(tv)
    }

    fun disconnect() {
        networking.disconnect()
    }

    fun sendKey(
        keyCode: Int,
        direction: RemoteProtocol.KeyDirection = RemoteProtocol.KeyDirection.SHORT,
    ) {
        if (direction == RemoteProtocol.KeyDirection.SHORT && isVolumeKey(keyCode)) {
            networking.sendVolumeKey(keyCode)
        } else {
            networking.sendKey(keyCode, direction)
        }
    }

    fun canInterceptHardwareVolume(): Boolean =
        hardwareVolumeKeys.value && sessionState.value.status == ConnectionStatus.CONNECTED

    private fun isVolumeKey(keyCode: Int): Boolean =
        keyCode == TvKeyCode.VOLUME_UP ||
            keyCode == TvKeyCode.VOLUME_DOWN ||
            keyCode == TvKeyCode.VOLUME_MUTE

    fun sendText(
        text: String,
        onSent: () -> Unit = {},
    ) {
        if (text.isEmpty()) return
        viewModelScope.launch {
            if (networking.sendText(text)) {
                AppMessages.show(getApplication<Application>().getString(R.string.msg_text_sent))
                onSent()
            }
        }
    }

    fun launchApp(
        name: String,
        appLink: String,
        onLaunched: () -> Unit = {},
    ) {
        if (appLink.isBlank()) return
        viewModelScope.launch {
            if (networking.launchApp(appLink)) {
                AppMessages.show(getApplication<Application>().getString(R.string.msg_app_launched, name))
                onLaunched()
            }
        }
    }

    fun startPairing(
        host: String,
        port: Int,
        name: String,
    ) {
        networking.startPairing(host, port, name)
    }

    fun submitPairingCode(
        code: String,
        onPaired: (SavedTv) -> Unit,
    ) {
        viewModelScope.launch {
            val tv = networking.submitPairingCode(code) ?: return@launch
            AppMessages.show(getApplication<Application>().getString(R.string.msg_paired, tv.name))
            networking.connect(tv)
            onPaired(tv)
        }
    }

    fun cancelPairing() {
        networking.cancelPairing()
    }

    fun forgetTv(
        deviceId: String,
        onDone: () -> Unit = {},
    ) {
        val name =
            savedTvs.value
                .firstOrNull { it.id == deviceId }
                ?.name
                .orEmpty()
        if (sessionState.value.deviceId == deviceId) {
            networking.disconnect()
        }
        viewModelScope.launch {
            prefs.removeSavedTv(deviceId)
            if (name.isNotBlank()) {
                AppMessages.show(getApplication<Application>().getString(R.string.msg_tv_forgotten, name))
            }
            onDone()
        }
    }

    fun setInputMode(mode: InputMode) {
        viewModelScope.launch { prefs.setInputMode(mode) }
    }

    fun toggleHardwareVolumeKeys() {
        val next = !hardwareVolumeKeys.value
        viewModelScope.launch { prefs.setHardwareVolumeKeys(next) }
    }

    override fun onCleared() {
        networking.shutdown()
        super.onCleared()
    }
}
