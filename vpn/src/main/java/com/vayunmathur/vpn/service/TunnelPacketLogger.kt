package com.vayunmathur.vpn.service

import com.vayunmathur.library.log.Log
import com.vayunmathur.vpn.data.ConnectionLogDao
import com.vayunmathur.vpn.data.ConnectionLogEntity

private const val LOGGER_TAG = "VpnTunnelService"
private const val TLS_PORT = 443
private const val DNS_PORT = 53
private const val UDP_PROTOCOL = "UDP"
private const val TCP_PROTOCOL = "TCP"

internal suspend fun mergeConnectionLogWithExisting(
    logDao: ConnectionLogDao,
    entity: ConnectionLogEntity,
): ConnectionLogEntity {
    if (entity.id != 0L) return entity
    val existing =
        logDao.findIdentical(
            remoteIp = entity.remoteIp,
            remotePort = entity.remotePort,
            protocol = entity.protocol,
            localPort = entity.localPort,
        ) ?: return entity
    val attributed = entity.uid >= 0
    return entity.copy(
        id = existing.id,
        timestampStart = minOf(existing.timestampStart, entity.timestampStart),
        txBytes = maxOf(existing.txBytes, entity.txBytes),
        rxBytes = maxOf(existing.rxBytes, entity.rxBytes),
        domain = entity.domain ?: existing.domain,
        uid = if (attributed) entity.uid else existing.uid,
        packageName = if (attributed) entity.packageName else existing.packageName,
        appLabel = if (attributed) entity.appLabel else existing.appLabel,
    )
}

internal fun snoopDnsPacket(
    dnsCache: DnsCache,
    parsed: PacketInspector.ParsedPacket,
    ipBytes: ByteArray,
) {
    val isDns = parsed.srcPort == DNS_PORT || parsed.dstPort == DNS_PORT
    if (parsed.protocol != UDP_PROTOCOL || !isDns) return
    try {
        dnsCache.onPacket(parsed, ipBytes)
    } catch (expected: IllegalArgumentException) {
        Log.status(LOGGER_TAG, "dns snoop", expected)
    }
}

internal fun resolveDomainForPacket(
    dnsCache: DnsCache,
    parsed: PacketInspector.ParsedPacket,
    ipBytes: ByteArray,
    direction: ConnectionTracker.Direction,
): String? {
    val isTx = direction == ConnectionTracker.Direction.TX
    val targetIp = if (isTx) parsed.dstIp else parsed.srcIp
    val cached = dnsCache.get(targetIp)
    if (cached != null) return cached
    if (parsed.protocol != TCP_PROTOCOL || parsed.payloadLength <= 0) return null
    val isTlsPort = if (isTx) parsed.dstPort == TLS_PORT else parsed.srcPort == TLS_PORT
    if (!isTlsPort) return null
    val domain = SniParser.extractSni(ipBytes, parsed.payloadOffset, parsed.payloadLength)
    if (domain != null) dnsCache.put(targetIp, domain)
    return domain
}

internal fun logTunnelPacket(
    dnsCache: DnsCache,
    appResolver: AppResolver,
    tracker: ConnectionTracker,
    ipBytes: ByteArray,
    direction: ConnectionTracker.Direction,
    rawBytesLen: Int,
) {
    val parsed =
        try {
            PacketInspector.parse(ipBytes) ?: return
        } catch (expected: IllegalArgumentException) {
            Log.status(LOGGER_TAG, "logging parse", expected)
            return
        }
    try {
        snoopDnsPacket(dnsCache, parsed, ipBytes)
        val domain = resolveDomainForPacket(dnsCache, parsed, ipBytes, direction)
        val resolved = appResolver.resolve(parsed, direction)
        tracker.onPacket(
            parsed = parsed,
            direction = direction,
            bytes = rawBytesLen,
            domainOverride = domain,
            uid = resolved.uid,
            packageName = resolved.packageName,
            appLabel = resolved.appLabel,
        )
    } catch (expected: IllegalArgumentException) {
        Log.status(LOGGER_TAG, "logging parse", expected)
    } catch (expected: IllegalStateException) {
        Log.status(LOGGER_TAG, "logging parse", expected)
    }
}
