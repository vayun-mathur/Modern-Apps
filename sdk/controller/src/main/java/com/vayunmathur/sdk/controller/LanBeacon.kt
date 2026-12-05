package com.vayunmathur.sdk.controller

/**
 * One open LAN game, as broadcast on the local network.
 *
 * This is the whole join contract: anyone who can read the broadcast can
 * join, with no pairing code and no host approval (the Minecraft LAN shape).
 * It carries only what a joiner needs to decide and connect — who is
 * hosting, which game, where the session endpoint is, how full the lobby
 * is, and what is being played. Nothing secret ever goes in a beacon: the
 * broadcast is readable by the whole LAN by design.
 *
 * On the wire the beacon is the TXT record of the `_gamepad._tcp` NSD
 * service the codebase already advertises ([ControllerAdvertiser]) and
 * browses ([ControllerDiscovery]): NSD supplies the endpoint (host + port)
 * on resolve, the TXT attributes below supply the rest. Encoding and
 * decoding are pure so the round trip is a plain JVM test.
 */
data class LanGameBeacon(
    /** The host's stable id (TXT `id`), so re-announcements replace, never duplicate. */
    val hostId: String,
    /** The host's display name (TXT `fn`), e.g. the phone model or a chosen lobby name. */
    val hostName: String,
    /** Which game this lobby is for (TXT `gameId`), e.g. "kart". */
    val gameId: String,
    /** The session endpoint's address, from the NSD resolve. Never in TXT. */
    val hostAddress: String,
    /** The session endpoint's port, from the NSD resolve. Never in TXT. */
    val port: Int,
    /** Drivers already seated (TXT `players`). */
    val playerCount: Int,
    /** Seats the host offers (TXT `capacity`); [ControllerContract.MAX_PLAYERS] unless a game caps lower. */
    val capacity: Int,
    /** Track/mode being played (TXT `track`), when the game has a cheap label for it. */
    val track: String,
    /**
     * True while the lobby takes unilateral joins (TXT `open`). A full or
     * racing lobby broadcasts `open = false`, so it stops looking joinable
     * instead of accepting taps it would refuse.
     */
    val open: Boolean,
) {
    /** True when every seat is taken. An unknown capacity (0) is never "full". */
    val isFull: Boolean get() = capacity > 0 && playerCount >= capacity

    /** True when tapping this beacon should connect straight into the lobby. */
    val joinable: Boolean get() = open && !isFull

    /**
     * The TXT attributes for this beacon. The endpoint is absent on purpose:
     * NSD carries host and port in the service record itself, and an IP in
     * TXT would go stale the moment the host's address changed.
     */
    fun toTxtAttributes(): Map<String, String> =
        mapOf(
            TXT_FRIENDLY_NAME to hostName,
            TXT_PROTOCOL_VERSION to ControllerContract.CONTROLLER_PROTOCOL_VERSION.toString(),
            TXT_ID to hostId,
            TXT_GAME_ID to gameId,
            TXT_PLAYERS to playerCount.toString(),
            TXT_CAPACITY to capacity.toString(),
            TXT_TRACK to track,
            TXT_OPEN to if (open) "1" else "0",
        )

    companion object {
        const val TXT_FRIENDLY_NAME = "fn"
        const val TXT_PROTOCOL_VERSION = "pv"
        const val TXT_ID = "id"
        const val TXT_GAME_ID = "gameId"
        const val TXT_PLAYERS = "players"
        const val TXT_CAPACITY = "capacity"
        const val TXT_TRACK = "track"
        const val TXT_OPEN = "open"

        /**
         * Decode a beacon from TXT [attributes] plus the NSD-resolved
         * endpoint. Returns null when the endpoint is unusable — there is
         * no sensible default port for an ephemeral session socket.
         *
         * Missing or garbage TXT degrades to closed-with-unknown-counts,
         * never to open: a host opts into unilateral joins explicitly, so
         * older coded hosts (which publish none of the new keys) can never
         * be mistaken for open ones.
         */
        fun fromTxtAttributes(
            attributes: Map<String, String?>,
            hostAddress: String,
            port: Int,
            instanceName: String,
        ): LanGameBeacon? {
            if (hostAddress.isBlank() || port <= 0) return null

            fun text(key: String): String? = attributes[key]?.takeIf { it.isNotBlank() }

            fun count(key: String): Int = text(key)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            return LanGameBeacon(
                hostId = text(TXT_ID) ?: instanceName,
                hostName = text(TXT_FRIENDLY_NAME) ?: instanceName,
                gameId = text(TXT_GAME_ID).orEmpty(),
                hostAddress = hostAddress,
                port = port,
                playerCount = count(TXT_PLAYERS),
                capacity = count(TXT_CAPACITY),
                track = text(TXT_TRACK).orEmpty(),
                open = text(TXT_OPEN) == "1",
            )
        }
    }
}

/**
 * The live list of open LAN games: beacons as they arrive, pruned when they
 * stop.
 *
 * NSD reports a service lost when its registration goes away cleanly, but a
 * host that walks out of Wi-Fi range or dies mid-lobby never unregisters —
 * its last beacon would otherwise sit in the list forever. Every game here
 * therefore carries the time it was last seen, and [live] only returns
 * games seen within [ttlMs]. The host re-announces through NSD for the
 * whole time its lobby is open, so a healthy game never ages out.
 *
 * Pure and clock-injected, so expiry is a plain JVM test. Thread-safe: NSD
 * resolve callbacks and the UI's prune tick do not share a thread.
 */
class LanBeaconTracker(
    private val ttlMs: Long = DEFAULT_TTL_MS,
) {
    private data class Seen(
        val beacon: LanGameBeacon,
        val lastSeenMs: Long,
    )

    private val seen = mutableMapOf<String, Seen>()

    /** Record one beacon sighting. A repeat sighting replaces and refreshes. */
    @Synchronized
    fun observe(beacon: LanGameBeacon, nowMs: Long) {
        seen[beacon.hostId] = Seen(beacon, nowMs)
    }

    /** Games seen within the TTL, freshest last-seen order stable by host name. */
    @Synchronized
    fun live(nowMs: Long): List<LanGameBeacon> {
        val iterator = seen.entries.iterator()
        while (iterator.hasNext()) {
            if (nowMs - iterator.next().value.lastSeenMs > ttlMs) iterator.remove()
        }
        return seen.values.map { it.beacon }.sortedBy { it.hostName }
    }

    /** Drop one host now (its service-lost callback arrived). */
    @Synchronized
    fun forget(hostId: String) {
        seen.remove(hostId)
    }

    @Synchronized
    fun clear() {
        seen.clear()
    }

    companion object {
        /**
         * How long a game stays listed after its last beacon. NSD
         * re-announces a live registration continuously, so fifteen seconds
         * of silence means the host left, not that it is quiet.
         */
        const val DEFAULT_TTL_MS = 15_000L
    }
}
