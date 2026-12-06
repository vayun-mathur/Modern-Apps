package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.platform.pluginErrorText
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * End-to-end sign-in failure text path (task area 2): a real plugin's
 * `login()` throws the server-shaped error, and the exact helper
 * `AddonsViewModel.signInAddon` / `testJsPlugin` pass that throwable
 * through — [pluginErrorText] with the typed credentials as secrets —
 * produces the text stored in `AddonEntity.lastError`. Password must
 * never survive into that output, and the output is capped at 280 chars.
 */
class PluginSignInFailureE2ETest {

    private fun pluginFile(name: String): String {
        val candidates = listOf(File("plugins/$name"), File("uniflix/plugins/$name"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$name not found from ${File(".").absolutePath}")
        return file.readText()
    }

    private val password = "hunter2-secret"

    /** Max Bolt-shaped failure: server detail echoes the attempted password. */
    private fun failingMaxProvider(detail: String) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginFile("max.js")),
        displayName = "Max",
        configJson = """{"username":"viewer@example.com","password":"$password"}""",
        network = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                    "session-context/headwaiter" in url ->
                        """{"routing":{"homeMarket":"amer","tenant":"beam"}}"""
                    "/login" in url ->
                        return FetchResult(
                            status = 401,
                            bytes = """{"errors":[{"code":"invalidCredentials","detail":"$detail","status":"401"}]}"""
                                .toByteArray(),
                        )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        },
        titleFor = { _, _ -> "Space Show" to 2024 },
    )

    @Test
    fun loginFailure_serverTextSurvives_passwordNeverReachesLastErrorText() {
        runBlocking {
            val failure = assertFailsWith<IllegalStateException> {
                failingMaxProvider("Invalid password $password for viewer@example.com").login()
            }
            // Exactly the AddonsViewModel.signInAddon failure mapping.
            val lastError = pluginErrorText(failure, "viewer@example.com", password)
            assertTrue(lastError.contains("Invalid password"), lastError)
            assertFalse(lastError.contains(password), lastError)
            assertFalse(lastError.contains("hunter2"), lastError)
            assertTrue(lastError.contains("•••"), lastError)
        }
    }

    @Test
    fun loginFailure_longServerBody_isCappedAt280ForLastError() {
        runBlocking {
            val longDetail = "Sign-in rejected: " + "x".repeat(600) + " $password"
            val failure = assertFailsWith<IllegalStateException> {
                failingMaxProvider(longDetail).login()
            }
            val lastError = pluginErrorText(failure, "viewer@example.com", password)
            assertEquals(278, lastError.length)
            assertTrue(lastError.endsWith("…"), lastError)
            assertFalse(lastError.contains(password), lastError)
        }
    }

    @Test
    fun paramountLoginFailure_serverErrorCodeSurvivesVerbatim() {
        runBlocking {
            val provider = JsStreamProvider(
                manifest = JsPluginManifest.parse(pluginFile("paramountplus.js")),
                displayName = "Paramount+",
                configJson = """{"username":"viewer@example.com","password":"$password"}""",
                network = object : NetworkBridge {
                    override suspend fun fetch(
                        url: String,
                        method: String,
                        headers: Map<String, String>,
                        body: ByteArray?,
                    ): FetchResult = when {
                        "auth/login.json" in url -> FetchResult(
                            status = 200,
                            bytes = """{"success":false,"errorCode":"INVALID_CREDENTIALS","maxLoginAttempts":false}"""
                                .toByteArray(),
                        )
                        else -> FetchResult(status = 404, bytes = ByteArray(0))
                    }
                },
                titleFor = { _, _ -> "Space Show" to 2024 },
            )
            val failure = assertFailsWith<IllegalStateException> { provider.login() }
            val lastError = pluginErrorText(failure, "viewer@example.com", password)
            assertTrue(lastError.contains("INVALID_CREDENTIALS"), lastError)
            assertFalse(lastError.contains(password), lastError)
        }
    }
}
