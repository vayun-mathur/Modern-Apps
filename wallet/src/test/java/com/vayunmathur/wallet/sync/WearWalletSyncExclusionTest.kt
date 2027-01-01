package com.vayunmathur.wallet.sync

import com.vayunmathur.library.wearlink.wallet.WalletWearProtocol
import com.vayunmathur.wallet.data.IdentityDocument
import com.vayunmathur.wallet.data.LoyaltyCardDraft
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.data.PassBuilders
import com.vayunmathur.wallet.domain.CardCategory
import com.vayunmathur.wallet.domain.IdentityCodec
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.WalletBarcodeFormat
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearWalletSyncExclusionTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val encodeFields: (List<PassField>) -> String = {
        json.encodeToString(ListSerializer(PassField.serializer()), it)
    }
    private val decodeFields: (String) -> List<PassField> = { text ->
        runCatching { json.decodeFromString(ListSerializer(PassField.serializer()), text) }.getOrDefault(emptyList())
    }

    @Test
    fun `watch snapshot strictly excludes IdentityDocuments and gift card PINs`() {
        val boarding = sampleBoardingPass()
        val giftCard = sampleGiftCard()
        val rogueIdentityRow =
            boarding.copy(
                id = "local.wallet.identity:PP99",
                serialNumber = "PP99",
                passTypeIdentifier = "local.wallet.identity",
                source = "IDENTITY_DOCUMENT",
                barcodeMessage = "PASSPORT-SECRET-998877",
            )
        val identityDoc = sampleIdentityDoc()

        val snapshot =
            buildWatchWalletSnapshot(
                passes = listOf(boarding, giftCard, rogueIdentityRow),
                decodeFields = decodeFields,
                generatedAtMillis = FIXED_NOW_MS,
                nowMs = FIXED_NOW_MS,
            )
        val wireJson = WalletWearProtocol.json.encodeToString(snapshot)

        assertEquals(2, snapshot.passes.size)
        assertTrue(snapshot.passes.any { it.id == boarding.id })
        assertTrue(snapshot.passes.any { it.id == giftCard.id })
        assertFalse(snapshot.passes.any { it.id == rogueIdentityRow.id })
        assertFalse(wireJson.contains("PASSPORT-SECRET-998877"))
        assertFalse(wireJson.contains("SECRET-PASSPORT-554433"))
        assertFalse(wireJson.contains(identityDoc.id))
        assertFalse(wireJson.contains("SECRET-PIN-7391"))
    }

    private fun sampleBoardingPass(): Pass =
        Pass(
            id = "pass.air:FLT1",
            serialNumber = "FLT1",
            passTypeIdentifier = "pass.air",
            kind = "BOARDING_PASS",
            organizationName = "Maproj Air",
            description = "Flight to Zurich",
            logoText = "MA 200",
            fileName = "",
            importedAt = FIXED_NOW_MS,
            trust = "SCANNED_BCBP",
            relevantDate = "2027-01-01T08:00:00Z",
            expirationDate = "2027-01-02T08:00:00Z",
            backgroundColor = "rgb(20, 80, 160)",
            foregroundColor = "rgb(255, 255, 255)",
            primaryFieldsJson = encodeFields(listOf(PassField("seat", "Seat", "12A"))),
            secondaryFieldsJson = "[]",
            auxiliaryFieldsJson = "[]",
            backFieldsJson = "[]",
            barcodeFormat = "PKBarcodeFormatAztec",
            barcodeMessage = "M1BOARDING",
        )

    private fun sampleGiftCard(): Pass =
        PassBuilders.fromLoyaltyDraft(
            draft =
                LoyaltyCardDraft(
                    storeName = "Global Books",
                    cardNumber = "998877665544",
                    format = WalletBarcodeFormat.CODE_128,
                    balance = "50.00",
                    cardCategory = CardCategory.GIFT_CARD,
                    balanceCurrency = "EUR",
                    cardPin = "SECRET-PIN-7391",
                ),
            existing = null,
            encodeFields = encodeFields,
            nowMs = FIXED_NOW_MS,
        )

    private fun sampleIdentityDoc(): IdentityDocument =
        IdentityDocument(
            id = "id-passport-1",
            type = IdentityDocumentType.PASSPORT.name,
            title = "Ada Lovelace",
            subtitle = "United Kingdom (GB)",
            fieldsJson =
                IdentityCodec.encode(
                    IdentityFields.Passport(
                        fullName = "Ada Lovelace",
                        issuingCountryCode = "GB",
                        passportNumber = "SECRET-PASSPORT-554433",
                    ),
                ),
            createdAt = FIXED_NOW_MS,
            updatedAt = FIXED_NOW_MS,
        )

    private companion object {
        const val FIXED_NOW_MS = 1_786_500_000_000L
    }
}
