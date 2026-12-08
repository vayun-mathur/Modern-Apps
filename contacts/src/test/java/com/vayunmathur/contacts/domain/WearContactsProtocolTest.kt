package com.vayunmathur.contacts.domain

import com.vayunmathur.library.wearlink.contacts.WearAction
import com.vayunmathur.library.wearlink.contacts.WearActionOption
import com.vayunmathur.library.wearlink.contacts.WearActionPolicy
import com.vayunmathur.library.wearlink.contacts.WearContact
import com.vayunmathur.library.wearlink.contacts.WearContactPlatforms
import com.vayunmathur.library.wearlink.contacts.WearContactSearch
import com.vayunmathur.library.wearlink.contacts.WearDeleteContactRequest
import com.vayunmathur.library.wearlink.contacts.WearHandoffRequest
import com.vayunmathur.library.wearlink.contacts.WearContactsChunk
import com.vayunmathur.library.wearlink.contacts.WearContactsManifest
import com.vayunmathur.library.wearlink.contacts.WearContactsProtocol
import com.vayunmathur.library.wearlink.contacts.WearPresence
import com.vayunmathur.library.wearlink.contacts.WearPresencePolicy
import com.vayunmathur.library.wearlink.contacts.WearSnapshotBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString

class WearContactsProtocolTest {

    @Test
    fun `golden wire json is stable across both apps`() {
        // The wear module pins these exact strings in its own copy of this test.
        val chunk = WearContactsChunk(7L, 0, listOf(WearContact(1L, "Ada", listOf("123"), emptyList(), true)))
        assertEquals(
            """{"generation":7,"index":0,"contacts":[{"id":1,"name":"Ada","phones":["123"],"isFavorite":true}]}""",
            WearContactsProtocol.json.encodeToString(chunk),
        )
        val manifest = WearContactsManifest(7L, 2, 3000, 1000, true, 99L)
        assertEquals(
            """{"generation":7,"chunkCount":2,"totalContacts":3000,"includedContacts":1000,"truncated":true,"sentAtMillis":99}""",
            WearContactsProtocol.json.encodeToString(manifest),
        )
        assertEquals("/contacts/snapshot/chunk/3", WearContactsProtocol.chunkPath(3))
        assertEquals(3, WearContactsProtocol.chunkIndexFromPath("/contacts/snapshot/chunk/3"))
        assertNull(WearContactsProtocol.chunkIndexFromPath(WearContactsProtocol.MANIFEST_PATH))
    }

    @Test
    fun `delete request wire json is stable`() {
        assertEquals("/contacts/delete", WearContactsProtocol.DELETE_PATH)
        assertEquals(
            "{\"contactId\":42}",
            WearContactsProtocol.json.encodeToString(WearDeleteContactRequest(42L)),
        )
    }

    @Test
    fun `photo and platforms are additive and old snapshots still decode`() {
        val withPhoto = WearContact(
            2L, "Bo", listOf("456"), emptyList(), false,
            photoBase64 = "QUJD",
            platforms = WearContactPlatforms(
                call = listOf("whatsapp", "sim"),
                video = listOf("whatsapp"),
            ),
        )
        val chunk = WearContactsChunk(8L, 0, listOf(withPhoto))
        assertEquals(
            """{"generation":8,"index":0,"contacts":[{"id":2,"name":"Bo","phones":["456"],"photoBase64":"QUJD","platforms":{"call":["whatsapp","sim"],"video":["whatsapp"]}}]}""",
            WearContactsProtocol.json.encodeToString(chunk),
        )
        // Round-trip, and a pre-photo snapshot decodes with empty defaults.
        assertEquals(
            withPhoto,
            WearContactsProtocol.json.decodeFromString<WearContactsChunk>(
                WearContactsProtocol.json.encodeToString(chunk),
            ).contacts.single(),
        )
        val old = WearContactsProtocol.json.decodeFromString<WearContact>(
            """{"id":1,"name":"Ada","phones":["123"],"isFavorite":true}""",
        )
        assertNull(old.photoBase64)
        assertEquals(WearContactPlatforms(), old.platforms)
    }

    @Test
    fun `oversized photos drop, snapshot photo budget drops later photos`() {
        val oversized = "A".repeat(WearContactsProtocol.MAX_PHOTO_BASE64_CHARS + 4)
        val dropped = WearSnapshotBuilder.select(
            listOf(WearContact(1L, "Ada", listOf("1"), photoBase64 = oversized)),
        ).single()
        assertNull(dropped.photoBase64)

        // Each photo decodes to ~6,000 bytes; the 512 KB budget keeps some.
        val photo = "A".repeat(8_000)
        val many = (1..200).map {
            WearContact(it.toLong(), "Person %03d".format(it), listOf("$it"), photoBase64 = photo)
        }
        val selected = WearSnapshotBuilder.select(many)
        val keptBytes = selected.sumOf {
            it.photoBase64?.let { p -> (p.length * 3) / 4 } ?: 0
        }
        assertTrue(keptBytes <= WearContactsProtocol.MAX_SNAPSHOT_PHOTO_BYTES)
        assertTrue(selected.any { it.photoBase64 != null })
        assertTrue(selected.any { it.photoBase64 == null })
        // Chunks still respect the byte cap with photos included.
        for (chunk in WearSnapshotBuilder.chunk(3L, selected)) {
            val bytes = WearContactsProtocol.json.encodeToString(chunk).encodeToByteArray().size
            assertTrue(bytes <= WearContactsProtocol.MAX_CHUNK_BYTES, "chunk ${chunk.index} is $bytes")
        }
    }

    @Test
    fun `handoff carries platform video and email, old handoff decodes`() {
        val request = WearHandoffRequest(
            WearHandoffRequest.KIND_VIDEO, "123", WearContactsProtocol.PLATFORM_WHATSAPP, 42L,
        )
        assertEquals(
            """{"kind":"video","value":"123","platform":"whatsapp","contactId":42}""",
            WearContactsProtocol.json.encodeToString(request),
        )
        assertEquals(
            request,
            WearContactsProtocol.json.decodeFromString(
                WearContactsProtocol.json.encodeToString(request),
            ),
        )
        val old = WearContactsProtocol.json.decodeFromString<WearHandoffRequest>(
            """{"kind":"call","value":"123"}""",
        )
        assertNull(old.platform)
        assertEquals(0L, old.contactId)
    }

    @Test
    fun `cap keeps favourites first then A-Z and says it truncated`() {
        val many = (1..1_005).map { WearContact(it.toLong(), "Person %04d".format(it)) } +
            WearContact(9_999L, "Zed Favourite", isFavorite = true)
        val selected = WearSnapshotBuilder.select(many)
        assertEquals(WearContactsProtocol.MAX_CONTACTS, selected.size)
        assertEquals("Zed Favourite", selected.first().name)
        assertEquals("Person 0001", selected[1].name)
        val manifest = WearSnapshotBuilder.manifest(1L, many.size, selected, 1, 0L)
        assertTrue(manifest.truncated)
        assertEquals(many.size, manifest.totalContacts)
    }

    @Test
    fun `same person from two sources collapses to one snapshot row`() {
        // Device provider row and SIM row for one person: different ids,
        // same name and number (one carries the +1 country prefix).
        val device = WearContact(834L, "Ada Lovelace", listOf("4155550100"), listOf("ada@example.com"))
        val sim = WearContact(1084L, "Ada Lovelace", listOf("+1 415 555 0100"))
        val other = WearContact(9L, "Grace Hopper", listOf("2025550199"))
        val selected = WearSnapshotBuilder.select(listOf(device, sim, other))
        assertEquals(2, selected.size)
        // The richer copy (with the email) survives the collapse.
        assertEquals(listOf("ada@example.com"), selected.first { it.name == "Ada Lovelace" }.emails)
    }

    @Test
    fun `per-contact lists and fields are capped`() {
        val raw = WearContact(
            id = 1L,
            name = "N".repeat(200),
            phones = listOf("1", "2", "3", "4", "1", "  "),
            emails = listOf("a@x", "b@x", "c@x", "d@x"),
        )
        val selected = WearSnapshotBuilder.select(listOf(raw)).single()
        assertEquals(WearContactsProtocol.MAX_NAME_CHARS, selected.name.length)
        assertEquals(listOf("1", "2", "3"), selected.phones)
        assertEquals(3, selected.emails.size)
    }

    @Test
    fun `chunks stay under the byte cap and cover every contact once`() {
        val selected = WearSnapshotBuilder.select(
            (1..600).map {
                WearContact(it.toLong(), "Person Number $it With A Fairly Long Name", listOf("+1 415 555 %04d".format(it)), listOf("person$it@example.com"))
            },
        )
        val chunks = WearSnapshotBuilder.chunk(42L, selected)
        assertTrue(chunks.size > 1, "600 contacts must chunk")
        for (chunk in chunks) {
            val bytes = WearContactsProtocol.json.encodeToString(chunk).encodeToByteArray().size
            assertTrue(bytes <= WearContactsProtocol.MAX_CHUNK_BYTES, "chunk ${chunk.index} is $bytes bytes")
        }
        assertEquals(selected, chunks.flatMap { it.contacts })
        assertEquals(chunks.indices.toList(), chunks.map { it.index })
        assertTrue(chunks.all { it.generation == 42L })
    }

    @Test
    fun `manifest stays tiny regardless of book size and photos`() {
        // The manifest carries only six scalar fields (generation, counts,
        // timestamp): it never embeds per-contact summaries or photos, so
        // its encoded size is independent of the book. Pin that budget so
        // the conduit's manifest item can never grow toward the ~1 MB
        // Messenger Binder transaction limit: the manifest arriving is
        // what completes a snapshot on the watch, so it must stay the
        // smallest item on the wire.
        val photo = "A".repeat(8_000)
        val book = (1..89).map {
            WearContact(it.toLong(), "Person %02d".format(it), listOf("+1 415 555 %04d".format(it)), photoBase64 = photo)
        }
        val selected = WearSnapshotBuilder.select(book)
        val chunks = WearSnapshotBuilder.chunk(5L, selected)
        val manifest = WearSnapshotBuilder.manifest(5L, book.size, selected, chunks.size, 123L)
        val manifestBytes = WearContactsProtocol.json.encodeToString(manifest).encodeToByteArray()
        assertTrue(manifestBytes.size <= 256, "manifest is ${manifestBytes.size} bytes")
        assertEquals(
            """{"generation":5,"chunkCount":${chunks.size},"totalContacts":89,"includedContacts":89,"truncated":false,"sentAtMillis":123}""",
            manifestBytes.decodeToString(),
        )
        // Every item of an all-photos 89-contact publish stays far under
        // the Binder limit (chunks are capped by construction).
        for (chunk in chunks) {
            val bytes = WearContactsProtocol.json.encodeToString(chunk).encodeToByteArray().size
            assertTrue(bytes <= WearContactsProtocol.MAX_CHUNK_BYTES, "chunk ${chunk.index} is $bytes")
            assertTrue(bytes < 900_000, "chunk ${chunk.index} approaches the Binder limit: $bytes")
        }
        // Same budget at the protocol's contact cap with a maximal photo.
        val maxBook = (1..WearContactsProtocol.MAX_CONTACTS).map {
            WearContact(it.toLong(), "Person %04d".format(it), listOf("1"), photoBase64 = "A".repeat(10_922))
        }
        val maxSelected = WearSnapshotBuilder.select(maxBook)
        val maxChunks = WearSnapshotBuilder.chunk(6L, maxSelected)
        val maxManifest = WearSnapshotBuilder.manifest(6L, maxBook.size, maxSelected, maxChunks.size, 123L)
        assertTrue(
            WearContactsProtocol.json.encodeToString(maxManifest).encodeToByteArray().size <= 256,
            "cap-sized manifest grew",
        )
    }

    @Test
    fun `search matches name phone digits and email by token`() {
        val contacts = listOf(
            WearContact(1L, "Ada Lovelace", listOf("+1 (415) 555-0100"), listOf("ada@example.com")),
            WearContact(2L, "Grace Hopper", listOf("+1 202 555 0199")),
        )
        assertEquals(contacts, WearContactSearch.filter(contacts, ""))
        assertEquals(listOf(contacts[0]), WearContactSearch.filter(contacts, "ada"))
        assertEquals(listOf(contacts[0]), WearContactSearch.filter(contacts, "415 0100"))
        assertEquals(listOf(contacts[0]), WearContactSearch.filter(contacts, "ADA example"))
        assertEquals(emptyList(), WearContactSearch.filter(contacts, "hopper 0100"))
    }

    @Test
    fun `capability absent means no watch presence and no dead buttons`() {
        assertEquals(WearPresence.NO_WATCH, WearPresencePolicy.presence(0, null))
        assertFalse(WearPresencePolicy.statusText(WearPresence.NO_WATCH, null).contains("synced", ignoreCase = true))
        val contact = WearContact(1L, "Ada", listOf("123"), listOf("a@x"))
        // No handlers, no phone: nothing is offered.
        assertEquals(
            emptyList(),
            WearActionPolicy.actionsFor(contact, hasTelephony = false, hasSmsHandler = false, hasEmailHandler = false, phoneReachable = false),
        )
        // Phone reachable only: call/message/email hand off, in that order.
        // No video: this contact has no video platform (phone parity).
        assertEquals(
            listOf(
                WearActionOption(WearAction.CALL_VIA_PHONE),
                WearActionOption(WearAction.MESSAGE_VIA_PHONE),
                WearActionOption(WearAction.EMAIL_VIA_PHONE),
            ),
            WearActionPolicy.actionsFor(contact, hasTelephony = false, hasSmsHandler = false, hasEmailHandler = false, phoneReachable = true),
        )
        // Telephony watch prefers its own call; email needs a handler
        // or the phone, neither of which is present here.
        assertEquals(
            listOf(WearActionOption(WearAction.CALL_ON_WATCH)),
            WearActionPolicy.actionsFor(contact, hasTelephony = true, hasSmsHandler = false, hasEmailHandler = false, phoneReachable = false),
        )
        // Everything local: on-watch call/message/email, still no video.
        assertEquals(
            listOf(
                WearActionOption(WearAction.CALL_ON_WATCH),
                WearActionOption(WearAction.MESSAGE_ON_WATCH),
                WearActionOption(WearAction.EMAIL_ON_WATCH),
            ),
            WearActionPolicy.actionsFor(contact, hasTelephony = true, hasSmsHandler = true, hasEmailHandler = true, phoneReachable = false),
        )
    }

    @Test
    fun `messenger platforms and video reach the phone, meet can stay on watch`() {
        val contact = WearContact(
            1L, "Ada", listOf("123"), listOf("a@x"),
            platforms = WearContactPlatforms(
                call = listOf("signal", "whatsapp", "sim"),
                message = listOf("whatsapp", "sim"),
                video = listOf("meet", "whatsapp"),
            ),
        )
        // Phone reachable, nothing local: every phone-parity action hands
        // off with its platform; system call/message are in the mix too.
        assertEquals(
            listOf(
                WearActionOption(WearAction.CALL_VIA_PHONE, "signal"),
                WearActionOption(WearAction.CALL_VIA_PHONE, "whatsapp"),
                WearActionOption(WearAction.CALL_VIA_PHONE, "sim"),
                WearActionOption(WearAction.MESSAGE_VIA_PHONE, "whatsapp"),
                WearActionOption(WearAction.MESSAGE_VIA_PHONE, "sim"),
                WearActionOption(WearAction.VIDEO_VIA_PHONE, "meet"),
                WearActionOption(WearAction.VIDEO_VIA_PHONE, "whatsapp"),
                WearActionOption(WearAction.EMAIL_VIA_PHONE),
            ),
            WearActionPolicy.actionsFor(contact, hasTelephony = false, hasSmsHandler = false, hasEmailHandler = false, phoneReachable = true),
        )
        // No phone: messenger/video-via-phone vanish (never dead taps);
        // only the local system call and a local Meet video remain.
        assertEquals(
            listOf(
                WearActionOption(WearAction.CALL_ON_WATCH, "sim"),
                WearActionOption(WearAction.VIDEO_ON_WATCH, "meet"),
            ),
            WearActionPolicy.actionsFor(
                contact, hasTelephony = true, hasSmsHandler = false,
                hasEmailHandler = false, phoneReachable = false, hasVideoHandler = true,
            ),
        )
        // A contact with no phone number offers no call/message/video at all.
        val emailOnly = WearContact(2L, "Bo", emails = listOf("b@x"))
        assertEquals(
            listOf(WearActionOption(WearAction.EMAIL_ON_WATCH)),
            WearActionPolicy.actionsFor(emailOnly, hasTelephony = true, hasSmsHandler = true, hasEmailHandler = true, phoneReachable = true),
        )
    }
}
