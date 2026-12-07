package com.vayunmathur.home.protocol

/**
 * Wire contract for the Home LAN hub protocol.
 *
 * One APK is both ends: on a TV it is the hub, on a phone it is the client.
 * Discovery is an open LAN join (the Kart model): the hub advertises
 * [_ma-home._tcp] with no pairing code, and any phone on the same Wi-Fi can
 * connect, read the device snapshot and send commands. There is no account,
 * no cloud relay and no internet path in this protocol.
 */
object HomeContract {
    /**
     * Protocol version carried in every hello. Checked on both sides and
     * refused on mismatch rather than negotiated down: both roles ship from
     * this repo at the same version, so a disagreement is a bug, not a
     * compatibility matrix.
     */
    const val PROTOCOL_VERSION = 1

    /** The NSD service type the TV hub registers and phones browse for. */
    const val SERVICE_TYPE = "_ma-home._tcp"

    /**
     * Distinguishes the hub's mDNS instance name from its friendly name.
     *
     * Android's mDNS registrar rejects a registration whose instance name is
     * already taken without comparing the service type, and can swallow that
     * conflict without any failure callback — a hub registered under a bare
     * device-like name can therefore be invisible while its server runs. The
     * phone renders TXT [TXT_NAME], never the instance name, so tagging the
     * instance costs nothing visible.
     */
    const val SERVICE_INSTANCE_TAG = "MA Home"

    /** How many instance names the hub tries before giving up advertising. */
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

    /** TXT key: hub friendly name shown in the phone picker. */
    const val TXT_NAME = "fn"

    /** TXT key: protocol version, so a picker can refuse before connecting. */
    const val TXT_VERSION = "pv"

    /** TXT key: stable hub id (persisted by the hub, remembered by phones). */
    const val TXT_HUB_ID = "id"

    /** How often each end sends a ping while a session is open. */
    const val PING_INTERVAL_MS = 20_000L

    /** Read bound for a session socket; pings keep a live session inside it. */
    const val READ_TIMEOUT_MS = 60_000

    /** Connect bound for a phone dialling a hub. */
    const val CONNECT_TIMEOUT_MS = 8_000
}

/** Matter cluster ids used by the hub domain model (subset, Matter 1.x numbering). */
object ClusterId {
    const val ON_OFF: Int = 0x0006
    const val LEVEL_CONTROL: Int = 0x0008
    const val COLOR_CONTROL: Int = 0x0300
    const val TEMPERATURE_MEASUREMENT: Int = 0x0402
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
