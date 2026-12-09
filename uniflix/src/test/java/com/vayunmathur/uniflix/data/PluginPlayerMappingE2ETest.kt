package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.domain.VideoSource
import com.vayunmathur.uniflix.ui.drmConfiguration
import com.vayunmathur.uniflix.ui.licenseRequestHeaders
import com.vayunmathur.uniflix.ui.streamMimeType
import java.io.File
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Player mapping end-to-end (task area 3): each maintained plugin's
 * representative `resolve()` output crosses `JsResolveResult ->
 * VideoSource` (inside [JsStreamProvider]) and then the player mapping
 * in WatchPlaybackMapping — MIME pinning, Widevine [drmConfiguration],
 * and licence header merging (stream headers under licence headers,
 * licence wins). Licence-factory sharing itself is structural in
 * `rememberWatchPlayerState` (one DefaultHttpDataSource.Factory feeds
 * both the media source and the DRM session manager); here we assert
 * both header maps a shared factory would carry derive from the one
 * [VideoSource].
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class PluginPlayerMappingE2ETest {

    private fun pluginFile(name: String): String {
        val candidates = listOf(File("plugins/$name"), File("uniflix/plugins/$name"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$name not found from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun assertPlayerMapping(
        source: VideoSource,
        expectedMime: String?,
        expectedLicenseUrl: String?,
    ) {
        assertEquals(expectedMime, streamMimeType(source.streamUrl))
        val config = drmConfiguration(source.drm, source.headers)
        if (expectedLicenseUrl == null) {
            assertNull(source.drm)
            assertNull(config)
            assertEquals(emptyMap(), licenseRequestHeaders(source.drm, source.headers))
        } else {
            assertNotNull(config)
            assertEquals(expectedLicenseUrl, config.licenseUri.toString())
            val merged = licenseRequestHeaders(source.drm, source.headers)
            // Licence headers win over media headers on a name clash.
            for ((k, v) in source.drm!!.headers) {
                val hit = merged.entries.firstOrNull { it.key.equals(k, ignoreCase = true) }
                assertEquals(v, hit?.value)
            }
        }
    }

    @Test
    fun paramount_output_maps_to_dash_widevine_with_cookie_and_bearer() {
        runBlocking {
            val bridge = object : NetworkBridge {
                override suspend fun fetch(
                    url: String, method: String, headers: Map<String, String>, body: ByteArray?,
                ): FetchResult {
                    val payload = when {
                        "contentsearch/search.json" in url ->
                            """{"terms":[{"term_type":"movie","movie_content_id":"mv-1","title":"Space Movie"}]}"""
                        "irdeto-control/session-token.json" in url ->
                            """{"success":true,"streamingUrl":"https://cdn.example/space.mpd","url":"https://lic.example/wv","ls_session":"tok-123"}"""
                        else -> return FetchResult(status = 404, bytes = ByteArray(0))
                    }
                    return FetchResult(status = 200, bytes = payload.toByteArray())
                }
            }
            val source = JsStreamProvider(
                manifest = JsPluginManifest.parse(pluginFile("paramountplus.js")),
                displayName = "Paramount+",
                configJson = """{"cookie":"sess=1","licenseUrl":"https://lic.example/wv"}""",
                network = bridge,
                titleFor = { _, _ -> "Space Movie" to 2024 },
            ).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
            assertEquals("sess=1", source.headers["Cookie"])
            assertEquals("Bearer tok-123", source.drm?.headers?.get("Authorization"))
            assertPlayerMapping(source, "application/dash+xml", "https://lic.example/wv")
            // Media Cookie reaches the licence request through the merge.
            assertEquals(
                "sess=1",
                licenseRequestHeaders(source.drm, source.headers)["Cookie"],
            )
        }
    }

    @Test
    fun max_output_maps_to_dash_widevine_with_media_bearer_on_licence() {
        runBlocking {
            val bridge = object : NetworkBridge {
                override suspend fun fetch(
                    url: String, method: String, headers: Map<String, String>, body: ByteArray?,
                ): FetchResult {
                    val payload = when {
                        "search/result" in url ->
                            """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                        "playbackInfo" in url ->
                            """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":true,"schemes":{"widevine":{"licenseUrl":"https://lic.example/wv"}}}}"""
                        else -> return FetchResult(status = 404, bytes = ByteArray(0))
                    }
                    return FetchResult(status = 200, bytes = payload.toByteArray())
                }
            }
            val source = JsStreamProvider(
                manifest = JsPluginManifest.parse(pluginFile("max.js")),
                displayName = "Max",
                configJson = """{"accessToken":"access-tok"}""",
                network = bridge,
                titleFor = { _, _ -> "Space Show" to 2024 },
            ).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
            assertPlayerMapping(source, "application/dash+xml", "https://lic.example/wv")
            // Max puts its Bearer only on the media request; the licence
            // merge must carry it to the licence server.
            assertEquals(
                "Bearer access-tok",
                licenseRequestHeaders(source.drm, source.headers)["Authorization"],
            )
        }
    }

    @Test
    fun disney_output_maps_to_dash_widevine_with_licence_bearer() {
        runBlocking {
            val bridge = object : NetworkBridge {
                override suspend fun fetch(
                    url: String, method: String, headers: Map<String, String>, body: ByteArray?,
                ): FetchResult {
                    val payload = when {
                        "client-sdk-configs" in url ->
                            """{"commonValues":{"platformId":"android"},"services":{""" +
                                """"orchestration":{"client":{"endpoints":{"registerDevice":{"href":"https://orch.example/device/graphql","method":"POST"},"exchangeDeviceGrantForAccessToken":{"href":"https://orch.example/device/graphql","method":"POST"},"refreshToken":{"href":"https://orch.example/device/graphql","method":"POST"}}}},""" +
                                """"token":{"client":{"endpoints":{"exchange":{"href":"https://token.example/token","method":"POST"}}}},""" +
                                """"explore":{"client":{"endpoints":{"search":{"href":"https://explore.example/{version}/search","method":"GET"}}}},""" +
                                """"content":{"client":{"endpoints":{"getSearchResults":{"href":"https://content.example/search/{query}","method":"GET"}}}},""" +
                                """"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}","method":"POST"}}},"extras":{"playbackEncryptionDefault":"ctr","mediaQualityDefault":"regular"}},""" +
                                """"drm":{"client":{"endpoints":{"widevineLicense":{"href":"https://lic.example/wv","method":"POST"}}}}}}"""
                        "explore.example" in url ->
                            """{"containers":[{"items":[{"id":"mv-1","title":"Space Movie","type":"movie"}]}]}"""
                        "media.example" in url ->
                            """{"stream":{"sources":[{"complete":{"url":"https://cdn.example/disney.mpd"}}]}}"""
                        else -> return FetchResult(status = 404, bytes = ByteArray(0))
                    }
                    return FetchResult(status = 200, bytes = payload.toByteArray())
                }
            }
            val source = JsStreamProvider(
                manifest = JsPluginManifest.parse(pluginFile("disneyplus.js")),
                displayName = "Disney+",
                configJson = """{"accessToken":"dss-tok","expiresAt":9999999999999}""",
                network = bridge,
                titleFor = { _, _ -> "Space Movie" to 2024 },
            ).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
            assertEquals("Bearer dss-tok", source.drm?.headers?.get("Authorization"))
            assertPlayerMapping(source, "application/dash+xml", "https://lic.example/wv")
        }
    }

    // ---- Netflix: MSL fixture machinery (mirrors NetflixPluginTest) ----

    private val encKey = ByteArray(16) { (it + 1).toByte() }
    private val hmacKey = ByteArray(32) { (it + 41).toByte() }
    private val encKeyId = "enc-key-id".toByteArray()
    private val hmacKeyId = "hmac-key-id".toByteArray()
    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)

    private inner class FakeCrypto : WidevineCrypto {
        override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) = Unit
        override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv))
            return cipher.doFinal(plain)
        }
        override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray): ByteArray {
            val aes = Cipher.getInstance("AES/CBC/PKCS5Padding")
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv))
            return aes.doFinal(cipher)
        }
        override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(hmacKey, "HmacSHA256"))
            return mac.doFinal(data)
        }
        override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray): Boolean =
            sign(sessionId, keyId, data).contentEquals(signature)
        override fun closeSession(sessionId: ByteArray) = Unit
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun splitObjects(text: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        var depth = 0; var start = -1; var inStr = false; var esc = false
        for (i in text.indices) {
            val ch = text[i]
            if (start < 0) { if (ch == '{') { start = i; depth = 1 }; continue }
            if (inStr) {
                if (esc) esc = false else if (ch == '\\') esc = true else if (ch == '"') inStr = false
                continue
            }
            when (ch) {
                '"' -> inStr = true
                '{' -> depth++
                '}' -> if (--depth == 0) {
                    out += json.parseToJsonElement(text.substring(start, i + 1)).jsonObject
                    start = -1
                }
            }
        }
        return out
    }

    private fun encryptEnvelope(crypto: FakeCrypto, plain: ByteArray): Pair<String, String> {
        val iv = ByteArray(16) { (it * 3).toByte() }
        val ct = crypto.encrypt(unb64("c2Vzc2lvbg=="), encKeyId, iv, plain)
        val envelope = """{"keyid":"","iv":"${b64(iv)}","ciphertext":"${b64(ct)}","sha256":"AA=="}"""
        val sig = crypto.sign(unb64("c2Vzc2lvbg=="), hmacKeyId, envelope.toByteArray())
        return b64(envelope.toByteArray()) to b64(sig)
    }

    private fun decryptEnvelope(crypto: FakeCrypto, dataB64: String, sigB64: String): ByteArray {
        val envelopeBytes = unb64(dataB64)
        check(crypto.verify(unb64("c2Vzc2lvbg=="), hmacKeyId, envelopeBytes, unb64(sigB64)))
        val envelope = json.parseToJsonElement(envelopeBytes.toString(Charsets.UTF_8)).jsonObject
        return crypto.decrypt(
            unb64("c2Vzc2lvbg=="), encKeyId,
            unb64(envelope.getValue("iv").jsonPrimitive.content),
            unb64(envelope.getValue("ciphertext").jsonPrimitive.content),
        )
    }

    private fun mslResponse(
        crypto: FakeCrypto, headerJson: String, payloadJson: String?, plaintextHeader: Boolean,
    ): String {
        val headerPart = if (plaintextHeader) {
            """{"headerdata":"${b64(headerJson.toByteArray())}","signature":""}"""
        } else {
            val (data, sig) = encryptEnvelope(crypto, headerJson.toByteArray())
            """{"mastertoken":{"tokendata":"dG9rZW4=","signature":"c2ln"},"headerdata":"$data","signature":"$sig"}"""
        }
        if (payloadJson == null) return headerPart
        val chunkPlain = """{"sequencenumber":1,"messageid":1,"endofmsg":true,"data":"${b64(payloadJson.toByteArray())}"}"""
        val (pdata, psig) = encryptEnvelope(crypto, chunkPlain.toByteArray())
        return headerPart + """{"payload":"$pdata","signature":"$psig"}"""
    }

    @Test
    fun netflix_output_maps_to_clear_dash_without_licence() {
        runBlocking {
            val crypto = FakeCrypto()
            val bridge = object : NetworkBridge {
                override suspend fun fetch(
                    url: String, method: String, headers: Map<String, String>, body: ByteArray?,
                ): FetchResult {
                    val text = body?.toString(Charsets.UTF_8) ?: ""
                    val objs = splitObjects(text)
                    val first = objs.first()
                    val ok = { s: String -> FetchResult(status = 200, bytes = s.toByteArray()) }
                    return when {
                        first.containsKey("entityauthdata") -> {
                            val keyResponse = """{"encKey":"${b64(encKey)}","hmacKey":"${b64(hmacKey)}"}"""
                            val headerJson = buildJsonObject {
                                put("keyresponsedata", buildJsonObject {
                                    put("mastertoken", buildJsonObject {
                                        put("tokendata", "dG9rZW4="); put("signature", "c2ln")
                                    })
                                    put("scheme", "WIDEVINE")
                                    put("keydata", buildJsonObject {
                                        put("cdmkeyresponse", b64(keyResponse.toByteArray()))
                                        put("encryptionkeyid", b64(encKeyId))
                                        put("hmackeyid", b64(hmacKeyId))
                                    })
                                })
                            }.toString()
                            ok(mslResponse(crypto, headerJson, null, plaintextHeader = true))
                        }
                        else -> {
                            val headerPlain = decryptEnvelope(
                                crypto,
                                first.getValue("headerdata").jsonPrimitive.content,
                                first.getValue("signature").jsonPrimitive.content,
                            ).toString(Charsets.UTF_8)
                            if ("EMAIL_PASSWORD" in headerPlain) {
                                ok(
                                    mslResponse(
                                        crypto,
                                        """{"useridtoken":{"tokendata":"dXQ=","signature":"c2ln"}}""",
                                        null, plaintextHeader = false,
                                    ),
                                )
                            } else {
                                ok(
                                    mslResponse(
                                        crypto, "{}",
                                        """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}""",
                                        plaintextHeader = false,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            val source = JsStreamProvider(
                manifest = JsPluginManifest.parse(pluginFile("netflix.js")),
                displayName = "Netflix",
                configJson = """{"username":"a@b.c","password":"pw","appId":"com.netflix.mediaclient.test","appKeyVersion":"1","appKey":"dGVzdC1hcHAta2V5","viewableId":"801001"}""",
                network = bridge,
                titleFor = { _, _ -> "Space Show" to 2024 },
                widevineKeyRequest = {
                    """{"keyRequest":"AQID","provisionRequest":"BAY=","duid":"BAU=","sessionId":"c2Vzc2lvbg==","securityLevel":"L3"}"""
                },
                widevineCrypto = crypto,
            ).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
            // licensedManifest yields no separate licence URL: the mapped
            // source is a clear DASH stream for the player.
            assertTrue(source.headers.isEmpty() || source.drm == null)
            assertPlayerMapping(source, "application/dash+xml", null)
        }
    }

    @Test
    fun licenceHeaders_winOverMedia_andMimePinsHlsAndSmoothStreaming() {
        // Pure mapping invariants the four providers rely on, exercised
        // directly so a header-name case change cannot regress silently.
        val source = VideoSource(
            streamUrl = "https://cdn.example/master.m3u8?token=1",
            title = "T",
            headers = mapOf("authorization" to "Bearer media", "Cookie" to "s=1"),
            drm = com.vayunmathur.uniflix.domain.DrmInfo(
                licenseUrl = "https://lic.example/wv",
                headers = mapOf("Authorization" to "Bearer licence"),
            ),
        )
        assertEquals("application/x-mpegURL", streamMimeType(source.streamUrl))
        assertEquals("application/vnd.ms-sstr+xml", streamMimeType("https://cdn.example/movie.ism/manifest"))
        val merged = licenseRequestHeaders(source.drm, source.headers)
        assertEquals("Bearer licence", merged["Authorization"])
        assertEquals("s=1", merged["Cookie"])
        assertNotNull(drmConfiguration(source.drm, source.headers))
    }
}
