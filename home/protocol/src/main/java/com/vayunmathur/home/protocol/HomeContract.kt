package com.vayunmathur.home.protocol

/**
 * Wire contract for the Home LAN hub protocol.
 *
 * The dedicated Wi-Fi Matter hub advertises [_ma-home._tcp] on the local
 * network with no account and no cloud path (open LAN join, the Kart model).
 * Both phones and TVs run the `:home` client APK, discover the hub, open a
 * framed TCP session, and control Matter devices through it.
 */
object HomeContract {
    /**
     * Protocol version carried in every hello. Checked on both sides and
     * refused on mismatch rather than negotiated down.
     */
    const val PROTOCOL_VERSION = 2

    /** The NSD service type the Matter hub registers and clients browse for. */
    const val SERVICE_TYPE = "_ma-home._tcp"

    /** Default TCP port the hardware Matter hub listens on (mDNS carries the live port). */
    const val DEFAULT_PORT = 55400

    /**
     * Distinguishes the hub's mDNS instance name from its friendly name.
     * Clients render TXT [TXT_NAME], never the raw instance name.
     */
    const val SERVICE_INSTANCE_TAG = "MA Home"

    /** How many instance names a hub tries before giving up advertising. */
    const val MAX_INSTANCE_ATTEMPTS = 5

    /** The mDNS instance name for [hubName] on the [attempt]th try (1-based). */
    fun hubInstanceName(
        hubName: String,
        attempt: Int,
    ): String =
        if (attempt <= 1) {
            "$hubName ($SERVICE_INSTANCE_TAG)"
        } else {
            "$hubName ($SERVICE_INSTANCE_TAG $attempt)"
        }

    /** TXT key: hub friendly name shown in the client picker. */
    const val TXT_NAME = "fn"

    /** TXT key: protocol version, checked before connecting. */
    const val TXT_VERSION = "pv"

    /** TXT key: stable hub id (persisted by the hub, remembered by clients). */
    const val TXT_HUB_ID = "id"

    /** TXT key: hub hardware/type marker (`hw` for the dedicated Matter hub). */
    const val TXT_HUB_TYPE = "ht"

    /** TXT [TXT_HUB_TYPE] value advertised by the dedicated hardware Matter hub. */
    const val HUB_TYPE_HARDWARE = "hw"

    /** How often each end sends a ping while a session is open. */
    const val PING_INTERVAL_MS = 20_000L

    /** Read bound for a session socket; pings keep a live session inside it. */
    const val READ_TIMEOUT_MS = 60_000

    /** Connect bound for a client dialling a hub. */
    const val CONNECT_TIMEOUT_MS = 8_000
}

/** Capability tokens advertised in [HomeMessage.HelloAck.capabilities]. */
object HubCapability {
    const val ON_OFF = "onoff"
    const val LEVEL = "level"
    const val COLOR = "color"
    const val SENSORS = "sensors"
    const val DOOR_LOCK = "door_lock"
    const val BLE_COMMISSION = "ble_commission"
    const val WIFI_COMMISSION = "wifi_commission"
    const val THREAD_BR = "thread_br"
    const val REGISTRY_EDIT = "registry_edit"
    const val SUBSCRIPTIONS = "subscriptions"
}

/** Matter cluster ids used by the hub and client model (Matter 1.x numbering). */
object ClusterId {
    const val ON_OFF: Int = 0x0006
    const val LEVEL_CONTROL: Int = 0x0008
    const val DOOR_LOCK: Int = 0x0101
    const val THERMOSTAT: Int = 0x0201
    const val COLOR_CONTROL: Int = 0x0300
    const val TEMPERATURE_MEASUREMENT: Int = 0x0402
    const val RELATIVE_HUMIDITY: Int = 0x0405
    const val OCCUPANCY_SENSING: Int = 0x0406
}

/** Attribute ids within [ClusterId.ON_OFF]. */
object OnOffAttribute {
    const val ON_OFF: Int = 0x0000
}

/** Attribute ids within [ClusterId.LEVEL_CONTROL]. */
object LevelAttribute {
    const val CURRENT_LEVEL: Int = 0x0000
}

/** Attribute ids within [ClusterId.COLOR_CONTROL]. */
object ColorAttribute {
    const val COLOR_TEMPERATURE_MIREDS: Int = 0x0007
}

/** Attribute ids within [ClusterId.DOOR_LOCK]. */
object DoorLockAttribute {
    const val LOCK_STATE: Int = 0x0000
}

/** Attribute ids within [ClusterId.TEMPERATURE_MEASUREMENT]. */
object TemperatureAttribute {
    /** Temperature in hundredths of a degree Celsius (e.g. 2150 = 21.50 C). */
    const val MEASURED_VALUE: Int = 0x0000
}

/** Attribute ids within [ClusterId.RELATIVE_HUMIDITY]. */
object HumidityAttribute {
    /** Relative humidity in hundredths of a percent (e.g. 4820 = 48.20%). */
    const val MEASURED_VALUE: Int = 0x0000
}

/** Attribute ids within [ClusterId.OCCUPANCY_SENSING]. */
object OccupancyAttribute {
    const val OCCUPANCY: Int = 0x0000
}

/** Command ids within [ClusterId.ON_OFF]. */
object OnOffCommand {
    const val OFF: Int = 0x0000
    const val ON: Int = 0x0001
    const val TOGGLE: Int = 0x0002
}

/** Command ids within [ClusterId.LEVEL_CONTROL]. */
object LevelCommand {
    /** Move to an absolute level (0..254) in arg key [LevelCommand.ARG_LEVEL]. */
    const val MOVE_TO_LEVEL: Int = 0x0004
    const val ARG_LEVEL: String = "level"
}

/** Command ids within [ClusterId.COLOR_CONTROL]. */
object ColorCommand {
    /** Move to a color temperature in mireds (153..500) in [ARG_COLOR_TEMP_MIREDS]. */
    const val MOVE_TO_COLOR_TEMP: Int = 0x000A
    const val ARG_COLOR_TEMP_MIREDS: String = "mireds"
}

/** Command ids within [ClusterId.DOOR_LOCK]. */
object DoorLockCommand {
    const val LOCK: Int = 0x0000
    const val UNLOCK: Int = 0x0001
}

/** Matter primary device type ids used for UI categorization. */
object MatterDeviceType {
    const val DOOR_LOCK: Int = 0x000A
    const val CONTACT_SENSOR: Int = 0x0015
    const val SPEAKER: Int = 0x0022
    const val VIDEO_PLAYER: Int = 0x0023
    const val ON_OFF_LIGHT: Int = 0x0100
    const val DIMMABLE_LIGHT: Int = 0x0101
    const val OCCUPANCY_SENSOR: Int = 0x0107
    const val ON_OFF_PLUG: Int = 0x010A
    const val DIMMABLE_PLUG: Int = 0x010B
    const val COLOR_TEMP_LIGHT: Int = 0x010C
    const val EXTENDED_COLOR_LIGHT: Int = 0x010D
    const val THERMOSTAT: Int = 0x0301
    const val TEMPERATURE_SENSOR: Int = 0x0302
    const val HUMIDITY_SENSOR: Int = 0x0307
}
