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
        assertTrue(isAddonSignedIn("""{"esn":"E1"}"""))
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

    @Test fun pluginErrorText_capsLongServerBodiesAndHandlesBlank() {
        val long = pluginErrorText(IllegalStateException("x".repeat(500)))
        assertEquals(278, long.length)
        assertTrue(pluginErrorText(null).isNotBlank())
    }
}
