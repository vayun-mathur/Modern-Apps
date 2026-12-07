package com.vayunmathur.uniflix.platform

import com.vayunmathur.uniflix.data.AddonEntity
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Redaction and field proof for the Copy diagnostics export. */
class AddonDiagnosticsTest {

    private val timestamp = "2026-12-06T16:00:00Z"

    private val secretConfig = """{"username":"viewer@example.com","password":"hunter2secret",""" +
        """"cookie":"sess=abc123secret","accessToken":"tok-1234secret",""" +
        """"anonToken":"anon-77secret","viewableId":"80000001","appKey":"appkey-99secret"}"""

    private fun jsEntity(lastError: String?) = AddonEntity(
        dbId = 7,
        manifestUrl = "js:com.example.max",
        baseUrl = "",
        addonId = "stale-id",
        name = "Max",
        version = "0.0.1",
        kind = "js",
        jsSource = "// @uniflix-plugin id=com.example.max name=Max version=2.3.4\n" +
            "function resolve() { return null; }",
        configJson = secretConfig,
        lastError = lastError,
    )

    @Test fun diagnostics_redactsEverySecretAndContainsSafeFields() {
        val text = buildAddonDiagnostics(
            entity = jsEntity(
                "HTTP 401 token tok-1234secret rejected for viewer@example.com " +
                    "cookie sess=abc123secret password hunter2secret appkey-99secret",
            ),
            appVersion = "1.6.4",
            deviceModel = "Pixel 9",
            androidRelease = "16",
            androidSdk = 36,
            timestampIso = timestamp,
        )
        // Safe fields, with the plugin version re-read from the jsSource header.
        assertTrue(text.contains("Plugin ID: com.example.max"), text)
        assertTrue(text.contains("Plugin version: 2.3.4"), text)
        assertTrue(text.contains("Signed in: true"), text)
        assertTrue(text.contains("App version: 1.6.4"), text)
        assertTrue(text.contains("Pixel 9"), text)
        assertTrue(text.contains("Android 16, SDK 36"), text)
        assertTrue(text.contains(timestamp), text)
        assertTrue(text.contains("HTTP 401"), text)
        assertTrue(text.contains("•••"), text)
        // Nothing secret-bearing may appear: no credential, cookie, token,
        // config value, config key/value JSON, or catalog identifier.
        for (secret in listOf(
            "viewer@example.com", "hunter2secret", "sess=abc123secret", "tok-1234secret",
            "anon-77secret", "80000001", "appkey-99secret", "stale-id",
            "\"username\":", "\"cookie\":", "\"accessToken\":", "\"viewableId\":",
        )) {
            assertFalse(text.contains(secret), "leaked '$secret' in:\n$text")
        }
    }

    @Test fun diagnostics_signedOutAndNoError() {
        val text = buildAddonDiagnostics(
            entity = jsEntity(null).copy(
                configJson = """{"username":"viewer@example.com","password":"hunter2secret"}""",
            ),
            appVersion = "1.6.4",
            deviceModel = "Pixel 8",
            androidRelease = "15",
            androidSdk = 35,
            timestampIso = timestamp,
        )
        assertTrue(text.contains("Signed in: false"), text)
        assertTrue(text.contains("Last error: none"), text)
        assertFalse(text.contains("viewer@example.com"), text)
        assertFalse(text.contains("hunter2secret"), text)
    }

    @Test fun diagnostics_urlAddonUsesStoredIdentity() {
        val text = buildAddonDiagnostics(
            entity = AddonEntity(
                dbId = 3,
                manifestUrl = "https://example.com/manifest.json",
                baseUrl = "https://example.com",
                addonId = "com.example.http",
                name = "Example",
                version = "1.0.0",
                kind = "http",
                configJson = "{}",
                lastError = "Network unreachable",
            ),
            appVersion = "1.6.4",
            deviceModel = "Pixel 9",
            androidRelease = "16",
            androidSdk = 36,
            timestampIso = timestamp,
        )
        assertTrue(text.contains("Plugin ID: com.example.http"), text)
        assertTrue(text.contains("Plugin version: 1.0.0"), text)
        assertTrue(text.contains("Signed in: false"), text)
        assertTrue(text.contains("Last error: Network unreachable"), text)
        assertFalse(text.contains("example.com"), text)
    }
}
