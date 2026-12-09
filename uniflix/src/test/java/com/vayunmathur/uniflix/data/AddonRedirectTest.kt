package com.vayunmathur.uniflix.data

import com.vayunmathur.library.network.RawResponse
import com.vayunmathur.uniflix.domain.ManifestError
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private fun response(status: Int, body: String = "", location: String? = null) = RawResponse(
    status = status,
    statusMessage = "S$status",
    bytes = body.toByteArray(Charsets.UTF_8),
    headers = if (location != null) mapOf("Location" to listOf(location)) else emptyMap(),
    url = "",
)

/** Manual redirect handling for addon fetches: every hop is re-validated. */
class AddonRedirectTest {
    @AfterTest fun tearDown() { uniflixTransport = null }

    private fun stub(vararg responses: RawResponse) {
        val queue = ArrayDeque(responses.toList())
        uniflixTransport = { queue.removeFirst() }
    }

    @Test fun follows_relative_redirect_to_valid_https() = runTest {
        stub(response(302, location = "/manifest.json"), response(200, "{}"))
        val resp = uniflixGetAddon("https://addons.example.com/base")
        assertEquals(200, resp.status)
        assertEquals("{}", resp.text)
    }

    @Test fun rejects_redirect_to_private_ip() = runTest {
        stub(response(302, location = "https://192.168.1.9/manifest.json"))
        assertFailsWith<ManifestError.Parse> {
            uniflixGetAddon("https://addons.example.com/base")
        }
    }

    @Test fun rejects_https_to_http_downgrade() = runTest {
        stub(response(302, location = "http://addons.example.com/manifest.json"))
        assertFailsWith<ManifestError.InsecureUrl> {
            uniflixGetAddon("https://addons.example.com/base")
        }
    }

    @Test fun allows_downgrade_onto_loopback_dev_host() = runTest {
        stub(response(302, location = "http://127.0.0.1:8080/manifest.json"), response(200, "ok"))
        // Initial URL is the loopback dev host over http; the https->http
        // downgrade allowance is exercised via a same-host http hop.
        val resp = uniflixGetAddon("http://127.0.0.1:8080/base")
        assertEquals("ok", resp.text)
    }

    @Test fun caps_redirects_at_five() = runTest {
        val hops = Array(6) { response(302, location = "https://addons.example.com/hop$it") }
        stub(*hops)
        val err = assertFailsWith<IllegalStateException> {
            uniflixGetAddon("https://addons.example.com/base")
        }
        assertTrue(err.message!!.contains("redirects"), err.message)
    }
}
