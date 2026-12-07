package com.vayunmathur.home.domain

/**
 * Pure Matter mDNS discovery model and TXT/instance parsing.
 *
 * Matter-over-Wi-Fi discovery is real Matter discovery and needs no CHIP
 * stack: commissionable devices advertise `_matterc._udp`, operational
 * nodes advertise `_matter._tcp`, and a long discriminator is also
 * discoverable via `_matterd._udp`. This file only parses what the
 * platform NSD layer hands it (service type, instance name, TXT map);
 * socket/NSD work stays in `network/Networking`. Every parser is
 * non-throwing: malformed advertisements read as null / absent fields.
 */
object MatterService {
    /** Commissionable-node advertisement (UDP, DNS-SD subtype of `_matterc`). */
    const val COMMISSIONABLE: String = "_matterc._udp"

    /** Operational-node advertisement: instance is fabric+node id. */
    const val OPERATIONAL: String = "_matter._tcp"

    /** Long-discriminator discovery advertisement. */
    const val DISCRIMINATOR: String = "_matterd._udp"
}

/** A commissionable Matter device found on the LAN, from its TXT record. */
data class CommissionableNode(
    val instanceName: String,
    /** 12-bit setup discriminator (TXT `D`). */
    val discriminator: Int,
    val vendorId: Int? = null,
    val productId: Int? = null,
    /** Commissioning mode (TXT `CM`): 1 = standard, 2 = user-intent, 3 = custom. */
    val commissioningMode: Int? = null,
    /** Device type (TXT `DT`); null when the advertiser omits it. */
    val deviceType: Int? = null,
    /** Commissioning hint (TXT `PH`) and pairing instruction (TXT `PI`), kept verbatim. */
    val pairingHint: Int? = null,
    val pairingInstruction: String? = null,
) {
    /**
     * Provisional registry node id for a not-yet-commissioned device.
     *
     * The real fabric node id exists only after commissioning, so a
     * discovered device is persisted under this stable id (derived from
     * its discriminator) and a later CHIP commissioning replaces it with
     * the operational id. The band sits far above hub-local node ids.
     */
    val provisionalNodeId: Long get() = PROVISIONAL_BASE + discriminator

    companion object {
        const val PROVISIONAL_BASE: Long = 1_000_000L
    }
}

/** An operational Matter node found on the LAN, from its instance name. */
data class OperationalNode(
    val instanceName: String,
    /** Compressed fabric id: the first 16 hex chars of the instance name. */
    val fabricId: Long,
    /** Fabric node id: the last 16 hex chars of the instance name. */
    val nodeId: Long,
)

/** Parses unsigned hex into a Long without throwing; null on bad input. */
private fun parseHexLong(value: String): Long? =
    try {
        value.toULong(16).toLong()
    } catch (_: NumberFormatException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

/**
 * Parses a commissionable advertisement. Returns null without a usable
 * discriminator (`D`): a `_matterc` record that cannot say which setup
 * flow it belongs to cannot be commissioned or even listed honestly.
 * TXT keys follow the Matter core spec: D, VP, CM, DT, PH, PI, RI, T.
 */
fun parseCommissionable(
    instanceName: String,
    txt: Map<String, String>,
): CommissionableNode? {
    val discriminator = txt["D"]?.toIntOrNull()?.takeIf { it in 0..MAX_DISCRIMINATOR } ?: return null
    // VP is "<VID>-<PID>" in hex without 0x, e.g. "FFF1-8000". A record
    // without it is still a real commissioner target, so it stays optional.
    val (vendorId, productId) =
        txt["VP"]?.split("-")?.let { parts ->
            if (parts.size == 2) {
                parts[0].toIntOrNull(16) to parts[1].toIntOrNull(16)
            } else {
                null to null
            }
        } ?: (null to null)
    return CommissionableNode(
        instanceName = instanceName,
        discriminator = discriminator,
        vendorId = vendorId,
        productId = productId,
        commissioningMode = txt["CM"]?.toIntOrNull(),
        deviceType = txt["DT"]?.toIntOrNull(),
        pairingHint = txt["PH"]?.toIntOrNull(),
        pairingInstruction = txt["PI"]?.takeIf { it.isNotBlank() },
    )
}

/**
 * Parses an operational advertisement. The instance name is exactly 32
 * hex characters: the compressed fabric id followed by the node id,
 * both big-endian hex. Anything else is not an operational Matter node.
 */
fun parseOperational(
    instanceName: String,
    @Suppress("UnusedParameter") txt: Map<String, String> = emptyMap(),
): OperationalNode? {
    if (instanceName.length != OPERATIONAL_INSTANCE_HEX) return null
    val fabricId = parseHexLong(instanceName.substring(0, 16)) ?: return null
    val nodeId = parseHexLong(instanceName.substring(16, 32)) ?: return null
    return OperationalNode(instanceName, fabricId, nodeId)
}

private const val MAX_DISCRIMINATOR: Int = 0xFFF
private const val OPERATIONAL_INSTANCE_HEX: Int = 32
