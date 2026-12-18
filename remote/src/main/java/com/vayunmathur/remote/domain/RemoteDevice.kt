package com.vayunmathur.remote.domain

import kotlinx.serialization.Serializable

/** A Google TV / Android TV paired and persisted locally in [com.vayunmathur.remote.data.RemotePrefs]. */
@Serializable
data class SavedTv(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = RemoteProtocol.DEFAULT_REMOTE_PORT,
    /** Hex SHA-256 fingerprint of the TV's X.509 certificate captured during pairing. */
    val certSha256Hex: String,
    val lastConnectedAtMs: Long = 0L,
)

/** One Google TV / Android TV advertised on the local network via `_androidtvremote2._tcp`. */
data class DiscoveredTv(
    val instanceName: String,
    val displayName: String,
    val host: String,
    val port: Int = RemoteProtocol.DEFAULT_REMOTE_PORT,
)

enum class InputMode {
    DPAD,
    TOUCHPAD,
}

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    PAIRING_REQUIRED,
    CERT_MISMATCH,
}

data class TvVolumeState(
    val level: Int = 0,
    val max: Int = 0,
    val muted: Boolean = false,
    val known: Boolean = false,
)

data class TvImeState(
    val imeCounter: Int = 0,
    val fieldCounter: Int = 0,
    val fieldLabel: String = "",
    val fieldValue: String = "",
    val keyboardRequested: Boolean = false,
) {
    val hasActiveField: Boolean get() = imeCounter > 0
}

data class TvSessionState(
    val deviceId: String? = null,
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val poweredOn: Boolean = true,
    val volume: TvVolumeState = TvVolumeState(),
    val activeAppPackage: String = "",
    val ime: TvImeState = TvImeState(),
)

enum class PairingPhase {
    IDLE,
    CONNECTING,
    AWAITING_CODE,
    VERIFYING,
    SUCCEEDED,
    BAD_CODE,
    FAILED,
}

data class PairingUiState(
    val host: String = "",
    val remotePort: Int = RemoteProtocol.DEFAULT_REMOTE_PORT,
    val name: String = "",
    val phase: PairingPhase = PairingPhase.IDLE,
    val errorDetail: String = "",
    val pairedTvId: String? = null,
)
