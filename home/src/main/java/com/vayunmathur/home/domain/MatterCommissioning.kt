package com.vayunmathur.home.domain

/**
 * Pure commissioning lifecycle and Thread-dataset data for Matter nodes.
 *
 * The hub is not a Thread border router: Thread devices reach the fabric
 * through an external border router, and what the hub eventually hands a
 * CHIP controller is that router's active operational dataset. The
 * dataset is carried here as validated data only — nothing in this file
 * provisions Thread, joins a Thread network, or pretends to.
 *
 * [CommissioningEvent] values move a node through [CommissioningState].
 */
enum class CommissioningEvent {
    BEGIN,
    SUCCEED,
    FAIL,
    REDISCOVER,
}

/**
 * The commissioning state machine. Illegal moves return null rather than
 * throwing, so UI and hub code can refuse a stale tap honestly.
 */
object MatterCommissioning {
    fun transition(
        current: CommissioningState,
        event: CommissioningEvent,
    ): CommissioningState? =
        when (event) {
            CommissioningEvent.BEGIN ->
                if (current == CommissioningState.DISCOVERED || current == CommissioningState.FAILED) {
                    CommissioningState.COMMISSIONING
                } else {
                    null
                }

            CommissioningEvent.SUCCEED ->
                if (current == CommissioningState.COMMISSIONING) CommissioningState.OPERATIONAL else null

            CommissioningEvent.FAIL ->
                if (current == CommissioningState.COMMISSIONING) CommissioningState.FAILED else null

            CommissioningEvent.REDISCOVER ->
                if (current == CommissioningState.FAILED) CommissioningState.DISCOVERED else null
        }

    /** Why a Matter command/commission cannot be carried out on this build. */
    const val TRANSPORT_UNAVAILABLE: String =
        "Matter control is not available on this hub: the CHIP controller library did not load."

    /** Why a commissioning attempt without a setup code cannot proceed. */
    const val SETUP_CODE_REQUIRED: String =
        "A setup code is required: enter the device's manual pairing code from the phone app."
}

/** Normalises a manual pairing code as typed: spaces and dashes removed. */
fun normalizeManualCode(code: String): String = code.filter { it != ' ' && it != '-' }

/**
 * A Matter manual pairing code as printed on a device label: 11 digits
 * (standard) or 21 digits (long), including the Verhoeff check digit.
 * The CHIP controller verifies the check digit itself during pairing;
 * this gate only refuses input that cannot be a manual code at all, so
 * the hub never starts a commissioning attempt on a typo'd shape.
 */
fun isValidManualCode(code: String): Boolean {
    val normalized = normalizeManualCode(code)
    return (normalized.length == MANUAL_CODE_LENGTH || normalized.length == MANUAL_CODE_LONG_LENGTH) &&
        normalized.all { it.isDigit() }
}

private const val MANUAL_CODE_LENGTH: Int = 11
private const val MANUAL_CODE_LONG_LENGTH: Int = 21

/**
 * A commissioning request as the user supplies it from a setup label/QR.
 * Pure validation only; the setup code itself is never persisted.
 */
data class CommissioningRequest(
    val discriminator: Int,
    val setupCode: String,
) {
    /** Discriminator must be 12-bit and the setup code an 8-digit PIN. */
    val isValid: Boolean
        get() =
            discriminator in 0..0xFFF &&
                setupCode.length == SETUP_CODE_LENGTH &&
                setupCode.all { it.isDigit() } &&
                setupCode !in WEAK_SETUP_CODES

    companion object {
        const val SETUP_CODE_LENGTH: Int = 8

        // Codes the Matter spec forbids (repeating / sequential runs).
        val WEAK_SETUP_CODES: Set<String> =
            setOf(
                "00000000",
                "11111111",
                "22222222",
                "33333333",
                "44444444",
                "55555555",
                "66666666",
                "77777777",
                "88888888",
                "99999999",
                "12345678",
                "87654321",
            )
    }
}

/**
 * An external border router's active Thread operational dataset, carried
 * as data for a future CHIP controller. Hex fields are validated as
 * even-length hex; the hub stores and forwards the dataset, it does not
 * create or join the Thread network it describes.
 */
data class ThreadDataset(
    val networkName: String,
    /** 16-hex-char extended PAN id. */
    val extendedPanId: String,
    /** 32-hex-char network key; empty when the dataset is supplied without it. */
    val networkKey: String = "",
    val channel: Int? = null,
) {
    val isValid: Boolean
        get() =
            networkName.isNotBlank() &&
                isHex(extendedPanId, EXTENDED_PAN_ID_HEX) &&
                (networkKey.isEmpty() || isHex(networkKey, NETWORK_KEY_HEX)) &&
                (channel == null || channel in MIN_THREAD_CHANNEL..MAX_THREAD_CHANNEL)

    companion object {
        const val EXTENDED_PAN_ID_HEX: Int = 16
        const val NETWORK_KEY_HEX: Int = 32
        const val MIN_THREAD_CHANNEL: Int = 11
        const val MAX_THREAD_CHANNEL: Int = 26
    }
}

private fun isHex(
    value: String,
    length: Int,
): Boolean = value.length == length && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
