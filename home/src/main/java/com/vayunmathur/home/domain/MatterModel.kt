package com.vayunmathur.home.domain

import kotlin.math.roundToInt

/**
 * Pure Matter-shaped domain model for the hub.
 *
 * A device is a node with endpoints; each endpoint carries clusters, and
 * each cluster has attributes and commands. The ids are the real Matter
 * cluster/attribute/command numbers for the subset the hub implements
 * (OnOff, LevelControl, ColorControl, TemperatureMeasurement-ish reads), so
 * a future CHIP controller can map this model onto commissioned nodes
 * without reshaping stored data. No Android or Compose types here.
 *
 * How far a hub device's control path reaches today is [DeviceBackend].
 */
enum class DeviceBackend {
    /** The hub's own TV endpoint (volume as level, mute as on/off). */
    TV_SELF,

    /** State kept by the hub and reflected in its UI; no external actuator. */
    HUB_STATE,

    /**
     * A real external Matter node on the hub's own fabric. Discovery and
     * the registry record are real today; command/control still needs the
     * CHIP controller transport (see [CommissioningState]).
     */
    MATTER_NODE,
}

/** Where a Matter node sits in its commissioning lifecycle. */
enum class CommissioningState {
    /** Seen on the LAN (commissionable or operational mDNS) but not commissioned. */
    DISCOVERED,

    /** Commissioning was started and has not finished. */
    COMMISSIONING,

    /** Commissioned into the hub fabric and expected to answer commands. */
    OPERATIONAL,

    /** Commissioning was attempted and did not complete. */
    FAILED,
}

/** One device in hub state, as the UI and wire snapshot both consume it. */
data class HubDeviceState(
    val nodeId: Long,
    val name: String,
    val roomId: String? = null,
    val reachable: Boolean = true,
    val backend: DeviceBackend = DeviceBackend.HUB_STATE,
    /** endpointId to cluster ids on that endpoint. */
    val endpoints: Map<Int, List<Int>> = emptyMap(),
    /** Matter fabric id for [DeviceBackend.MATTER_NODE] devices; null otherwise. */
    val fabricId: Long? = null,
    /** Matter vendor id (from discovery VP or BasicInformation); null when unknown. */
    val vendorId: Int? = null,
    /** Matter product id (from discovery VP); null when unknown. */
    val productId: Int? = null,
    /** Matter device type of the primary endpoint; null when unknown. */
    val deviceType: Int? = null,
    /** Commissioning lifecycle for Matter nodes; OPERATIONAL for hub-local devices. */
    val commissioningState: CommissioningState = CommissioningState.OPERATIONAL,
)

/** One attribute value in hub state. */
data class HubAttributeState(
    val nodeId: Long,
    val endpointId: Int,
    val clusterId: Int,
    val attributeId: Int,
    val value: String,
)

/** The hub's whole home: rooms, devices and current attribute values. */
data class HubState(
    val rooms: List<HubRoom> = emptyList(),
    val devices: List<HubDeviceState> = emptyList(),
    val attributes: List<HubAttributeState> = emptyList(),
) {
    fun attribute(
        nodeId: Long,
        endpointId: Int,
        clusterId: Int,
        attributeId: Int,
    ): String? =
        attributes
            .firstOrNull {
                it.nodeId == nodeId &&
                    it.endpointId == endpointId &&
                    it.clusterId == clusterId &&
                    it.attributeId == attributeId
            }?.value

    fun device(nodeId: Long): HubDeviceState? = devices.firstOrNull { it.nodeId == nodeId }
}

/** One room in the home. */
data class HubRoom(
    val id: String,
    val name: String,
)

/** Converts AudioManager-style levels: Matter level 0..254 to 0..[max]. */
object LevelScale {
    const val MATTER_MAX: Int = 254

    fun matterToFraction(level: Int): Float = level.coerceIn(0, MATTER_MAX) / MATTER_MAX.toFloat()

    fun fractionToMatter(fraction: Float): Int =
        (fraction.coerceIn(0f, 1f) * MATTER_MAX).roundToInt().coerceIn(0, MATTER_MAX)

    fun matterToStream(
        level: Int,
        max: Int,
    ): Int {
        if (max <= 0) return 0
        // Integer half-up rounding, not Float roundToInt: the Float path
        // rounds exact midpoints to the even neighbour (127 over a 0..25
        // stream is exactly 12.5 and landed on 12), so the midpoint drifted
        // one stream step low depending on the max. Half-up is the rounding
        // the rest of the hub assumes, and the endpoints stay exact:
        // 0 -> 0 and 254 -> max, with every stream index round-tripping.
        val clamped = level.coerceIn(0, MATTER_MAX)
        return (clamped * max + MATTER_MAX / 2) / MATTER_MAX
    }

    fun streamToMatter(
        current: Int,
        max: Int,
    ): Int {
        if (max <= 0) return 0
        val clamped = current.coerceIn(0, max)
        return (clamped * MATTER_MAX + max / 2) / max
    }

    /**
     * The Matter level a slider position commits on drag end. Rounding (not
     * truncation) keeps the committed value at the position the user sees:
     * 0f commits 0 and 254f commits 254 exactly.
     */
    fun fromSlider(value: Float): Int = value.roundToInt().coerceIn(0, MATTER_MAX)
}

/** Parses a typed attribute value as an on/off boolean; null when invalid. */
fun parseOnOff(value: String): Boolean? =
    when (value.lowercase()) {
        "true", "1", "on" -> true
        "false", "0", "off" -> false
        else -> null
    }

/** Parses a typed attribute value as a Matter level; null when invalid. */
fun parseLevel(value: String): Int? = value.toIntOrNull()?.coerceIn(0, LevelScale.MATTER_MAX)
