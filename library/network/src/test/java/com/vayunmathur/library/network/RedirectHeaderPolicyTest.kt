package com.vayunmathur.library.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** E8: redirect credential policy + deterministic header collapse. */
class RedirectHeaderPolicyTest {

    private val headers = mapOf<String, Any>(
        "Authorization" to "Bearer secret",
        "Cookie" to "sess=1",
        "X-Custom" to "keep",
    )

    @Test
    fun same_origin_redirect_keeps_credentials() {
        val out = HttpUrlEngine.headersForRedirect(
            headers, "https://api.example:8443/a", "https://api.example:8443/b",
        )
        assertEquals(headers, out)
    }

    @Test
    fun port_change_is_cross_origin_and_strips_credentials() {
        val out = HttpUrlEngine.headersForRedirect(
            headers, "https://api.example/a", "https://api.example:8443/b",
        )
        assertFalse(out.keys.any { it.equals("Authorization", ignoreCase = true) })
        assertFalse(out.keys.any { it.equals("Cookie", ignoreCase = true) })
        assertEquals("keep", out["X-Custom"])
    }

    @Test
    fun host_change_strips_credentials_case_insensitively() {
        val out = HttpUrlEngine.headersForRedirect(
            mapOf("authorization" to "Bearer x", "Accept" to "application/json"),
            "https://a.example/", "https://b.example/",
        )
        assertTrue(out.keys.none { it.equals("authorization", ignoreCase = true) })
        assertEquals("application/json", out["Accept"])
    }

    @Test
    fun default_port_matches_explicit_default() {
        val out = HttpUrlEngine.headersForRedirect(
            headers, "https://api.example/a", "https://api.example:443/b",
        )
        assertEquals(headers, out)
    }

    @Test
    fun case_variant_names_collapse_under_first_seen() {
        val collapsed = HttpUrlEngine.collapsedHeaders(
            linkedMapOf<String, Any>(
                "Set-Cookie" to "a=1",
                "set-cookie" to "b=2",
                "Accept" to listOf("text/html", "application/json"),
            ),
        )
        assertEquals(
            listOf(
                "Set-Cookie" to "a=1",
                "Set-Cookie" to "b=2",
                "Accept" to "text/html",
                "Accept" to "application/json",
            ),
            collapsed,
        )
    }
}
