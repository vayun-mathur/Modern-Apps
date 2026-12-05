package com.vayunmathur.library.wearlink.contacts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString

class WearContactsProtocolTest {

    @Test
    fun `photo round-trips and old json decodes with defaults`() {
        val contact = WearContact(
            1L, "Ada", listOf("123"),
            photoBase64 = "QUJD",
            platforms = WearContactPlatforms(call = listOf("sim")),
        )
        val encoded = WearContactsProtocol.json.encodeToString(contact)
        assertEquals(contact, WearContactsProtocol.json.decodeFromString<WearContact>(encoded))
        val old = WearContactsProtocol.json.decodeFromString<WearContact>(
            """{"id":1,"name":"Ada","phones":["123"]}""",
        )
        assertNull(old.photoBase64)
        assertEquals(WearContactPlatforms(), old.platforms)
    }

    @Test
    fun `builder drops oversized photo but keeps the contact`() {
        val selected = WearSnapshotBuilder.select(
            listOf(
                WearContact(
                    1L, "Ada", listOf("123"),
                    photoBase64 = "A".repeat(WearContactsProtocol.MAX_PHOTO_BASE64_CHARS + 4),
                ),
            ),
        )
        assertEquals(1, selected.size)
        assertNull(selected.single().photoBase64)
        assertTrue(WearContactsProtocol.MAX_PHOTO_BYTES <= 8_192)
        assertTrue(WearContactsProtocol.MAX_PHOTO_DIMENSION_PX <= 96)
    }
}
