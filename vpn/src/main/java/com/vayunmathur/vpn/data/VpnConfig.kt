package com.vayunmathur.vpn.data

import com.vayunmathur.library.util.DatabaseItem
import kotlinx.serialization.Serializable

/** Immutable value describing vpn config. */
@Serializable
data class VpnConfig(
    override val id: Long = 0,
    val name: String = "",
    val privateKey: String = "",
    val publicKey: String = "",
    val address: String = "",
    val dns: String = "",
    val mtu: Int = 1280,
    val peerPublicKey: String = "",
    val peerPresharedKey: String = "",
    val peerAllowedIPs: String = "0.0.0.0/0, ::/0",
    val peerEndpoint: String = "",
    val peerKeepalive: Int = 25,
    val lastUsed: Long = 0,
    /** Bundle metadata for `.mavpn`-imported servers; empty for plain `.conf` imports. */
    val provider: String = "",
    val countryCode: String = "",
    val city: String = "",
    val bundleId: String = "",
    val bundleServerId: String = "",
) : DatabaseItem {
    override fun toString(): String =
        "VpnConfig(id=$id, name=$name, privateKey=[REDACTED], publicKey=$publicKey, " +
            "address=$address, dns=$dns, mtu=$mtu, peerPublicKey=$peerPublicKey, " +
            "peerPresharedKey=[REDACTED], peerAllowedIPs=$peerAllowedIPs, " +
            "peerEndpoint=$peerEndpoint, peerKeepalive=$peerKeepalive)"
}

/** Immutable value describing wg quick import. */
data class WgQuickImport(
    val privateKey: String,
    val address: String,
    val dns: String,
    val mtu: Int,
    val peerPublicKey: String,
    val peerPresharedKey: String,
    val peerAllowedIps: String,
    val peerEndpoint: String,
    val peerKeepalive: Int,
) {
    override fun toString(): String =
        "WgQuickImport(privateKey=[REDACTED], address=$address, dns=$dns, mtu=$mtu, " +
            "peerPublicKey=$peerPublicKey, peerPresharedKey=[REDACTED], " +
            "peerAllowedIps=$peerAllowedIps, peerEndpoint=$peerEndpoint, " +
            "peerKeepalive=$peerKeepalive)"
}

/** Singleton holding wg config parser state and operations. */
object WgConfigParser {
    fun parse(confText: String): Result<WgQuickImport> = runCatching {
        buildImport(splitSections(confText))
    }

    private fun splitSections(confText: String): Map<String, Map<String, String>> {
        val sections = mutableMapOf<String, MutableMap<String, String>>()
        val seenSections = mutableSetOf<String>()
        var cur = ""
        confText.lineSequence().forEach { raw ->
            cur = consumeLine(raw, cur, sections, seenSections)
        }
        return sections
    }

    private fun consumeLine(
        raw: String,
        cur: String,
        sections: MutableMap<String, MutableMap<String, String>>,
        seenSections: MutableSet<String>,
    ): String {
        val line = raw.trim()
        if (isComment(line)) return cur
        if (isSectionHeader(line)) {
            val name = line.removeSurrounding("[", "]").trim().lowercase()
            // The tunnel model (VpnConfig + VpnNative.newTunnel) is single-peer, but
            // wg-quick allows one [Peer] section per peer. Reusing one map for a
            // second [Peer] would merge both peers into one: keys the second peer
            // omits (AllowedIPs, PresharedKey, …) would be inherited from the first,
            // silently connecting to one peer with the other's routes. Reject
            // multi-peer configs instead of importing a merged, wrong tunnel.
            if (name == "peer" && !seenSections.add(name)) {
                error("Multiple [Peer] sections not supported")
            }
            seenSections.add(name)
            sections.getOrPut(name) { mutableMapOf() }
            return name
        }
        storeEntry(line, cur, sections)
        return cur
    }

    private fun isComment(line: String): Boolean =
        line.isEmpty() || line.startsWith("#") || line.startsWith(";")

    private fun isSectionHeader(line: String): Boolean =
        line.startsWith("[") && line.endsWith("]")

    private val multiValueKeys = setOf("address", "dns", "allowedips")

    private fun storeEntry(
        line: String,
        cur: String,
        sections: MutableMap<String, MutableMap<String, String>>,
    ) {
        val idx = line.indexOf('=')
        if (idx <= 0 || cur.isEmpty()) return
        val key = line.substring(0, idx).trim().lowercase()
        val value = line.substring(idx + 1).trim()
        val section = sections[cur] ?: return
        val existing = section[key]
        // wg-quick permits repeated Address, DNS, and AllowedIPs lines (e.g.
        // IPv4 on one line and IPv6 on the next). Overwriting the earlier line
        // silently drops routes/addresses/DNS — notably dropping 0.0.0.0/0 when
        // followed by ::/0 and leaking all IPv4 traffic outside the tunnel.
        if (key in multiValueKeys && !existing.isNullOrBlank()) {
            if (value.isNotEmpty()) {
                section[key] = "$existing, $value"
            }
        } else {
            section[key] = value
        }
    }

    private fun buildImport(sections: Map<String, Map<String, String>>): WgQuickImport {
        val iface = sections["interface"] ?: error("Missing [Interface]")
        val peer = sections["peer"] ?: error("Missing [Peer]")
        val peerEndpoint = peer["endpoint"] ?: ""
        // A numeric port outside 1..65535 can never connect: storing it would
        // report a successful import for a tunnel that fails at start.
        if (endpointHasInvalidPort(peerEndpoint)) {
            error("Invalid endpoint port ($MIN_ENDPOINT_PORT–$MAX_ENDPOINT_PORT)")
        }
        return WgQuickImport(
            privateKey = iface["privatekey"]?.takeIf { it.isNotBlank() } ?: error("Missing PrivateKey"),
            address = iface["address"] ?: "",
            dns = iface["dns"] ?: "",
            mtu = iface["mtu"]?.toIntOrNull() ?: 1280,
            peerPublicKey = peer["publickey"]?.takeIf { it.isNotBlank() } ?: error("Missing Peer PublicKey"),
            peerPresharedKey = peer["presharedkey"] ?: "",
            peerAllowedIps = peer["allowedips"] ?: "0.0.0.0/0, ::/0",
            peerEndpoint = peerEndpoint,
            peerKeepalive = parseKeepalive(peer["persistentkeepalive"]),
        )
    }

    private fun parseKeepalive(raw: String?): Int {
        val trimmed = raw?.trim() ?: return DEFAULT_KEEPALIVE
        if (trimmed.equals("off", ignoreCase = true)) return 0
        val parsed = trimmed.toIntOrNull() ?: return DEFAULT_KEEPALIVE
        return parsed.coerceIn(0, MAX_ENDPOINT_PORT)
    }

    fun toWgQuick(c: VpnConfig): String = buildString {
        appendLine("[Interface]")
        appendLine("PrivateKey = ${c.privateKey}")
        if (c.address.isNotBlank()) appendLine("Address = ${c.address}")
        if (c.dns.isNotBlank()) appendLine("DNS = ${c.dns}")
        if (c.mtu != 0) appendLine("MTU = ${c.mtu}")
        appendLine()
        appendLine("[Peer]")
        appendLine("PublicKey = ${c.peerPublicKey}")
        if (c.peerPresharedKey.isNotBlank()) appendLine("PresharedKey = ${c.peerPresharedKey}")
        appendLine("AllowedIPs = ${c.peerAllowedIPs}")
        if (c.peerEndpoint.isNotBlank()) appendLine("Endpoint = ${c.peerEndpoint}")
        if (c.peerKeepalive > 0) appendLine("PersistentKeepalive = ${c.peerKeepalive}")
    }
}

fun VpnConfig.endpointHost(): String = endpointHostOf(peerEndpoint)

/**
 * Host part of a wg-quick `Endpoint` value (`host:port`). Bracketed IPv6
 * literals (`[2001:db8::1]:51820`) yield the address inside the brackets;
 * anything else yields the text before the first `:`.
 */
fun endpointHostOf(peerEndpoint: String): String {
    val ep = peerEndpoint.trim()
    if (ep.startsWith("[")) {
        val end = ep.indexOf(']')
        if (end > 1) return ep.substring(1, end).trim()
    }
    return ep.substringBefore(':').trim()
}
fun VpnConfig.endpointPort(): Int = extractPortString(peerEndpoint)?.toIntOrNull() ?: DEFAULT_WG_PORT

/**
 * Whether [peerEndpoint] carries a numeric port outside the UDP port range.
 * An absent or non-numeric suffix is not invalid here: [endpointPort] falls
 * back to the default WireGuard port for those, as it always has. A numeric
 * suffix that is out of range (0, -1, 65536, 99999, or overflows 64-bit) names
 * a port no socket can use, so callers must reject it instead of storing it or
 * handing it to `InetSocketAddress`, which throws for such ports.
 */
fun endpointHasInvalidPort(peerEndpoint: String): Boolean {
    val portStr = extractPortString(peerEndpoint) ?: return false
    if (!NUMERIC_PORT_REGEX.matches(portStr)) return false
    val port = portStr.toLongOrNull() ?: return true
    return port !in MIN_ENDPOINT_PORT..MAX_ENDPOINT_PORT
}

private fun extractPortString(peerEndpoint: String): String? {
    val ep = peerEndpoint.trim()
    if (ep.startsWith("[")) {
        val close = ep.indexOf(']')
        if (close > 0) {
            return if (close + 1 < ep.length && ep[close + 1] == ':') {
                ep.substring(close + 2).trim()
            } else {
                null
            }
        }
    }
    val firstColon = ep.indexOf(':')
    if (firstColon < 0) return null
    val lastColon = ep.lastIndexOf(':')
    if (firstColon != lastColon) return null
    return ep.substring(lastColon + 1).trim()
}

private val NUMERIC_PORT_REGEX = Regex("[+-]?\\d+")
private const val DEFAULT_KEEPALIVE = 25
private const val DEFAULT_WG_PORT = 51820
private const val MIN_ENDPOINT_PORT = 1
private const val MAX_ENDPOINT_PORT = 65535

/** Immutable value describing vpn stats. */
data class VpnStats(
    val handshakeAgoMs: Long = 0,
    val txBytes: Long = 0,
    val rxBytes: Long = 0,
    val loss: Float = 0f,
    val rttMs: Int = 0,
)
