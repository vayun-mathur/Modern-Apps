package com.vayunmathur.securemail.network

import com.vayunmathur.securemail.domain.pgp.PgpCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [FederatedSendRequest] wire shape, WS WKD/VKS RPC correlation/decoding, socket JSON config. */
@RunWith(RobolectricTestRunner::class)
class MailSocketExtraTest {
    @Test fun `federated send request serializes with nullable bodies`() {
        val json = Json { ignoreUnknownKeys = true }
        val req =
            FederatedSendRequest(
                from = "me@maemail.org",
                toExternal = listOf("ada@example.org", "bob@example.org"),
                armoredBodies = listOf("ARMORED", null),
                subject = "Federated",
            )
        val encoded = json.encodeToString(FederatedSendRequest.serializer(), req)
        assertTrue(encoded.contains("\"from\":\"me@maemail.org\""), encoded)
        assertTrue(encoded.contains("\"armoredBodies\":[\"ARMORED\",null]"), encoded)
        assertEquals(req, json.decodeFromString(FederatedSendRequest.serializer(), encoded))
        assertEquals(req.copy(subject = "Other"), req.copy(subject = "Other"))
        assertEquals("me@maemail.org", req.component1())
        assertEquals(listOf("ada@example.org", "bob@example.org"), req.component2())
    }

    @Test fun `wkd ws rpc correlates concurrent email and fingerprint lookups and normalizes key`() =
        runBlocking {
            MailSocket.stop()
            val alice = PgpCrypto.generateIdentity("Alice <alice@example.org>", "alice-pass")
            val bob = PgpCrypto.generateIdentity("Bob <bob@example.org>", "bob-pass")
            val sentFrames = mutableListOf<Pair<String, String>>()

            val aliceJob =
                async {
                    MailSocket.lookupWkd(
                        timeoutMs = 5_000L,
                        sendFrame = { id ->
                            sentFrames += id to wkdEmailFrame(id, "alice@example.org")
                        },
                    )
                }
            val bobJob =
                async {
                    MailSocket.lookupWkd(
                        timeoutMs = 5_000L,
                        sendFrame = { id ->
                            sentFrames += id to wkdFingerprintFrame(id, bob.fingerprintHex)
                        },
                    )
                }

            while (sentFrames.size < 2) {
                kotlinx.coroutines.yield()
            }
            val (aliceId, aliceFrame) = sentFrames.first { it.second.contains("\"email\":\"alice@example.org\"") }
            val (bobId, bobFrame) = sentFrames.first { it.second.contains("\"fingerprint\":\"${bob.fingerprintHex}\"") }
            assertTrue(aliceFrame.contains("\"op\":\"wkd\""), aliceFrame)
            assertTrue(!aliceFrame.contains("\"fingerprint\""), aliceFrame)
            assertTrue(bobFrame.contains("\"op\":\"wkd\""), bobFrame)
            assertTrue(!bobFrame.contains("\"email\""), bobFrame)

            // Deliver responses out of order to prove correlation by id.
            val bobB64 = Base64.getEncoder().encodeToString(bob.armoredPublic.toByteArray(Charsets.UTF_8))
            val aliceB64 = Base64.getEncoder().encodeToString(alice.armoredPublic.toByteArray(Charsets.UTF_8))
            MailSocket.dispatchText("""{"op":"wkd_result","id":"$bobId","found":true,"key_b64":"$bobB64"}""")
            MailSocket.dispatchText("""{"op":"wkd_result","id":"$aliceId","found":true,"key_b64":"$aliceB64"}""")

            val resolvedAlice = aliceJob.await()!!
            val resolvedBob = bobJob.await()!!
            assertEquals(alice.fingerprintHex, PgpCrypto.fingerprintHex(resolvedAlice))
            assertEquals(bob.fingerprintHex, PgpCrypto.fingerprintHex(resolvedBob))
            assertTrue(MailSocket.pendingWkd.isEmpty())
        }

    @Test fun `wkd ws rpc handles not found, timeout, send failure, cancellation, and invalid inputs`() =
        runBlocking {
            MailSocket.stop()
            assertNull(MailSocket.lookupWkdByEmail("not-an-address"))
            assertNull(MailSocket.lookupWkdByEmail("alice@example.org"))
            assertNull(MailSocket.lookupWkdByFingerprint("invalid"))
            assertNull(MailSocket.lookupWkdByFingerprint("0123456789abcdef0123456789abcdef01234567"))

            val notFound =
                MailSocket.lookupWkd(
                    timeoutMs = 5_000L,
                    sendFrame = { id ->
                        MailSocket.dispatchText("""{"op":"wkd_result","id":"$id","found":false}""")
                    },
                )
            assertNull(notFound)
            assertTrue(MailSocket.pendingWkd.isEmpty())

            val timedOut = MailSocket.lookupWkd(timeoutMs = 50L, sendFrame = {})
            assertNull(timedOut)
            assertTrue(MailSocket.pendingWkd.isEmpty())

            val sendFailed = MailSocket.lookupWkd(timeoutMs = 5_000L, sendFrame = { throw IOException("broken pipe") })
            assertNull(sendFailed)
            assertTrue(MailSocket.pendingWkd.isEmpty())

            var capturedId = ""
            val cancelled =
                launch {
                    assertFailsWith<CancellationException> {
                        MailSocket.lookupWkd(
                            timeoutMs = 5_000L,
                            sendFrame = { id -> capturedId = id },
                        )
                    }
                }
            while (capturedId.isEmpty()) {
                kotlinx.coroutines.yield()
            }
            cancelled.cancel()
            cancelled.join()
            assertTrue(MailSocket.pendingWkd.isEmpty())
        }

    @Test fun `socket json ignores unknown keys`() {
        val parsed =
            MailSocket.json.decodeFromString<FederatedSendRequest>(
                """{"from":"a@x.org","toExternal":[],"armoredBodies":[],"subject":"s","future":42}""",
            )
        assertEquals("a@x.org", parsed.from)
        assertEquals("s", parsed.subject)
    }
}
