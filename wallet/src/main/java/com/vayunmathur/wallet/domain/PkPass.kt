
package com.vayunmathur.wallet.domain

import kotlinx.serialization.Serializable

/** Kind of pass, from the single top-level pass-style object in pass.json. */
enum class PassKind { BOARDING_PASS, EVENT_TICKET, COUPON, GENERIC, STORE_CARD }

/** Origin of a stored pass row in Wallet. */
enum class PassSource { PKPASS, LOYALTY_CARD, BCBP_BOARDING_PASS }

/**
 * Manifest trust classification. [VERIFIED_MANIFEST] means only that a signature
 * file is present and every manifest SHA-1 matches the file bytes; it never
 * means the Apple certificate chain was verified (this app does not do that).
 */
enum class PassTrust { VERIFIED_MANIFEST, UNSIGNED_OR_INVALID }

/** One pass field (primary/secondary/auxiliary/back). */
@Serializable
data class PassField(
    val key: String,
    val label: String = "",
    val value: String = "",
)

/** Barcode payload from pass.json. */
@Serializable
data class PassBarcode(
    val format: String = "",
    val message: String = "",
)

/** A parsed .pkpass: pure value, no Android types. */
data class ParsedPass(
    val kind: PassKind,
    val passTypeIdentifier: String,
    val serialNumber: String,
    val organizationName: String,
    val description: String,
    val logoText: String,
    val primaryFields: List<PassField>,
    val secondaryFields: List<PassField>,
    val auxiliaryFields: List<PassField>,
    val backFields: List<PassField>,
    val barcode: PassBarcode?,
    val relevantDate: String,
    val expirationDate: String,
    val backgroundColor: String,
    val foregroundColor: String,
    val trust: PassTrust,
)
