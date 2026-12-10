package com.vayunmathur.everysync.core

import com.vayunmathur.everysync.core.crypto.BundleFraming
import com.vayunmathur.everysync.core.data.RemoteContact
import com.vayunmathur.everysync.core.data.RemoteEvent
import com.vayunmathur.everysync.core.data.RemoteNote
import com.vayunmathur.everysync.core.format.ICalendar
import com.vayunmathur.everysync.core.format.VCard
import com.vayunmathur.everysync.core.network.FakePqcCrypto
import com.vayunmathur.everysync.core.network.RelayHttpClient
import com.vayunmathur.everysync.core.network.RelayHttpResponse
import com.vayunmathur.everysync.core.network.SharedRelayTransport
import com.vayunmathur.everysync.core.network.pullInbox
import com.vayunmathur.everysync.core.network.sendJoinRequest
import com.vayunmathur.everysync.core.passwords.Cbor
import com.vayunmathur.everysync.core.platform.MemorySecureStore
import com.vayunmathur.everysync.core.sync.RelayMerge
import com.vayunmathur.everysync.core.sync.adapters.NoteKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreBugRegressionTest {

    @Test
    fun bundleFramingRejectsNegativeAndOverflowingLengths() {
        // Negative 32-bit length (0xFFFFFFFF = -1)
        assertNull(BundleFraming.unprefix(byteArrayOf(-1, -1, -1, -1, 1, 2)))
        // Overflowing 32-bit length (0x7FFFFFFE -> 4 + len overflows negative)
        assertNull(BundleFraming.unprefix(byteArrayOf(0x7F, -1, -1, -2, 1, 2, 3, 4)))
        // Valid round-trip still works
        val packed = BundleFraming.prefix(byteArrayOf(1, 2), byteArrayOf(3, 4, 5))
        val (a, b) = BundleFraming.unprefix(packed)!!
        assertEquals(listOf<Byte>(1, 2), a.toList())
        assertEquals(listOf<Byte>(3, 4, 5), b.toList())
    }

    @Test
    fun relayMergeFoldsDuplicateIdsByLwwWithoutDuplicating() {
        // Out-of-order append: newer edit (ts=200) followed by older edit (ts=100) for same uid.
        val newer = RemoteNote(uid = "n1", title = "Newer", content = "v2", updatedAt = 200L)
        val older = RemoteNote(uid = "n1", title = "Older", content = "v1", updatedAt = 100L)
        val plan = RelayMerge.merge(
            kind = NoteKind,
            localEntities = emptyList(),
            remoteEntities = listOf(newer, older),
            baseline = emptyMap(),
            now = 300L,
        )
        // Must produce exactly ONE note (the LWW winner), not duplicate the older envelope under a new id.
        assertEquals(1, plan.localUpserts.size)
        assertEquals("n1", plan.localUpserts.single().uid)
        assertEquals("Newer", plan.localUpserts.single().title)
        assertTrue(plan.remoteOut.isEmpty())
    }

    @Test
    fun relayMergeDoesNotReadoptAlreadyIdentifiedBlankEnvelope() {
        val blank = RemoteNote(uid = "", title = "Legacy", content = "body", updatedAt = 100L)
        val identified = blank.copy(uid = "n-adopted")
        val plan = RelayMerge.merge(
            kind = NoteKind,
            localEntities = listOf(identified),
            remoteEntities = listOf(blank, identified),
            baseline = emptyMap(),
            now = 200L,
        )
        assertTrue(plan.localUpserts.isEmpty())
        assertTrue(plan.remoteOut.isEmpty())
    }

    @Test
    fun cborEncodes64BitIntegersAndLongMinValue() {
        // Epoch millis > 0xFFFF_FFFFL must use uint64 tag (0x1B = 27) + 8 bytes.
        val ts = 1_796_873_218_000L
        val encoded = Cbor.encode(ts)
        assertEquals(9, encoded.size)
        assertEquals(27.toByte(), encoded[0])
        val decoded = (1..8).fold(0L) { acc, idx -> (acc shl 8) or (encoded[idx].toLong() and 0xFFL) }
        assertEquals(ts, decoded)

        // Long.MIN_VALUE -> negative int major type 1, arg = -1 - Long.MIN_VALUE = Long.MAX_VALUE
        val minEncoded = Cbor.encode(Long.MIN_VALUE)
        assertEquals(9, minEncoded.size)
        assertEquals(((1 shl 5) or 27).toByte(), minEncoded[0])
        val minArg = (1..8).fold(0L) { acc, idx -> (acc shl 8) or (minEncoded[idx].toLong() and 0xFFL) }
        assertEquals(Long.MAX_VALUE, minArg)
    }

    @Test
    fun icalendarAndVCardSinglePassUnescapeAndRfcUnfold() {
        val event = RemoteEvent(
            uid = "e1",
            calendarId = "cal",
            summary = "a\\nb\\;c\\,d\\\\e",
            startMillis = 1_700_000_000_000L,
            endMillis = 1_700_003_600_000L,
        )
        val parsedEvent = ICalendar.parse(ICalendar.serialize(event), "cal").single()
        assertEquals("a\\nb\\;c\\,d\\\\e", parsedEvent.summary)

        // RFC 5545 §3.1: fold removes only the single leading space, preserving a word-boundary space.
        val foldedIcs = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:e2\r\nSUMMARY:Hello\r\n  world\r\n" +
            "DTSTART:20240102T030405Z\r\nDTEND:20240102T040405Z\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        assertEquals("Hello world", ICalendar.parse(foldedIcs, "cal").single().summary)

        val contact = RemoteContact(uid = "c1", displayName = "Ada", note = "a\\nb")
        assertEquals("a\\nb", VCard.parse(VCard.serialize(contact)).note)

        val foldedVcf = "BEGIN:VCARD\r\nUID:c2\r\nFN:Ada\r\n  Lovelace\r\nEND:VCARD\r\n"
        assertEquals("Ada Lovelace", VCard.parse(foldedVcf).displayName)
    }

    @Test
    fun sendJoinRequestEmitsKindDiscriminatorAndRoundTripsPullInbox() = runBlocking {
        val channels = mutableMapOf<String, MutableList<String>>()
        val keys = mutableMapOf<String, String>()
        val json = Json { ignoreUnknownKeys = true }
        val http = object : RelayHttpClient {
            override suspend fun post(url: String, jsonBody: String): RelayHttpResponse {
                val obj = json.parseToJsonElement(jsonBody).jsonObject
                return when {
                    url.endsWith("/register") -> {
                        keys[obj["id"]!!.jsonPrimitive.content] = obj["key"]!!.jsonPrimitive.content
                        RelayHttpResponse(200, "{}")
                    }
                    url.endsWith("/getkey") -> {
                        val k = keys[obj["id"]!!.jsonPrimitive.content] ?: return RelayHttpResponse(404, "")
                        RelayHttpResponse(200, k)
                    }
                    url.endsWith("/append") -> {
                        val ch = obj["channel"]!!.jsonPrimitive.content
                        val list = channels.getOrPut(ch) { mutableListOf() }
                        obj["actions"]!!.jsonArray.forEach { list += it.jsonPrimitive.content }
                        RelayHttpResponse(200, """{"seq":${list.size}}""")
                    }
                    url.endsWith("/pull") -> {
                        val ch = obj["channel"]!!.jsonPrimitive.content
                        val since = obj["since"]!!.jsonPrimitive.content.toInt()
                        val list = channels[ch].orEmpty()
                        val slice = if (since >= list.size) emptyList() else list.drop(since)
                        val body = """{"actions":[${slice.joinToString(",") { "\"$it\"" }}],"seq":${list.size}}"""
                        RelayHttpResponse(200, body)
                    }
                    else -> RelayHttpResponse(404, "")
                }
            }

            override fun subscribe(wsUrl: String, channel: String): Flow<String> = emptyFlow()
        }
        val transport = object : SharedRelayTransport(MemorySecureStore(), FakePqcCrypto()) {
            override fun client(): RelayHttpClient = http
        }
        assertTrue(transport.init())
        assertTrue(transport.sendJoinRequest(transport.deviceId, "v1", "notes", "req-dev", "Alice"))
        val inbox = transport.pullInbox(0)
        assertEquals(1, inbox.requests.size)
        assertEquals("v1", inbox.requests.single().vaultId)
        assertEquals("req-dev", inbox.requests.single().requesterId)
        assertTrue(inbox.invites.isEmpty())
    }
}
