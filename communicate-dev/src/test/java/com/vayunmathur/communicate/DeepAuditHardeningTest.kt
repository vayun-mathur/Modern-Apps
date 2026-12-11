package com.vayunmathur.communicate

import com.vayunmathur.communicate.data.rcs.RcsGbaAuth
import com.vayunmathur.communicate.data.rcs.RcsMsrpFraming
import com.vayunmathur.communicate.data.rcs.RcsTypingThrottle
import com.vayunmathur.communicate.data.whatsapp.WhatsAppProtocol
import com.vayunmathur.communicate.data.whatsapp.backup.Crypt15Decryptor
import com.vayunmathur.communicate.data.whatsapp.decodeNode
import com.vayunmathur.communicate.data.whatsapp.encodeNode
import com.vayunmathur.communicate.data.whatsapp.padMessage
import com.vayunmathur.communicate.data.whatsapp.parseMessageSuspending
import com.vayunmathur.communicate.data.whatsapp.proto.WhatsAppE2EProto
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Unit tests covering concurrency, null-safety, error-handling, and untrusted wire-decoding
 * hardening in `:communicate-dev`.
 */
class DeepAuditHardeningTest {
    @Test
    fun binaryXmlDecoder_rejectsExcessiveNestingDepthInsteadOfStackOverflow() {
        var node = WhatsAppProtocol.Node(tag = "leaf", data = byteArrayOf(1, 2, 3))
        repeat(80) {
            node = WhatsAppProtocol.Node(tag = "n", content = listOf(node))
        }
        val encoded = WhatsAppProtocol.encodeNode(node)
        val err = runCatching { WhatsAppProtocol.decodeNode(encoded) }.exceptionOrNull()
        assertTrue(
            "expected IllegalStateException for excessive depth, got $err",
            err is IllegalStateException && err.message?.contains("depth") == true,
        )
    }

    @Test
    fun binaryXmlDecoder_decodesReasonableNestingDepth() {
        var node = WhatsAppProtocol.Node(tag = "leaf", data = "ok".toByteArray(Charsets.UTF_8))
        repeat(8) {
            node = WhatsAppProtocol.Node(tag = "n", content = listOf(node))
        }
        val decoded = WhatsAppProtocol.decodeNode(WhatsAppProtocol.encodeNode(node))
        assertEquals("n", decoded.tag)
    }

    @Test
    fun crypt15Decryptor_rejectsDeeplyNestedMalformedHeaderWithoutStackOverflow() {
        // Build 50 levels of nested wire-type-2 protobuf wrappers with no 16-byte IV.
        var payload = byteArrayOf(0x08, 0x01) // field 1 varint = 1
        repeat(50) {
            val out = ByteArrayOutputStream()
            out.write(0x0A) // field 1, wire type 2
            writeVarint(out, payload.size)
            out.write(payload)
            payload = out.toByteArray()
        }
        val fileBytes =
            ByteArrayOutputStream()
                .apply {
                    writeVarint(this, payload.size)
                    write(payload)
                }.toByteArray()
        val key = ByteArray(32) { 0x42 }
        val tmpDir = File(System.getProperty("java.io.tmpdir") ?: "/tmp")
        val err = runCatching { Crypt15Decryptor.decryptToFile(fileBytes, key, tmpDir) }.exceptionOrNull()
        assertTrue("expected DecryptException, got $err", err is Crypt15Decryptor.DecryptException)
    }

    @Test
    fun parseMessageSuspending_decryptsAndParsesPollMessageSafely() =
        runBlocking {
            val opt1 =
                WhatsAppE2EProto.PollCreationMessage.Option
                    .newBuilder()
                    .setOptionName("Tacos")
            val opt2 =
                WhatsAppE2EProto.PollCreationMessage.Option
                    .newBuilder()
                    .setOptionName("Ramen")
            val poll =
                WhatsAppE2EProto.PollCreationMessage
                    .newBuilder()
                    .setName("Lunch?")
                    .addOptions(opt1)
                    .addOptions(opt2)
                    .build()
            val proto =
                WhatsAppE2EProto.Message
                    .newBuilder()
                    .setPollCreationMessage(poll)
                    .build()
            val padded = WhatsAppProtocol.padMessage(proto.toByteArray())
            val stanza =
                WhatsAppProtocol.Node(
                    tag = "message",
                    attrs = mapOf("id" to "m1", "from" to "15550001@s.whatsapp.net", "t" to "1700000000"),
                    content =
                        listOf(
                            WhatsAppProtocol.Node(
                                tag = "enc",
                                attrs = mapOf("type" to "msg"),
                                data = byteArrayOf(9, 9),
                            ),
                        ),
                )
            val parsed = WhatsAppProtocol.parseMessageSuspending(stanza) { _, _, _ -> padded }
            assertNotNull(parsed)
            assertTrue(parsed!!.body.contains("Lunch?"))
            assertTrue(parsed.body.contains("Tacos"))
            assertTrue(parsed.body.contains("Ramen"))
        }

    @Test
    fun parseMessageSuspending_handlesNullDecryptGracefully() =
        runBlocking {
            val stanza =
                WhatsAppProtocol.Node(
                    tag = "message",
                    attrs = mapOf("id" to "m2", "from" to "15550001@s.whatsapp.net", "t" to "1700000000"),
                    content =
                        listOf(
                            WhatsAppProtocol.Node(
                                tag = "enc",
                                attrs = mapOf("type" to "pkmsg"),
                                data = byteArrayOf(1),
                            ),
                        ),
                )
            val parsed = WhatsAppProtocol.parseMessageSuspending(stanza) { _, _, _ -> null }
            assertNotNull(parsed)
            assertEquals("", parsed!!.body)
        }

    @Test
    fun rcsTypingThrottle_coalescesAndClearsWithoutLeaking() =
        runBlocking {
            val peer = "+15550001234"
            RcsTypingThrottle.onDraftChanged(peer, "h")
            RcsTypingThrottle.onDraftChanged(peer, "he")
            RcsTypingThrottle.onDraftChanged(peer, "hel")
            RcsTypingThrottle.clear(peer)
            // Clearing again is idempotent.
            RcsTypingThrottle.clear(peer)
        }

    @Test
    fun rcsGbaAuthAndMsrpFraming_handleMalformedInputSafely() {
        assertEquals("", RcsGbaAuth.digestAuthorizationHeader("Basic abc", "GET", "/", "u"))
        val auth =
            RcsGbaAuth.digestAuthorizationHeader(
                challenge = "Digest realm=\"ims.example\", nonce=\"deadbeef\"",
                method = "MESSAGE",
                uri = "sip:peer@ims.example",
                username = "user",
                password = "secret",
                cnonce = "0123456789abcdef",
            )
        assertTrue(auth.startsWith("Digest username=\"user\""))
        assertNull(RcsMsrpFraming.parseResponseStart("GARBAGE"))
        assertNull(RcsMsrpFraming.parseResponseStart("MSRP tx1 SEND"))
        assertNull(RcsMsrpFraming.parseStatus("bad"))
    }

    private fun writeVarint(
        out: ByteArrayOutputStream,
        value: Int,
    ) {
        var v = value
        while (v >= 0x80) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v)
    }
}
