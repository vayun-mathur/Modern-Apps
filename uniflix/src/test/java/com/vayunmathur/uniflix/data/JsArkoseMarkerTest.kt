package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Outside sign-in, the raw `ARKOSE_CHALLENGE {json}` marker (which carries
 * the one-time blob) must be replaced by the named guidance text; login()
 * keeps the raw marker because the sign-in path parses and completes it.
 */
class JsArkoseMarkerTest {

    private val markerJson =
        """{"siteKey":"B0217B00-2CA4-41CC-925D-1EEB57BFFC2F","apiDomain":"https://a4gds3vfh.hbomax.com/v2","blob":"blob-secret-1234","language":"en-US"}"""
    private val marker = "ARKOSE_CHALLENGE $markerJson"

    private fun provider(source: String): JsStreamProvider =
        JsStreamProvider(
            manifest = JsPluginManifest.parse(
                "// @uniflix-plugin id=test.max name=\"Max\" version=1.0.0\n$source",
            ),
            displayName = "Max",
            configJson = """{"username":"u@example.com","password":"pw"}""",
            network = object : NetworkBridge {
                override suspend fun fetch(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                ): FetchResult = FetchResult(status = 200, bytes = "{}".toByteArray())
            },
        )

    private fun assertNamedTextOnly(message: String?) {
        assertEquals(ARKOSE_CHALLENGE_REQUIRED_MESSAGE, message)
        assertFalse(message.orEmpty().contains("blob-secret-1234"), message.orEmpty())
        assertFalse(message.orEmpty().contains("ARKOSE_CHALLENGE"), message.orEmpty())
        assertFalse(message.orEmpty().contains("siteKey"), message.orEmpty())
    }

    @Test fun resolve_markerBecomesNamedText() {
        val p = provider("""function resolve(a){ throw new Error('$marker'); }""")
        val error = assertFailsWith<IllegalStateException> {
            runBlocking { p.resolve(42, MediaType.MOVIE, 0, 0, null) }
        }
        assertNamedTextOnly(error.message)
    }

    @Test fun probe_thrownMarkerBecomesNamedText() {
        val p = provider("""function probe(c){ throw new Error('$marker'); }""")
        val error = assertFailsWith<IllegalStateException> {
            runBlocking { p.probe() }
        }
        assertNamedTextOnly(error.message)
    }

    @Test fun probe_reportedMarkerDetailBecomesNamedText() {
        val p = provider(
            """function probe(c){ return JSON.stringify({ok:false, stage:'login', detail:'$marker'}); }""",
        )
        val result = runBlocking { p.probe() }
        assertFalse(result.ok)
        assertNamedTextOnly(result.detail)
    }

    @Test fun login_keepsRawMarkerForSignInInterception() {
        val p = provider("""function login(c){ throw new Error('$marker'); }""")
        val error = assertFailsWith<IllegalStateException> {
            runBlocking { p.login() }
        }
        assertTrue(error.message.orEmpty().contains("ARKOSE_CHALLENGE"), error.message.orEmpty())
        assertTrue(error.message.orEmpty().contains("blob-secret-1234"), error.message.orEmpty())
    }

    @Test fun markerDetection_requiresParseableSiteKeyAndDomain() {
        assertTrue(isArkoseChallengeMarker(marker))
        assertTrue(isArkoseChallengeMarker("'Max' failed: $marker"))
        assertFalse(isArkoseChallengeMarker("ARKOSE_CHALLENGE not-json"))
        assertFalse(isArkoseChallengeMarker("""ARKOSE_CHALLENGE {"siteKey":"k"}"""))
        assertFalse(isArkoseChallengeMarker("HTTP 401 bad credentials"))
        assertFalse(isArkoseChallengeMarker(null))
    }
}
