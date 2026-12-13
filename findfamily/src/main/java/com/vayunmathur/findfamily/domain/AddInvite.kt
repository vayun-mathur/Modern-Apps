package com.vayunmathur.findfamily.domain

/** A tapped invite: sender id plus the `k=` bundle fingerprint it vouched for (null = legacy link). */
data class AddInvite(val id: Long, val fingerprint: String? = null)
