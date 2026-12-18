package com.vayunmathur.remote.domain

/** Pure validation for manual TV host/port entry and reconnect backoff policy. */
object HostValidation {
    const val MIN_PORT = 1
    const val MAX_PORT = 65535
    private val HOST_CHARS = Regex("^[A-Za-z0-9._:\\[\\]-]+$")

    /** Normalizes a user-entered host/IP, or returns `null` when malformed. */
    fun normalizeHost(raw: String): String? {
        val trimmed = raw.trim().removePrefix("[").removeSuffix("]")
        if (trimmed.isEmpty() || trimmed.length > 253) return null
        if (!HOST_CHARS.matches(trimmed)) return null
        if (trimmed.startsWith('.') || trimmed.endsWith('.') || trimmed.contains("..")) return null
        return trimmed
    }

    /** Parses a remote control port, defaulting blank input to [RemoteProtocol.DEFAULT_REMOTE_PORT]. */
    fun parsePort(raw: String): Int? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return RemoteProtocol.DEFAULT_REMOTE_PORT
        val parsed = trimmed.toIntOrNull() ?: return null
        return parsed.takeIf { it in MIN_PORT..MAX_PORT }
    }

    /** Android TV Remote v2 serves pairing on `remotePort + 1` (6467 for default 6466). */
    fun pairingPortFor(remotePort: Int): Int = (remotePort + 1).coerceAtMost(MAX_PORT)

    /** Builds a stable local device identifier from host + port. */
    fun deviceIdFor(
        host: String,
        port: Int,
    ): String = "${host.lowercase()}:$port"
}

/** Capped exponential backoff schedule for dropped LAN TV sessions. */
object ReconnectPolicy {
    private const val INITIAL_DELAY_MS = 1_000L
    private const val MAX_DELAY_MS = 30_000L

    fun delayMs(attempt: Int): Long {
        val shift = attempt.coerceIn(0, 6)
        return (INITIAL_DELAY_MS shl shift).coerceAtMost(MAX_DELAY_MS)
    }
}
