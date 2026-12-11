package com.vayunmathur.vpn.service

import com.vayunmathur.library.log.Log

private const val ROUTE_TAG = "VpnTunnelService"
private const val IPV4_CIDR_MAX = 32
private const val IPV6_CIDR_MAX = 128
private const val DEFAULT_MASK = 0
private const val IPV4_ANY = "0.0.0.0"
private const val IPV4_UPPER_HALF = "128.0.0.0"
private const val IPV6_ANY = "::"
private const val IPV6_ZERO_ALIAS = "0::"
private const val IPV6_UPPER_HALF = "8000::"

/**
 * Parses comma-separated IP/CIDR entries, dropping malformed prefixes (empty IP,
 * extra slashes, non-numeric or out-of-range masks) instead of coercing them.
 */
internal fun parseCsvCidrsHelper(csv: String): List<Pair<String, Int>> =
    csv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { cidr ->
        val parts = cidr.split('/')
        if (parts.size > 2) return@mapNotNull null
        val ip = parts[0].trim()
        if (ip.isEmpty()) return@mapNotNull null
        val maxMask = if (ip.contains(':')) IPV6_CIDR_MAX else IPV4_CIDR_MAX
        val mask = if (parts.size == 1) maxMask else parts[1].trim().toIntOrNull() ?: return@mapNotNull null
        if (mask !in 0..maxMask) return@mapNotNull null
        ip to mask
    }

/**
 * Guards full-tunnel configs against single-family leaks on dual-stack networks:
 * a full IPv4 tunnel (0.0.0.0/0 or split-default 0.0.0.0/1 + 128.0.0.0/1) with no
 * IPv6 route claims ::/0 so IPv6 fails closed instead of leaking; symmetrically, a
 * full IPv6 tunnel with no IPv4 route claims 0.0.0.0/0. Split tunnels are unchanged.
 */
internal fun withLeakGuardHelper(allowed: List<Pair<String, Int>>): List<Pair<String, Int>> {
    val routes = allowed.toMutableList()
    val hasV6Route = allowed.any { (ip, _) -> ip.contains(':') }
    val hasV4Route = allowed.any { (ip, _) -> !ip.contains(':') }
    if (hasIpv4DefaultRoute(allowed) && !hasV6Route) {
        Log.status(ROUTE_TAG, "AllowedIPs has no IPv6 route; adding ::/0 to guard IPv6 leaks")
        routes.add(IPV6_ANY to DEFAULT_MASK)
    } else if (hasIpv6DefaultRoute(allowed) && !hasV4Route) {
        Log.status(ROUTE_TAG, "AllowedIPs has no IPv4 route; adding 0.0.0.0/0 to guard IPv4 leaks")
        routes.add(IPV4_ANY to DEFAULT_MASK)
    }
    return routes
}

private fun hasIpv4DefaultRoute(allowed: List<Pair<String, Int>>): Boolean {
    val directDefault = allowed.any { (ip, mask) -> mask == DEFAULT_MASK && !ip.contains(':') }
    val splitDefault =
        allowed.any { (ip, mask) -> ip == IPV4_ANY && mask == 1 } &&
            allowed.any { (ip, mask) -> ip == IPV4_UPPER_HALF && mask == 1 }
    return directDefault || splitDefault
}

private fun hasIpv6DefaultRoute(allowed: List<Pair<String, Int>>): Boolean {
    val directDefault = allowed.any { (ip, mask) -> mask == DEFAULT_MASK && ip.contains(':') }
    val splitDefault =
        allowed.any { (ip, mask) -> (ip == IPV6_ANY || ip == IPV6_ZERO_ALIAS) && mask == 1 } &&
            allowed.any { (ip, mask) -> ip.equals(IPV6_UPPER_HALF, ignoreCase = true) && mask == 1 }
    return directDefault || splitDefault
}
