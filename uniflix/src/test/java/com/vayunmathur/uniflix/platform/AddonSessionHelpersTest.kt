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
            """{"username":"u","password":"p","viewableId":"42","accessToken":"a","cookie":"c"}""",
            ADDON_SESSION_KEYS,
        )
        assertEquals("u", configString(out, "username"))
        assertEquals("p", configString(out, "password"))
        assertEquals("42", configString(out, "viewableId"))
        assertEquals(null, configString(out, "accessToken"))
        assertEquals(null, configString(out, "cookie"))
        assertFalse(isAddonSignedIn(out))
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
}
