package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import java.io.File
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The shipped Netflix plugin file, driven through the real JS engine with a stubbed network. */
class NetflixPluginTest {

    private fun pluginSource(): String {
        val candidates = listOf(File("plugins/netflix.js"), File("uniflix/plugins/netflix.js"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("netflix.js not found from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun manifest() = JsPluginManifest.parse(pluginSource())

    // CDM fixture: keyRequest/provisionRequest = bytes 01 02 03, duid = 04 05.
    private val widevineFixture =
        """{"keyRequest":"AQID","provisionRequest":"AQID","duid":"BAU=",""" +
            """"sessionId":"c2Vzc2lvbg==","securityLevel":"L3"}"""

    private val loginConfig =
        """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5",""" +
            """"deviceManufacturer":"Google","deviceModel":"Pixel 9 Pro XL"}"""

    private class RecordingBridge(
        private val handler: (body: String) -> FetchResult,
    ) : NetworkBridge {
        val bodies = mutableListOf<String>()

        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            val text = body?.toString(Charsets.UTF_8) ?: ""
            bodies += text
            return handler(text)
        }
    }

    private fun ok(json: String) = FetchResult(status = 200, bytes = json.toByteArray())

    private fun loginBridge() = RecordingBridge { body ->
        when {
            "WIDEVINE_APPID" in body -> ok(
                """{"header":{"keyresponsedata":{"mastertoken":{"tokendata":"dG9rZW4=",""" +
                    """"signature":"c2ln"},"scheme":"SYMMETRIC_WRAPPED"},"messageid":7}}""",
            )
            "EMAIL_PASSWORD" in body -> ok(
                """{"header":{"useridtoken":{"tokendata":"dXQ=","signature":"c2ln"}}}""",
            )
            else -> FetchResult(status = 404, bytes = ByteArray(0))
        }
    }

    @Test
    fun login_handshake_uses_widevine_appid_entity_auth_and_stores_tokens() { runBlocking {
        val bridge = loginBridge()
        val engine = JsPluginEngine(manifest(), bridge, widevineKeyRequest = { widevineFixture })
        val out = engine.login(loginConfig)
        assertTrue(out.contains("NFANDROID1-PRV-P-L3-GOOGLPIXEL=9=PRO=XL"), out)
        assertTrue(out.contains("dG9rZW4="), out)
        assertTrue(out.contains("dXQ="), out)
        assertEquals(2, bridge.bodies.size)
        val handshakeBody = bridge.bodies[0]
        assertTrue(handshakeBody.contains("\"scheme\":\"WIDEVINE_APPID\""), handshakeBody)
        assertTrue(handshakeBody.contains("\"handshake\":true"), handshakeBody)
        val userBody = bridge.bodies[1]
        assertTrue(userBody.contains("\"scheme\":\"EMAIL_PASSWORD\""), userBody)
        assertTrue(userBody.contains("\"email\":\"a@b.c\""), userBody)
        assertTrue(userBody.contains("\"tokendata\":\"dG9rZW4=\""), userBody)
    }
    }

    @Test
    fun login_apphmac_matches_decompiled_serialisation() { runBlocking {
        val bridge = loginBridge()
        val engine = JsPluginEngine(manifest(), bridge, widevineKeyRequest = { widevineFixture })
        engine.login(loginConfig)
        val body = bridge.bodies[0]
        val marker = "\"apphmac\":\""
        val start = body.indexOf(marker)
        assertTrue(start >= 0, body)
        val apphmacB64 = body.substring(start + marker.length).substringBefore('"')
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec("test-app-key".toByteArray(), "HmacSHA256"))
        // o/pNA.java: devtype || keyrequest(raw) || duid(raw) || appid ||
        // appkeyversion(decimal text); no separators, no devicetoken.
        val signed = "NFANDROID1-PRV-P-L3-GOOGLPIXEL=9=PRO=XL".toByteArray() +
            byteArrayOf(1, 2, 3) + byteArrayOf(4, 5) +
            "com.netflix.mediaclient".toByteArray() + "1".toByteArray()
        val expected = mac.doFinal(signed)
        val actual = Base64.getDecoder().decode(apphmacB64)
        assertTrue(expected.contentEquals(actual), "apphmac mismatch: $apphmacB64")
        assertTrue(body.contains("\"appkeyversion\":1"), body)
        assertTrue(body.contains("\"devtype\":\"NFANDROID1-PRV-P-L3-GOOGLPIXEL=9=PRO=XL\""), body)
    }
    }

    @Test
    fun login_without_app_key_names_the_missing_trace_value() { runBlocking {
        val bridge = loginBridge()
        val engine = JsPluginEngine(manifest(), bridge, widevineKeyRequest = { widevineFixture })
        val failure = assertFailsWith<IllegalStateException> {
            engine.login("""{"username":"a@b.c","password":"pw"}""")
        }
        assertTrue(failure.message!!.contains("app key is not configured"), failure.message)
        assertTrue(bridge.bodies.isEmpty())
    }
    }

    @Test
    fun login_handshake_rejection_surfaces_server_text_verbatim() { runBlocking {
        val bridge = RecordingBridge {
            FetchResult(status = 500, bytes = "MSL entity auth rejected: bad apphmac".toByteArray())
        }
        val engine = JsPluginEngine(manifest(), bridge, widevineKeyRequest = { widevineFixture })
        val failure = assertFailsWith<IllegalStateException> { engine.login(loginConfig) }
        assertTrue(
            failure.message!!.contains("MSL entity auth rejected: bad apphmac"),
            failure.message,
        )
    }
    }

    private fun manifestBridge(payload: String) = RecordingBridge { body ->
        if ("licensedManifest" in body) ok(payload)
        else FetchResult(status = 404, bytes = ByteArray(0))
    }

    @Test
    fun resolves_with_stored_master_token_to_stream() { runBlocking {
        val bridge = manifestBridge(
            """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}""",
        )
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = """{"masterToken":"{\"tokendata\":\"dG9rZW4=\"}","esn":"NFANDROID1-PRV-P-L3-ABC"}""",
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
        )
        val source = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", source.streamUrl)
        val body = bridge.bodies.single()
        assertTrue(body.contains("\"url\":\"/licensedManifest\""), body)
        assertTrue(body.contains("\"manifestVersion\":\"v2\""), body)
        assertTrue(body.contains("\"licenseType\":\"standard\""), body)
        assertTrue(body.contains("imsc1.1"), body)
    }
    }

    @Test
    fun resolves_licence_bytes_only_fails_with_session_binding_reason() { runBlocking {
        val bridge = manifestBridge(
            """{"result":[{"movieId":801001,"licenseResponseBase64":"AQIDBA=="}]}""",
        )
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = """{"masterToken":"{\"tokendata\":\"dG9rZW4=\"}","esn":"NFANDROID1-PRV-P-L3-ABC"}""",
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
        )
        val failure = assertFailsWith<IllegalStateException> {
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("licenseResponseBase64"), failure.message)
    }
    }
}
