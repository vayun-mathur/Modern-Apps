package com.vayunmathur.wallet.sync

import com.vayunmathur.library.wearlink.wallet.WalletWearProtocol
import com.vayunmathur.library.wearlink.wallet.WalletWearSnapshot
import com.vayunmathur.library.wearlink.wallet.WearPass
import com.vayunmathur.library.wearlink.wallet.WearPassField
import com.vayunmathur.library.wearlink.wallet.buildWalletSnapshot
import com.vayunmathur.library.wearlink.wallet.isExpiredAt
import com.vayunmathur.library.wearlink.wallet.orderWearPasses
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WalletWearProtocolTest {
    private fun pass(
        id: String,
        description: String = "Pass $id",
    ) = WearPass(
        id = id,
        kind = "EVENT_TICKET",
        organizationName = "Maproj",
        description = description,
        logoText = "Maproj",
        primaryFields = listOf(WearPassField("Gate", "B7")),
        relevantDate = "2027-01-01T08:00:00Z",
        expirationDate = "2027-01-02T08:00:00Z",
        expirationAtMillis = 1_800_000_000_000L,
        barcodeFormat = "PKBarcodeFormatQR",
        barcodeMessage = "MSG-$id",
    )

    @Test
    fun goldenSnapshotJson() {
        val snapshot = WalletWearSnapshot(generatedAtMillis = 1_000L, passes = listOf(pass("type:ABC")))
        assertEquals(
            """{"generatedAtMillis":1000,"passes":[{"id":"type:ABC","kind":"EVENT_TICKET",""" +
                """"organizationName":"Maproj","description":"Pass type:ABC","logoText":"Maproj",""" +
                """"primaryFields":[{"label":"Gate","value":"B7"}],"relevantDate":"2027-01-01T08:00:00Z",""" +
                """"expirationDate":"2027-01-02T08:00:00Z","expirationAtMillis":1800000000000,""" +
                """"barcodeFormat":"PKBarcodeFormatQR","barcodeMessage":"MSG-type:ABC"}]}""",
            WalletWearProtocol.json.encodeToString(snapshot),
        )
    }

    @Test
    fun snapshotRoundTrip() {
        val snapshot = WalletWearSnapshot(9L, listOf(pass("a:1"), pass("b:2")), truncated = true)
        assertEquals(
            snapshot,
            WalletWearProtocol.json.decodeFromString<WalletWearSnapshot>(
                WalletWearProtocol.json.encodeToString(snapshot),
            ),
        )
    }

    @Test
    fun buildCapsPassCountAndFields() {
        val many = (1..40).map { pass("t:$it") }
        val snapshot = buildWalletSnapshot(many, generatedAtMillis = 5L)
        assertEquals(WalletWearProtocol.MAX_PASSES, snapshot.passes.size)
        assertTrue(snapshot.truncated)
        val wide =
            pass("t:x").copy(
                description = "d".repeat(500),
                primaryFields = (1..10).map { WearPassField("L$it".repeat(30), "V$it" + "v".repeat(300)) },
                barcodeMessage = "m".repeat(2_000),
            )
        val capped = buildWalletSnapshot(listOf(wide), 5L).passes.single()
        assertEquals(WalletWearProtocol.MAX_TEXT_CHARS, capped.description.length)
        assertEquals(WalletWearProtocol.MAX_PRIMARY_FIELDS, capped.primaryFields.size)
        assertEquals(
            WalletWearProtocol.MAX_FIELD_VALUE_CHARS,
            capped.primaryFields
                .first()
                .value.length,
        )
        assertEquals(WalletWearProtocol.MAX_BARCODE_MESSAGE_CHARS, capped.barcodeMessage.length)
    }

    @Test
    fun buildEnforcesByteCap() {
        val big =
            (1..30).map {
                pass("t:$it").copy(
                    otherFields = (1..8).map { f -> WearPassField("L$f", "v".repeat(200)) },
                    barcodeMessage = "m".repeat(1_024),
                )
            }
        val snapshot = buildWalletSnapshot(big, 5L)
        val bytes =
            WalletWearProtocol.json
                .encodeToString(snapshot)
                .encodeToByteArray()
                .size
        assertTrue(bytes <= WalletWearProtocol.MAX_JSON_BYTES, "snapshot $bytes bytes over cap")
        assertTrue(snapshot.truncated)
    }

    @Test
    fun expiredOrderingAndDimming() {
        val live = pass("t:live").copy(expirationAtMillis = 2_000L)
        val expired = pass("t:old").copy(expirationAtMillis = 500L)
        assertFalse(live.isExpiredAt(1_000L))
        assertTrue(expired.isExpiredAt(1_000L))
        assertEquals(listOf("t:live", "t:old"), orderWearPasses(listOf(expired, live), 1_000L).map { it.id })
    }
}
