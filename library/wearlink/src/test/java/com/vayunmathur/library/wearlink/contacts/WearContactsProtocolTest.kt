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

    @Test
    fun `handoff TTL freshness accepts legacy and in-window timestamps, rejects stale or skewed`() {
        val now = 1_700_000_000_000L
        val legacy = WearHandoffRequest(WearHandoffRequest.KIND_CALL, "123")
        assertTrue(legacy.isFreshAt(now))

        val fresh = legacy.copy(requestedAtMillis = now - 10_000L)
        assertTrue(fresh.isFreshAt(now))
        assertTrue(legacy.copy(requestedAtMillis = now - WearHandoffRequest.MAX_AGE_MS).isFreshAt(now))
        assertTrue(legacy.copy(requestedAtMillis = now - WearHandoffRequest.MIN_AGE_MS).isFreshAt(now))

        val expired = legacy.copy(requestedAtMillis = now - WearHandoffRequest.MAX_AGE_MS - 1L)
        val tooFuture = legacy.copy(requestedAtMillis = now - WearHandoffRequest.MIN_AGE_MS + 1L)
        val negative = legacy.copy(requestedAtMillis = -1L)
        assertTrue(!expired.isFreshAt(now))
        assertTrue(!tooFuture.isFreshAt(now))
        assertTrue(!negative.isFreshAt(now))

        // Additive field round-trips while legacy JSON decodes to 0L.
        val encoded = WearContactsProtocol.json.encodeToString(fresh)
        assertEquals(fresh, WearContactsProtocol.json.decodeFromString<WearHandoffRequest>(encoded))
        val decodedLegacy = WearContactsProtocol.json.decodeFromString<WearHandoffRequest>(
            """{"kind":"call","value":"123"}""",
        )
        assertEquals(0L, decodedLegacy.requestedAtMillis)
    }

    @Test
    fun `malformed or short base64 photos are stripped and never yield negative bytes`() {
        val badPhotos = listOf("==", "=", "A==", "====", "A=AA", "AB!C", "ABC", "")
        for (bad in badPhotos) {
            assertTrue(WearSnapshotBuilder.decodedPhotoBytes(bad) >= 0, "negative bytes for '$bad'")
            assertTrue(!WearSnapshotBuilder.isValidPhotoBase64(bad), "should reject '$bad'")
            val selected = WearSnapshotBuilder.select(
                listOf(WearContact(1L, "Ada", listOf("123"), photoBase64 = bad)),
            )
            assertNull(selected.single().photoBase64, "bad photo '$bad' must be stripped")
        }
        assertTrue(WearSnapshotBuilder.isValidPhotoBase64("QUJD"))
        assertTrue(WearSnapshotBuilder.isValidPhotoBase64("QU=="))
        assertTrue(WearSnapshotBuilder.isValidPhotoBase64("QUJ="))
    }

    @Test
    fun `chunk packing accounts for contacts field overhead and never exceeds MAX_CHUNK_BYTES`() {
        // Pack contacts whose combined size lands right around the 50,000-byte boundary
        // where a 13-byte undercount previously caused serialized chunks to exceed the cap.
        val payload = "A".repeat(4_800)
        val contacts = (1..30).map { i ->
            WearContact(
                id = i.toLong(),
                name = "Contact %02d".format(i),
                phones = listOf("+1555000%04d".format(i)),
                photoBase64 = payload,
            )
        }
        val selected = WearSnapshotBuilder.select(contacts)
        val chunks = WearSnapshotBuilder.chunk(1_700_000_000_000L, selected)
        assertTrue(chunks.size >= 2)
        for (chunk in chunks) {
            val encodedSize = WearContactsProtocol.json.encodeToString(chunk).encodeToByteArray().size
            assertTrue(
                encodedSize <= WearContactsProtocol.MAX_CHUNK_BYTES,
                "chunk ${chunk.index} exceeded MAX_CHUNK_BYTES: $encodedSize",
            )
        }
        // Also test near-exact boundary with small contacts filling remaining bytes.
        val smallContacts = (1..2_000).map { i ->
            WearContact(i.toLong(), "N%04d".format(i), listOf("555%04d".format(i)))
        }
        val smallChunks = WearSnapshotBuilder.chunk(999_999_999_999L, smallContacts)
        for (chunk in smallChunks) {
            val encodedSize = WearContactsProtocol.json.encodeToString(chunk).encodeToByteArray().size
            assertTrue(
                encodedSize <= WearContactsProtocol.MAX_CHUNK_BYTES,
                "small chunk ${chunk.index} exceeded MAX_CHUNK_BYTES: $encodedSize",
            )
        }
    }

    @Test
    fun `selectWithTotal reports post-dedupe totalContacts`() {
        val device = WearContact(1L, "Ada", listOf("4155550100"), listOf("ada@example.com"))
        val sim = WearContact(-100L, "Ada", listOf("+1 415 555 0100"))
        val blank = WearContact(2L, "   ")
        val result = WearSnapshotBuilder.selectWithTotal(listOf(device, sim, blank))
        assertEquals(1, result.totalContacts)
        assertEquals(1, result.selected.size)
        val manifest = WearSnapshotBuilder.manifest(1L, result.totalContacts, result.selected, 1, 1L)
        assertEquals(1, manifest.totalContacts)
        assertTrue(!manifest.truncated)
    }
}
