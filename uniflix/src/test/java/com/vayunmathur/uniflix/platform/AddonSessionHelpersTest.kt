package com.vayunmathur.uniflix.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pure-helper tests: signed-in detection, sign-out key removal, plugin error text. */
class AddonSessionHelpersTest {

    @Test fun signedIn_detectsEachMaintainedPluginsSessionKeys() {
        assertTrue(isAddonSignedIn("""{"username":"u","cookie":"sess=1"}""")) // Paramount+
        assertTrue(isAddonSignedIn("""{"accessToken":"a","refreshToken":"r"}""")) // Max / Disney+
        assertTrue(isAddonSignedIn("""{"masterToken":"m","userIdToken":"t"}""")) // Netflix
    }

    @Test fun signedIn_falseForPreLoginKeysSavedByFailedOrCancelledAttempts() {
        // Netflix device identity without a master token is not a session.
        assertFalse(isAddonSignedIn("""{"esn":"E1"}"""))
        // Max labs/bootstrap state saved before login completes (the state
        // a cancelled Arkose check leaves behind).
        assertFalse(isAddonSignedIn("""{"keyId":"kid","hmacKey":"a2V5","anonToken":"anon","deviceId":"d1","homeMarket":"amer","fingerprintId":"f1","applicationSessionId":"s1","profileId":"p1"}"""))
        // Disney+ device-grant state saved before the credential exchange.
        assertFalse(isAddonSignedIn("""{"deviceAssertion":"da","apiKey":"k","expiresAt":"999","profileId":"p1"}"""))
    }

    @Test fun signedIn_falseForCredentialsAndUserOptionsOnly() {
        assertFalse(isAddonSignedIn("""{"username":"u","password":"p"}"""))
        assertFalse(isAddonSignedIn("""{"viewableId":"123","appKey":"k"}"""))
        assertFalse(isAddonSignedIn("""{"cookie":""}"""))
        assertFalse(isAddonSignedIn("{}"))
        assertFalse(isAddonSignedIn("not json"))
    }

    @Test fun signOut_removesSessionKeysButKeepsCredentialsAndOptions() {
        val out = removeConfigKeys(
            """{"username":"u","password":"p","viewableId":"42","accessToken":"a","cookie":"c",""" +
                """"anonToken":"anon-1","sessionState":"st","fingerprintId":"fp",""" +
                """"homeMarket":"GB","tenant":"tn","deviceId":"dev-1","region":"EU"}""",
            ADDON_SIGNOUT_KEYS,
        )
        assertEquals("u", configString(out, "username"))
        assertEquals("p", configString(out, "password"))
        assertEquals("42", configString(out, "viewableId"))
        assertEquals(null, configString(out, "accessToken"))
        assertEquals(null, configString(out, "cookie"))
        // The sign-out superset covers the extra keys plugins actually save.
        assertEquals(null, configString(out, "anonToken"))
        assertEquals(null, configString(out, "deviceId"))
        assertEquals(null, configString(out, "region"))
        assertEquals(null, configString(out, "tenant"))
        assertFalse(isAddonSignedIn(out))
    }

    // Fixed "now" for expiry tests: 2023-11-14T22:13:20Z in epoch-ms.
    private val nowMs = 1_700_000_000_000L

    private fun jwtWithExp(expSeconds: Long): String {
        fun b64(text: String): String = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(text.toByteArray())
        return "${b64("""{"alg":"none"}""")}.${b64("""{"exp":$expSeconds}""")}.sig"
    }

    private fun netflixMasterWithExpiration(expirationSeconds: Long): String {
        val tokendata = java.util.Base64.getEncoder().encodeToString(
            """{"renewalwindow":1,"expiration":$expirationSeconds,"sequencenumber":1}"""
                .toByteArray(),
        )
        return """{"tokendata":"$tokendata","signature":"c2ln"}"""
    }

    @Test fun signedIn_expiredDisneyPairIsFalse_futurePairIsTrue() {
        val past = nowMs - 60_000
        val future = nowMs + 60_000
        assertFalse(
            isAddonSignedIn(
                """{"accessToken":"a","refreshToken":"r","expiresAt":"$past"}""",
                nowMs = nowMs,
            ),
        )
        assertTrue(
            isAddonSignedIn(
                """{"accessToken":"a","refreshToken":"r","expiresAt":"$future"}""",
                nowMs = nowMs,
            ),
        )
    }

    @Test fun signedIn_expiredNetflixMasterTokenIsFalse() {
        assertFalse(
            isAddonSignedIn(
                """{"masterToken":"${netflixMasterWithExpiration(1).replace("\"", "\\\"")}","userIdToken":"t","esn":"E1"}""",
                nowMs = nowMs,
            ),
        )
        assertTrue(
            isAddonSignedIn(
                """{"masterToken":"${netflixMasterWithExpiration(9_999_999_999).replace("\"", "\\\"")}","userIdToken":"t"}""",
                nowMs = nowMs,
            ),
        )
    }

    @Test fun signedIn_maxExpiredJwtWithRefreshStillCounts() {
        val expiredJwt = jwtWithExp(1)
        assertTrue(
            isAddonSignedIn(
                """{"accessToken":"$expiredJwt","refreshToken":"r"}""",
                nowMs = nowMs,
            ),
        )
        assertFalse(
            isAddonSignedIn("""{"accessToken":"$expiredJwt"}""", nowMs = nowMs),
        )
        assertTrue(
            isAddonSignedIn(
                """{"accessToken":"${jwtWithExp(9_999_999_999)}"}""",
                nowMs = nowMs,
            ),
        )
    }

    @Test fun signedIn_unparseableExpiryCountsByPresence() {
        assertTrue(
            isAddonSignedIn(
                """{"accessToken":"a","refreshToken":"r","expiresAt":"not-a-date"}""",
                nowMs = nowMs,
            ),
        )
        assertTrue(
            isAddonSignedIn(
                """{"accessToken":"opaque-token"}""",
                nowMs = nowMs,
            ),
        )
        assertEquals(nowMs, epochMs("1700000000")?.let { it } ?: -1)
        assertEquals(null, epochMs("garbage"))
    }

    @Test fun pluginErrorText_keepsServerTextVerbatimAndRedactsSecrets() {
        val error = IllegalStateException("'Max' failed: HTTP 401 Invalid username or password (secret=hunter2)")
        val text = pluginErrorText(error, "hunter2")
        assertTrue(text.contains("Invalid username or password"), text)
        assertFalse(text.contains("hunter2"), text)
    }

    @Test fun configSecretValues_collectsSessionSecretsButNotPlainOptions() {
        val secrets = configSecretValues(
            """{"username":"viewer@example.com","password":"hunter2","cookie":"sess=abc123",""" +
                """"accessToken":"tok-1234","deviceAssertion":"assert-99","anonToken":"anon-77",""" +
                """"viewableId":"42","region":"EU"}""",
        )
        assertTrue("hunter2" in secrets, secrets.toString())
        assertTrue("sess=abc123" in secrets, secrets.toString())
        assertTrue("tok-1234" in secrets, secrets.toString())
        assertTrue("assert-99" in secrets, secrets.toString())
        assertTrue("anon-77" in secrets, secrets.toString())
        assertFalse("42" in secrets, secrets.toString())
        assertFalse("EU" in secrets, secrets.toString())
        assertFalse("viewer@example.com" in secrets, secrets.toString())
    }

    @Test fun pluginErrorText_redactsQuotedSessionTokenFromServerReply() {
        val config = """{"cookie":"sess=abc123","accessToken":"tok-1234"}"""
        val error = IllegalStateException("'Max' failed: HTTP 401 token tok-1234 rejected, cookie sess=abc123 stale")
        val text = pluginErrorText(error, *configSecretValues(config).toTypedArray())
        assertFalse(text.contains("tok-1234"), text)
        assertFalse(text.contains("sess=abc123"), text)
        assertTrue(text.contains("HTTP 401"), text)
    }

    @Test fun pluginErrorText_capsLongServerBodiesAndHandlesBlank() {
        val long = pluginErrorText(IllegalStateException("x".repeat(500)))
        assertEquals(278, long.length)
        assertTrue(pluginErrorText(null).isNotBlank())
    }

    @Test fun signOut_removesStoredArkoseTokenButKeepsSiteKey() {
        val out = removeConfigKeys(
            """{"username":"u","password":"p","arkoseToken":"one-shot","arkoseSiteKey":"site-1",""" +
                """"accessToken":"a"}""",
            ADDON_SIGNOUT_KEYS,
        )
        assertEquals(null, configString(out, "arkoseToken"))
        assertEquals(null, configString(out, "accessToken"))
        // The site key is a public identifier, not a secret: kept like options.
        assertEquals("site-1", configString(out, "arkoseSiteKey"))
        assertEquals("u", configString(out, "username"))
    }
}
