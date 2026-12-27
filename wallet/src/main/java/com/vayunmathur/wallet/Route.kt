package com.vayunmathur.wallet

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

@Serializable
/** Navigation destinations for the wallet app. */
sealed interface Route : NavKey {
    @Serializable
    /** Startup placeholder shown while initial passes load from Room. */
    data object Loading : Route

    @Serializable
    /** Stored pass list. */
    data object PassList : Route

    @Serializable
    /** One pass, by stored pass id. */
    data class PassDetail(
        val passId: String,
    ) : Route

    @Serializable
    /** Delete confirmation for one pass. */
    data class DeletePass(
        val passId: String,
    ) : Route

    @Serializable
    /** Camera barcode & IATA BCBP boarding-pass scanner. */
    data object ScanBarcode : Route

    @Serializable
    /** Create or edit a loyalty, membership, or gift card. */
    data class EditLoyaltyCard(
        val passId: String? = null,
        val initialBarcode: String = "",
        val initialFormat: String = "",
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
    /** Paste or type a raw barcode / IATA BCBP boarding-pass payload. */
    data object PasteBarcodeDialog : Route
}
