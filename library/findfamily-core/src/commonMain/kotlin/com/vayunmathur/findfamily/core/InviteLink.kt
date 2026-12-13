package com.vayunmathur.findfamily.core

/** Canonical invite links (spec §2): https bounce, ids+ fingerprint in fragment. */
object InviteLink {
    const val SHARE_BASE = "https://maproj.org/ff/share"
    fun inviteLink(userId: Long, fingerprintB64Url: String?): String {
        val base = "$SHARE_BASE#id=" + Base26.encode(userId)
        return if (fingerprintB64Url.isNullOrEmpty()) base else base + "&k=" + fingerprintB64Url
    }
    /** Parses findfamily://add/<base26>?k=<fp>; null when malformed. */
    fun parseDeepLink(scheme: String?, host: String?, segment: String?, k: String?): Pair<Long, String?>? {
        if (scheme?.lowercase() != "findfamily" || host?.lowercase() != "add") return null
        val id = segment?.let { Base26.decode(it) } ?: return null
        val fp = k?.trim()?.takeIf { it.isNotEmpty() && it.length <= 128 && it.all { c -> c.code >= 0x21 && c.code != 0x7F } }
        return id to fp
    }
}
