package com.vayunmathur.contacts.domain

/**
 * Capacity and field-length limits of a SIM or eSIM `EF_ADN` elementary file,
 * as reported by `SimPhonebookContract.ElementaryFiles`.
 */
data class SimAdnCapabilities(
    val maxRecords: Int,
    val recordCount: Int,
    val nameMaxLength: Int,
    val phoneNumberMaxLength: Int,
) {
    /** True when this subscription exposes at least one writable `EF_ADN` record slot. */
    val isWritable: Boolean
        get() = maxRecords > 0
}

/**
 * Metadata and capabilities for one active physical SIM or eSIM subscription.
 *
 * [phoneNumber] holds the subscription's own line number when readable from the
 * telephony stack (both physical SIMs and eSIMs). [adnCapabilities] is null when
 * `SimPhonebookContract.ElementaryFiles` is unavailable on the host, in which case
 * legacy `content://icc/adn` fallback remains enabled.
 */
data class SimProfile(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String?,
    val carrierName: String?,
    val phoneNumber: String? = null,
    val isEmbedded: Boolean = false,
    val adnCapabilities: SimAdnCapabilities? = null,
) {
    /** 1-based physical slot number for display. */
    val slotNumber: Int
        get() = if (slotIndex >= 0) slotIndex + 1 else 1

    /** Opaque stable account name stored for this subscription's virtual SIM account. */
    val accountName: String
        get() = subscriptionId.toString()

    /** True when this subscription exposes a readable own phone number. */
    val hasPhoneNumber: Boolean
        get() = !phoneNumber.isNullOrBlank()

    /**
     * True when this subscription should be offered as a writable SIM contact target.
     * Subscriptions whose `ElementaryFiles` report zero `EF_ADN` capacity (common on
     * data-only or ADN-less eSIMs) are excluded while still surfacing [phoneNumber].
     */
    val supportsWritablePhonebook: Boolean
        get() = adnCapabilities == null || adnCapabilities.isWritable

    /** Carrier or display name suitable for appending after [baseLabel], or null if redundant. */
    fun secondaryLabel(baseLabel: String): String? =
        carrierName?.trim()?.takeIf { it.isNotEmpty() }
            ?: displayName?.trim()?.takeIf { it.isNotEmpty() && !it.equals(baseLabel, ignoreCase = true) }
}

/**
 * Pure representation of one SIM/eSIM `EF_ADN` phonebook entry.
 *
 * When [recordNumber] is positive, the record is slot-addressed via
 * `SimPhonebookContract.SimRecords` and keeps a stable identity across edits.
 * Otherwise [rawId] holds any legacy ICC `_id` exposed by `content://icc/adn`.
 */
data class SimRecord(
    val rawId: Long = -1L,
    val name: String,
    val number: String,
    val emails: String? = null,
    val subscriptionId: Int? = null,
    val anrs: String? = null,
    val recordNumber: Int? = null,
) {
    /** True when this entry has a valid 1-based `EF_ADN` slot number. */
    val hasSlotAddress: Boolean
        get() = recordNumber != null && recordNumber > 0

    /** User-visible SIM record index: slot number when present, else legacy raw `_id`. */
    val displayIndex: Long?
        get() = recordNumber?.takeIf { it > 0 }?.toLong() ?: rawId.takeIf { it >= 0L }
}

/**
 * A SIM account registered in the system contacts provider
 * (`ContactsContract.SimContacts.getSimAccounts`).
 */
data class ProviderSimAccount(
    val name: String,
    val type: String,
    val simSlotIndex: Int,
    val efType: Int,
)
