package com.vayunmathur.wallet

import com.vayunmathur.library.util.NavKey
import com.vayunmathur.wallet.domain.IdentityDocumentType
import kotlinx.serialization.Serializable

@Serializable
/** Navigation destinations for the 3-tab digital wallet app. */
sealed interface Route : NavKey {
    @Serializable
    /** Startup placeholder shown while initial passes and identity records load from Room. */
    data object Loading : Route

    @Serializable
    /** Tab 1 — Passes (boarding passes, event tickets, transit & parking, coupons & vouchers). */
    data object PassList : Route

    @Serializable
    /** Tab 2 — Cards (loyalty & rewards, gift cards, memberships & clubs). */
    data object Cards : Route

    @Serializable
    /** Tab 3 — Identity (biometric-gated strictly structured identity documents). */
    data object Identity : Route

    @Serializable
    /** One pass or card, by stored pass id. */
    data class PassDetail(
        val passId: String,
    ) : Route

    @Serializable
    /** Delete confirmation for one pass or card. */
    data class DeletePass(
        val passId: String,
    ) : Route

    @Serializable
    /** Camera barcode, IATA BCBP boarding-pass, and optional AAMVA PDF417 driver's license scanner. */
    data class ScanBarcode(
        val preferIdentityLicense: Boolean = false,
    ) : Route

    @Serializable
    /** Create or edit a structured loyalty, gift, or membership card. */
    data class EditLoyaltyCard(
        val passId: String? = null,
        val initialBarcode: String = "",
        val initialFormat: String = "",
        val initialCategory: String = "",
    ) : Route

    @Serializable
    /** Full-screen high-contrast barcode zoom modal. */
    data class BarcodeZoom(
        val passId: String,
    ) : Route

    @Serializable
    /** Edit personal notes attached to a pass or card. */
    data class EditPassNotes(
        val passId: String,
    ) : Route

    @Serializable
    /** Paste or type a raw barcode, IATA BCBP boarding pass, or AAMVA payload. */
    data object PasteBarcodeDialog : Route

    @Serializable
    /** Detail screen for one stored identity document. */
    data class IdentityDetail(
        val documentId: String,
    ) : Route

    @Serializable
    /** Create or edit a strictly typed identity document. */
    data class EditIdentityDocument(
        val documentId: String? = null,
        val documentType: String = IdentityDocumentType.PASSPORT.name,
        val prefillFromAamva: Boolean = false,
    ) : Route

    @Serializable
    /** Delete confirmation for one stored identity document and its app-private photos. */
    data class DeleteIdentityDocument(
        val documentId: String,
    ) : Route

    @Serializable
    /** Structured picker dialog for choosing which of the 9 identity document types to add. */
    data object ChooseIdentityTypeDialog : Route

    @Serializable
    /** Material 3 date picker dialog returning an ISO `YYYY-MM-DD` selection via NavResultRegistry. */
    data class WalletDatePickerDialog(
        val resultKey: String,
        val initialIsoDate: String = "",
        val allowClear: Boolean = true,
    ) : Route

    @Serializable
    /** Searchable offline ISO-3166 country picker dialog returning a 2-letter code via NavResultRegistry. */
    data class CountryPickerDialog(
        val resultKey: String,
        val selectedCode: String = "",
    ) : Route
}
