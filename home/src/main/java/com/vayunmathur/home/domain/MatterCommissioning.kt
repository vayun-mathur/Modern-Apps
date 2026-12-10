package com.vayunmathur.home.domain

import com.vayunmathur.home.protocol.HubBleContract

/**
 * Pure validation helpers for Matter pairing payloads and Wi-Fi hub
 * provisioning inputs. No Android or Compose types here.
 */
object MatterCommissioning {
    /** Minimum length of a Matter QR payload (`MT:` plus Base38 encoded fields). */
    const val MIN_QR_PAYLOAD_LENGTH: Int = 22

    /** Minimum WPA2/WPA3 passphrase length when the network is not open. */
    const val MIN_WIFI_PSK_BYTES: Int = 8

    private const val QR_PREFIX: String = "MT:"
    private const val BASE38_ALPHABET: String = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-."

    /** True when [payload] is a structurally valid Matter QR string (`MT:...`). */
    fun isValidQrPayload(payload: String): Boolean {
        val trimmed = payload.trim()
        if (!trimmed.startsWith(QR_PREFIX) || trimmed.length < MIN_QR_PAYLOAD_LENGTH) return false
        return trimmed.substring(QR_PREFIX.length).all { it in BASE38_ALPHABET }
    }

    /** True when [input] is either a Matter QR payload or an 11/21-digit manual code. */
    fun isValidPayload(input: String): Boolean = isValidQrPayload(input) || isValidManualCode(input)

    /** Normalizes a QR payload (trimmed) or manual code (spaces and dashes stripped). */
    fun normalizePayload(input: String): String {
        val trimmed = input.trim()
        return if (trimmed.startsWith(QR_PREFIX)) trimmed else normalizeManualCode(trimmed)
    }

    /** Validates Wi-Fi credentials before sending them to the hub over BLE or LAN. */
    fun validateWifiCredentials(
        ssid: String,
        psk: String,
    ): WifiValidationError? {
        val ssidBytes = ssid.encodeToByteArray().size
        val pskBytes = psk.encodeToByteArray().size
        return when {
            ssidBytes == 0 -> WifiValidationError.EMPTY_SSID
            ssidBytes > HubBleContract.MAX_SSID_BYTES -> WifiValidationError.SSID_TOO_LONG
            pskBytes in 1 until MIN_WIFI_PSK_BYTES -> WifiValidationError.PSK_TOO_SHORT
            pskBytes > HubBleContract.MAX_PSK_BYTES -> WifiValidationError.PSK_TOO_LONG
            else -> null
        }
    }
}

/** Pure validation failure reasons for Wi-Fi provisioning inputs. */
enum class WifiValidationError {
    EMPTY_SSID,
    SSID_TOO_LONG,
    PSK_TOO_SHORT,
    PSK_TOO_LONG,
}

/** Normalizes a manual pairing code as typed: whitespace and dashes removed. */
fun normalizeManualCode(code: String): String = code.filter { !it.isWhitespace() && it != '-' }

/**
 * A Matter manual pairing code as printed on a device label: 11 digits
 * (standard) or 21 digits (long), including the Verhoeff check digit.
 */
fun isValidManualCode(code: String): Boolean {
    val normalized = normalizeManualCode(code)
    return (normalized.length == MANUAL_CODE_LENGTH || normalized.length == MANUAL_CODE_LONG_LENGTH) &&
        normalized.all { it in '0'..'9' }
}

private const val MANUAL_CODE_LENGTH: Int = 11
private const val MANUAL_CODE_LONG_LENGTH: Int = 21
