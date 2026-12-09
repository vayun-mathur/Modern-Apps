package com.vayunmathur.uniflix.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Arkose challenge marker parsing and the never-persist token merge (site key persists). */
class ArkoseChallengeTest {

    @Test fun parse_validMarker() {
        val parsed = parseArkoseChallenge(
            """ARKOSE_CHALLENGE {"siteKey":"abc123","apiDomain":"https://a4gds3vfh.hbomax.com/v2"}""",
        )
        assertEquals(ParsedArkoseChallenge("abc123", "https://a4gds3vfh.hbomax.com/v2"), parsed)
    }

    @Test fun parse_validMarkerBehindHostWrapperPrefix() {
        // JsStreamProvider wraps plugin errors as "'Max' failed: <message>".
        val parsed = parseArkoseChallenge(
            """'Max' failed: ARKOSE_CHALLENGE {"siteKey":"k9","apiDomain":"https://h.example/v2"}""",
        )
        assertEquals(ParsedArkoseChallenge("k9", "https://h.example/v2"), parsed)
    }

    @Test fun parse_blobAndLanguage() {
        val parsed = parseArkoseChallenge(
            """ARKOSE_CHALLENGE {"siteKey":"k9","apiDomain":"https://h.example/v2","blob":"ab+cd/ef==","language":"en-GB"}""",
        )
        assertEquals("ab+cd/ef==", parsed?.blob)
        assertEquals("en-GB", parsed?.language)
    }

    @Test fun parse_legacyMarkerDefaultsBlobAndLanguage() {
        val parsed = parseArkoseChallenge(
            """ARKOSE_CHALLENGE {"siteKey":"k9","apiDomain":"https://h.example/v2"}""",
        )
        assertEquals("", parsed?.blob)
        assertEquals("en-US", parsed?.language)
    }

    @Test fun parse_absent() {
        assertNull(parseArkoseChallenge("Max sign-in failed: HTTP 401 bad credentials"))
        assertNull(parseArkoseChallenge(""))
        assertNull(parseArkoseChallenge(null))
    }

    @Test fun parse_malformedJson() {
        assertNull(parseArkoseChallenge("ARKOSE_CHALLENGE not-json"))
        assertNull(parseArkoseChallenge("ARKOSE_CHALLENGE {"))
        assertNull(parseArkoseChallenge("ARKOSE_CHALLENGE {}"))
        assertNull(parseArkoseChallenge("""ARKOSE_CHALLENGE {"siteKey":"k"}"""))
        assertNull(parseArkoseChallenge("""ARKOSE_CHALLENGE {"siteKey":" ","apiDomain":"https://h/v2"}"""))
        assertNull(parseArkoseChallenge("ARKOSE_CHALLENGE "))
    }

    @Test fun arkoseTokenOnly_strippedFromPersistedUpdates() {
        val stripped = withoutArkoseKeys(
            mapOf(
                "arkoseToken" to "one-shot-token",
                "ArkoseSiteKey" to "abc123",
                "accessToken" to "session-token",
                "username" to "viewer@example.com",
            ),
        )
        assertFalse(stripped.keys.any { it.equals("arkoseToken", ignoreCase = true) })
        // The site key is a public labs identifier, not a secret: it
        // persists like other provider config (case preserved).
        assertEquals("abc123", stripped["ArkoseSiteKey"])
        assertEquals("session-token", stripped["accessToken"])
        assertEquals("viewer@example.com", stripped["username"])
    }

    @Test fun tokenRidesTransientConfigButNeverPersistedConfig() {
        val stored = """{"username":"viewer@example.com","viewableId":"42"}"""
        // Transient provider config: credentials + the one-shot proof.
        val transientConfig = mergeConfigJson(
            mergeConfigJson(stored, mapOf("username" to "viewer@example.com", "password" to "pw")),
            mapOf("arkoseToken" to "one-shot-token", "arkoseSiteKey" to "abc123"),
        )
        assertEquals("one-shot-token", configString(transientConfig, "arkoseToken"))
        assertEquals("abc123", configString(transientConfig, "arkoseSiteKey"))

        // Persisted merge: credentials + the session login() returned, with
        // the one-shot token the plugin might echo stripped first; the
        // public site key the plugin returns persists.
        val persisted = mergeConfigJson(
            stored,
            mapOf("username" to "viewer@example.com", "password" to "pw") +
                withoutArkoseKeys(
                    mapOf(
                        "accessToken" to "session-token", "arkoseToken" to "one-shot-token",
                        "arkoseSiteKey" to "abc123",
                    ),
                ),
        )
        assertEquals("session-token", configString(persisted, "accessToken"))
        assertNull(configString(persisted, "arkoseToken"))
        assertEquals("abc123", configString(persisted, "arkoseSiteKey"))
        assertFalse(persisted.contains("one-shot-token"), persisted)
        assertTrue(isAddonSignedIn(persisted))
    }
}
