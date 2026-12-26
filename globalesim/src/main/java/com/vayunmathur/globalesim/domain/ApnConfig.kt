package com.vayunmathur.globalesim.domain

/**
 * Manual APN fields to configure in Android SIM → Access Point Names when the
 * carrier APN is not populated automatically.
 */
enum class ApnFieldKey {
    NAME,
    APN,
    APN_TYPE,
    APN_PROTOCOL,
    APN_ROAMING_PROTOCOL,
    NETWORK_TYPE,
}

/** One manual APN entry shown in the Connection & APN setup helper. */
data class ApnField(
    val key: ApnFieldKey,
    val value: String,
    val copyable: Boolean,
)

/** Exact APN configuration values required for Global eSIM mobile data. */
object ApnConfig {
    const val NAME = "Globaldata"
    const val APN = "globaldata"
    const val APN_TYPE = "default, supl, ia, xcap"
    const val APN_PROTOCOL = "IPv4/IPv6"
    const val APN_ROAMING_PROTOCOL = "IPv4/IPv6"
    const val NETWORK_TYPE = "unspecified"

    val fields: List<ApnField> =
        listOf(
            ApnField(key = ApnFieldKey.NAME, value = NAME, copyable = true),
            ApnField(key = ApnFieldKey.APN, value = APN, copyable = true),
            ApnField(key = ApnFieldKey.APN_TYPE, value = APN_TYPE, copyable = true),
            ApnField(key = ApnFieldKey.APN_PROTOCOL, value = APN_PROTOCOL, copyable = false),
            ApnField(key = ApnFieldKey.APN_ROAMING_PROTOCOL, value = APN_ROAMING_PROTOCOL, copyable = false),
            ApnField(key = ApnFieldKey.NETWORK_TYPE, value = NETWORK_TYPE, copyable = false),
        )
}
