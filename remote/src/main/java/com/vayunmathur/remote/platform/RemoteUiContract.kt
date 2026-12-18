package com.vayunmathur.remote.platform

import com.vayunmathur.remote.domain.DiscoveredTv
import com.vayunmathur.remote.domain.InputMode
import com.vayunmathur.remote.domain.SavedTv
import com.vayunmathur.remote.domain.TvSessionState

/** Immutable UI state for the TV list screen. */
data class DeviceListUiState(
    val savedTvs: List<SavedTv> = emptyList(),
    val nearbyUnpairedTvs: List<DiscoveredTv> = emptyList(),
    val isScanning: Boolean = false,
    val localNetworkBlocked: Boolean = false,
)

/** Immutable UI state for the active TV remote screen. */
data class RemoteScreenUiState(
    val tv: SavedTv? = null,
    val session: TvSessionState = TvSessionState(),
    val inputMode: InputMode = InputMode.DPAD,
    val hardwareVolumeKeys: Boolean = true,
)
