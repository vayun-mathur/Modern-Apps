package com.vayunmathur.wallet.data

import com.vayunmathur.wallet.domain.AviationCatalog
import com.vayunmathur.wallet.domain.BcbpBoardingPass
import com.vayunmathur.wallet.domain.CardColors
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.PassKind
import com.vayunmathur.wallet.domain.PassSource
import com.vayunmathur.wallet.domain.WalletBarcodeFormat
import com.vayunmathur.wallet.domain.parseUserExpiryDate
import java.security.MessageDigest
import java.util.Locale

/** Editable draft values for creating or updating a loyalty/membership/gift card. */
data class LoyaltyCardDraft(
    val existingPassId: String? = null,
    val storeName: String,
    val cardNumber: String,
    val format: WalletBarcodeFormat,
    val accentRgb: String = CardColors.DEFAULT_LOYALTY_RGB,
    val kind: PassKind = PassKind.STORE_CARD,
    val balance: String = "",
    val expiryDateInput: String = "",
    val notes: String = "",
)

/**
 * Pure builders turning loyalty card drafts, scanned IATA BCBP boarding passes,
 * and duplicated passes into Room [Pass] rows.
 */
object PassBuilders {
    private const val LOYALTY_TYPE_PREFIX = "local.wallet.loyalty"
    private const val BCBP_TYPE_PREFIX = "local.wallet.bcbp"
    private const val HASH_CHARS = 16

    /** Builds a [Pass] row for a new or edited loyalty/membership/gift card. */
    fun fromLoyaltyDraft(
        draft: LoyaltyCardDraft,
        existing: Pass?,
        encodeFields: (List<PassField>) -> String,
        nowMs: Long,
    ): Pass {
        val store = draft.storeName.trim()
        val number = draft.cardNumber.trim()
        val balance = draft.balance.trim()
        val notes = draft.notes.trim()
        val expiryIso = parseUserExpiryDate(draft.expiryDateInput).orEmpty()
        val serial = existing?.serialNumber ?: "card-$nowMs-${shortHash("$store:$number:$nowMs")}"
        val typeId = existing?.passTypeIdentifier ?: LOYALTY_TYPE_PREFIX
        val id = existing?.id ?: "$typeId:$serial"
        val primary =
            buildList {
                add(PassField("card_number", "Card number", number))
                if (balance.isNotEmpty()) add(PassField("balance", "Balance", balance))
            }
        val secondary = listOf(PassField("barcode_format", "Format", draft.format.displayName))
        return Pass(
            id = id,
            serialNumber = serial,
            passTypeIdentifier = typeId,
            kind = draft.kind.name,
            organizationName = store,
            description = if (balance.isNotEmpty()) "$store · $balance" else store,
            logoText = store,
            fileName = "",
            importedAt = existing?.importedAt ?: nowMs,
            trust = "LOCAL_CARD",
            relevantDate = "",
            expirationDate = expiryIso,
            backgroundColor = draft.accentRgb.ifBlank { CardColors.DEFAULT_LOYALTY_RGB },
            foregroundColor = CardColors.DEFAULT_FOREGROUND_RGB,
            primaryFieldsJson = encodeFields(primary),
            secondaryFieldsJson = encodeFields(secondary),
            auxiliaryFieldsJson = "[]",
            backFieldsJson = "[]",
            barcodeFormat = draft.format.storageCode,
            barcodeMessage = number,
            source = PassSource.LOYALTY_CARD.name,
            isPinned = existing?.isPinned ?: false,
            notes = notes,
            balance = balance,
            flightStatusJson = "",
        )
    }

    /**
     * Builds a rich [PassKind.BOARDING_PASS] row from a scanned IATA BCBP M1 barcode,
     * preserving [boardingPass.raw] byte-for-byte in [Pass.barcodeMessage].
     */
    fun fromBcbp(
        boardingPass: BcbpBoardingPass,
        format: WalletBarcodeFormat,
        catalog: AviationCatalog,
        encodeFields: (List<PassField>) -> String,
        nowMs: Long,
    ): Pass {
        val leg = boardingPass.primaryLeg
        val originInfo = catalog.airport(leg.originIata)
        val destInfo = catalog.airport(leg.destinationIata)
        val airlineName = catalog.airline(leg.operatingCarrier)?.name ?: leg.operatingCarrier.ifBlank { "Airline" }
        val routeLabel = "${leg.originIata} → ${leg.destinationIata}"
        val headline = if (leg.fullFlightCode.isNotBlank()) "${leg.fullFlightCode} · $routeLabel" else routeLabel
        val destCity = destInfo?.city?.takeIf { it.isNotBlank() } ?: leg.destinationIata
        val serial = shortHash(boardingPass.raw)
        return Pass(
            id = "$BCBP_TYPE_PREFIX:$serial",
            serialNumber = serial,
            passTypeIdentifier = BCBP_TYPE_PREFIX,
            kind = PassKind.BOARDING_PASS.name,
            organizationName = airlineName,
            description = "Flight to $destCity",
            logoText = headline,
            fileName = "",
            importedAt = nowMs,
            trust = "SCANNED_BCBP",
            relevantDate = leg.flightDate?.let { "${it}T00:00:00Z" }.orEmpty(),
            expirationDate =
                leg.flightDate
                    ?.plusDays(1)
                    ?.let { "${it}T23:59:59Z" }
                    .orEmpty(),
            backgroundColor = CardColors.DEFAULT_BOARDING_RGB,
            foregroundColor = CardColors.DEFAULT_FOREGROUND_RGB,
            primaryFieldsJson = encodeFields(buildBcbpPrimaryFields(routeLabel, leg.seatNumber)),
            secondaryFieldsJson = encodeFields(buildBcbpSecondaryFields(leg)),
            auxiliaryFieldsJson = encodeFields(buildBcbpAuxFields(boardingPass, originInfo?.name, destInfo?.name)),
            backFieldsJson = encodeFields(buildBcbpBackFields(boardingPass)),
            barcodeFormat = format.storageCode,
            barcodeMessage = boardingPass.raw,
            source = PassSource.BCBP_BOARDING_PASS.name,
        )
    }

    private fun buildBcbpPrimaryFields(
        routeLabel: String,
        seatNumber: String,
    ): List<PassField> =
        buildList {
            add(PassField("route", "Route", routeLabel))
            if (seatNumber.isNotBlank()) add(PassField("seat", "Seat", seatNumber))
        }

    private fun buildBcbpSecondaryFields(leg: com.vayunmathur.wallet.domain.BcbpLeg): List<PassField> =
        buildList {
            if (leg.fullFlightCode.isNotBlank()) add(PassField("flight", "Flight", leg.fullFlightCode))
            if (leg.pnr.isNotBlank()) add(PassField("pnr", "PNR", leg.pnr))
            if (leg.cabinClass.isNotBlank()) add(PassField("cabin", "Cabin", leg.cabinClass))
            if (leg.flightDate != null) add(PassField("date", "Date", leg.flightDate.toString()))
        }

    private fun buildBcbpAuxFields(
        boardingPass: BcbpBoardingPass,
        originName: String?,
        destName: String?,
    ): List<PassField> {
        val leg = boardingPass.primaryLeg
        return buildList {
            add(PassField("passenger", "Passenger", boardingPass.passengerDisplayName))
            if (leg.checkInSequence.isNotBlank()) add(PassField("seq", "Sequence", leg.checkInSequence))
            if (!originName.isNullOrBlank()) add(PassField("origin_airport", "From", originName))
            if (!destName.isNullOrBlank()) add(PassField("dest_airport", "To", destName))
        }
    }

    private fun buildBcbpBackFields(boardingPass: BcbpBoardingPass): List<PassField> {
        val leg = boardingPass.primaryLeg
        return buildList {
            if (leg.frequentFlyerNumber.isNotBlank()) {
                val ff = listOf(leg.frequentFlyerAirline, leg.frequentFlyerNumber).filter { it.isNotBlank() }
                add(PassField("ff", "Frequent flyer", ff.joinToString(" ")))
            }
            if (leg.eTicketNumber.isNotBlank()) add(PassField("eticket", "e-Ticket", leg.eTicketNumber))
            if (leg.baggageAllowance.isNotBlank()) add(PassField("baggage", "Baggage", leg.baggageAllowance))
            boardingPass.legs.drop(1).forEachIndexed { idx, extra ->
                val summary =
                    listOf(
                        "${extra.originIata} → ${extra.destinationIata}",
                        extra.fullFlightCode,
                        extra.seatNumber
                            .takeIf { it.isNotBlank() }
                            ?.let { "Seat $it" }
                            .orEmpty(),
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                add(PassField("leg_${idx + 2}", "Leg ${idx + 2}", summary))
            }
        }
    }

    /** Creates a copy of [original] with a fresh unique id/serial and "(Copy)" label. */
    fun duplicate(
        original: Pass,
        copySuffix: String,
        newFileName: String,
        nowMs: Long,
    ): Pass {
        val newSerial = "${original.serialNumber.take(32)}-copy-$nowMs"
        val baseTitle = original.logoText.ifBlank { original.description }.ifBlank { original.organizationName }
        val newTitle = "$baseTitle ($copySuffix)"
        return original.copy(
            id = "${original.passTypeIdentifier}:$newSerial",
            serialNumber = newSerial,
            logoText = if (original.logoText.isNotBlank()) newTitle else "",
            description = if (original.logoText.isBlank()) newTitle else original.description,
            fileName = newFileName,
            importedAt = nowMs,
            isPinned = false,
        )
    }

    private fun shortHash(input: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(input.encodeToByteArray())
            .joinToString("") { "%02x".format(Locale.US, it) }
            .take(HASH_CHARS)
}
