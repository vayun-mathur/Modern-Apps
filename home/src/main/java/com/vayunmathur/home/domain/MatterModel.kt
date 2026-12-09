package com.vayunmathur.home.domain

import com.vayunmathur.home.protocol.AttributeDto
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.EndpointDto
import kotlin.math.roundToInt

/** Where a Matter node sits in its commissioning lifecycle on the hub. */
enum class CommissioningState {
    /** Seen on the LAN or BLE but not yet commissioned onto the hub fabric. */
    DISCOVERED,

    /** Commissioning is currently running on the hub. */
    COMMISSIONING,

    /** Commissioned onto the hub fabric and controllable. */
    OPERATIONAL,

    /** The most recent commissioning attempt did not complete. */
    FAILED,
}

/** Converts slider positions and Matter levels (0..254). */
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

    /** The Matter level a slider commits on drag end (exact 0 and 254 endpoints). */
    fun fromSlider(value: Float): Int = value.roundToInt().coerceIn(0, MATTER_MAX)
}

/** Converts Matter color temperature values between mireds (153..500) and Kelvin. */
object ColorTempScale {
    const val MIN_MIREDS: Int = 153
    const val MAX_MIREDS: Int = 500
    private const val MICRO_KELVIN: Int = 1_000_000

    fun clampMireds(value: Float): Int = value.roundToInt().coerceIn(MIN_MIREDS, MAX_MIREDS)

    fun miredsToKelvin(mireds: Int): Int {
        val clamped = mireds.coerceIn(MIN_MIREDS, MAX_MIREDS)
        return (MICRO_KELVIN / clamped.toDouble()).roundToInt()
    }
}

/** Parses a typed attribute value as an on/off boolean; null when invalid. */
fun parseOnOff(value: String): Boolean? =
    when (value.lowercase()) {
        "true", "1", "on" -> true
        "false", "0", "off" -> false
        else -> null
    }

/** Parses a typed attribute value as a Matter level (0..254); null when invalid. */
fun parseLevel(value: String): Int? = value.toIntOrNull()?.coerceIn(0, LevelScale.MATTER_MAX)

/**
 * Resolves which Matter endpoint on [endpoints] hosts [clusterId], falling back
 * to the first non-root endpoint (or endpoint 1) when none explicitly declares it.
 */
fun endpointForCluster(
    endpoints: List<EndpointDto>,
    clusterId: Int,
): Int =
    endpoints.firstOrNull { clusterId in it.clusterIds }?.endpointId
        ?: endpoints.firstOrNull { it.endpointId != ROOT_ENDPOINT_ID }?.endpointId
        ?: DEFAULT_ENDPOINT_ID

/**
 * Returns the attribute value for [clusterId]/[attributeId] on [device],
 * preferring the endpoint that hosts [clusterId] when multiple endpoints exist.
 */
fun attributeForCluster(
    attributes: List<AttributeDto>,
    device: DeviceDto,
    clusterId: Int,
    attributeId: Int,
): String? {
    val preferredEndpoint = endpointForCluster(device.endpoints, clusterId)
    return attributes
        .firstOrNull {
            it.nodeId == device.nodeId &&
                it.endpointId == preferredEndpoint &&
                it.clusterId == clusterId &&
                it.attributeId == attributeId
        }?.value
        ?: attributes
            .firstOrNull {
                it.nodeId == device.nodeId &&
                    it.clusterId == clusterId &&
                    it.attributeId == attributeId
            }?.value
}

/** Formats a Matter TemperatureMeasurement value (centi-degrees C or decimal) for display. */
fun formatTemperatureC(raw: String): String? {
    val asInt = raw.toIntOrNull()
    if (asInt != null) {
        val whole = asInt / CENTI_SCALE
        val tenths = kotlin.math.abs(asInt % CENTI_SCALE) / TENTHS_DIVISOR
        val sign = if (asInt < 0 && whole == 0) "-" else ""
        return "$sign$whole.$tenths°C"
    }
    val asDouble = raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    val scaled = (asDouble * TENTHS_DIVISOR).roundToInt()
    val whole = scaled / TENTHS_DIVISOR
    val tenths = kotlin.math.abs(scaled % TENTHS_DIVISOR)
    val sign = if (scaled < 0 && whole == 0) "-" else ""
    return "$sign$whole.$tenths°C"
}

/** Formats a Matter RelativeHumidity value (hundredths of a percent or integer percent). */
fun formatHumidityPercent(raw: String): String? {
    val asInt = raw.toIntOrNull() ?: return null
    val percent = if (asInt > MAX_PERCENT) (asInt + HALF_CENTI) / CENTI_SCALE else asInt
    return "${percent.coerceIn(0, MAX_PERCENT)}%"
}

private const val ROOT_ENDPOINT_ID: Int = 0
private const val DEFAULT_ENDPOINT_ID: Int = 1
private const val CENTI_SCALE: Int = 100
private const val HALF_CENTI: Int = 50
private const val TENTHS_DIVISOR: Int = 10
private const val MAX_PERCENT: Int = 100
