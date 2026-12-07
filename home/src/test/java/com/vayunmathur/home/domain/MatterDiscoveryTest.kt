package com.vayunmathur.home.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Matter mDNS TXT / instance parsing. Fixtures are fixed spec-shaped values. */
class MatterDiscoveryTest {
    @Test
    fun commissionableParsesFullTxt() {
        val node =
            parseCommissionable(
                "ABCD1234",
                mapOf(
                    "D" to "3840",
                    "VP" to "FFF1-8000",
                    "CM" to "1",
                    "DT" to "256",
                    "PH" to "3",
                    "PI" to "QR",
                ),
            )
        assertNotNull(node)
        assertEquals(3840, node.discriminator)
        assertEquals(0xFFF1, node.vendorId)
        assertEquals(0x8000, node.productId)
        assertEquals(1, node.commissioningMode)
        assertEquals(256, node.deviceType)
        assertEquals(1_003_840L, node.provisionalNodeId)
    }

    @Test
    fun commissionableRequiresDiscriminator() {
        assertNull(parseCommissionable("X", mapOf("VP" to "FFF1-8000")))
        assertNull(parseCommissionable("X", mapOf("D" to "4096")))
        assertNull(parseCommissionable("X", mapOf("D" to "abc")))
    }

    @Test
    fun commissionableToleratesBadVendorProduct() {
        val node = parseCommissionable("X", mapOf("D" to "12", "VP" to "garbage"))
        assertNotNull(node)
        assertNull(node.vendorId)
        assertNull(node.productId)
    }

    @Test
    fun operationalParsesFabricAndNode() {
        val node = parseOperational("0000000000000018000000000000002A")
        assertNotNull(node)
        assertEquals(0x18L, node.fabricId)
        assertEquals(0x2AL, node.nodeId)
    }

    @Test
    fun operationalRejectsShortOrNonHex() {
        assertNull(parseOperational("0018"))
        assertNull(parseOperational("ZZZZZZZZZZZZZZZZ000000000000002A"))
        assertTrue(parseOperational("AAAAAAAAAAAAAAAAFFFFFFFFFFFFFFFF") != null)
    }
}
