package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.platform.ADDON_SESSION_KEYS
import com.vayunmathur.uniflix.platform.isAddonSignedIn
import com.vayunmathur.uniflix.platform.pluginErrorText
import com.vayunmathur.uniflix.platform.removeConfigKeys
import java.io.File
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The shipped Netflix plugin file, driven through the real JS engine with a stubbed network. */
class NetflixPluginTest {

    private fun pluginSource(): String {
        val candidates = listOf(File("plugins/netflix.js"), File("uniflix/plugins/netflix.js"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("netflix.js not found from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun manifest() = JsPluginManifest.parse(pluginSource())

    // CDM fixture: keyRequest = bytes 01 02 03, duid = 04 05, session "session".
    private val widevineFixture =
        """{"keyRequest":"AQID","provisionRequest":"BAY=","duid":"BAU=",""" +
            """"sessionId":"c2Vzc2lvbg==","securityLevel":"L3"}"""

    private val masterTokendataV1: String
        get() = b64("""{"renewalwindow":9999999998,"expiration":9999999999,"sequencenumber":1,"serialnumber":1}""".toByteArray())

    private val userTokendataV1: String
        get() = b64("""{"renewalwindow":9999999997,"expiration":9999999998,"mtserialnumber":1,"serialnumber":1}""".toByteArray())

    private val loginConfig =
        """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5",""" +
            """"appId":"com.netflix.mediaclient","appKeyVersion":"1",""" +
            """"viewableId":"801001","deviceManufacturer":"Google","deviceModel":"Pixel 9 Pro XL"}"""

    private val encKey = ByteArray(16) { (it + 1).toByte() }
    private val hmacKey = ByteArray(32) { (it + 41).toByte() }
    private val encKeyId = "enc-key-id".toByteArray()
    private val hmacKeyId = "hmac-key-id".toByteArray()

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)

    /** Software CDM fake: keys are loaded from the cdmkeyresponse JSON the bridge returns. */
    private class FakeWidevineCrypto(
        private val encKey: ByteArray,
        private val hmacKey: ByteArray,
        private val encKeyId: ByteArray,
        private val hmacKeyId: ByteArray,
    ) : WidevineCrypto {
        var provided = false
        val closedSessions = mutableListOf<ByteArray>()

        override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) {
            val text = keyResponse.toString(Charsets.UTF_8)
            assertTrue(text.contains("encKey"), text)
            provided = true
        }

        override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray): ByteArray {
            assertTrue(keyId.contentEquals(encKeyId))
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv))
            return cipher.doFinal(plain)
        }

        override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray): ByteArray {
            assertTrue(keyId.contentEquals(encKeyId))
            val aes = Cipher.getInstance("AES/CBC/PKCS5Padding")
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv))
            return aes.doFinal(cipher)
        }

        override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray): ByteArray {
            assertTrue(keyId.contentEquals(hmacKeyId))
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(hmacKey, "HmacSHA256"))
            return mac.doFinal(data)
        }

        override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray): Boolean =
            sign(sessionId, keyId, data).contentEquals(signature)

        override fun closeSession(sessionId: ByteArray) { closedSessions += sessionId.copyOf() }
    }

    private fun fakeCrypto() = FakeWidevineCrypto(encKey, hmacKey, encKeyId, hmacKeyId)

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

    private val json = Json { ignoreUnknownKeys = true }

    private fun splitObjects(text: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        var depth = 0
        var start = -1
        var inStr = false
        var esc = false
        for (i in text.indices) {
            val ch = text[i]
            if (start < 0) {
                if (ch == '{') { start = i; depth = 1 }
                continue
            }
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

    private fun encryptEnvelope(crypto: FakeWidevineCrypto, plain: ByteArray): Pair<String, String> {
        val iv = ByteArray(16) { (it * 3).toByte() }
        val ct = crypto.encrypt(unb64("c2Vzc2lvbg=="), encKeyId, iv, plain)
        val envelope = """{"keyid":"","iv":"${b64(iv)}","ciphertext":"${b64(ct)}","sha256":"AA=="}"""
        val sig = crypto.sign(unb64("c2Vzc2lvbg=="), hmacKeyId, envelope.toByteArray())
        return b64(envelope.toByteArray()) to b64(sig)
    }

    private fun decryptEnvelope(crypto: FakeWidevineCrypto, dataB64: String, sigB64: String): ByteArray {
        val envelopeBytes = unb64(dataB64)
        assertTrue(crypto.verify(unb64("c2Vzc2lvbg=="), hmacKeyId, envelopeBytes, unb64(sigB64)))
        val envelope = json.parseToJsonElement(envelopeBytes.toString(Charsets.UTF_8)).jsonObject
        return crypto.decrypt(
            unb64("c2Vzc2lvbg=="), encKeyId,
            unb64(envelope.getValue("iv").jsonPrimitive.content),
            unb64(envelope.getValue("ciphertext").jsonPrimitive.content),
        )
    }

    private fun mslResponse(
        crypto: FakeWidevineCrypto,
        headerJson: String,
        payloadJson: String?,
        plaintextHeader: Boolean,
    ): String {
        val headerPart = if (plaintextHeader) {
            """{"headerdata":"${b64(headerJson.toByteArray())}","signature":""}"""
        } else {
            val (data, sig) = encryptEnvelope(crypto, headerJson.toByteArray())
            """{"mastertoken":{"tokendata":"$masterTokendataV1","signature":"c2ln"},"headerdata":"$data","signature":"$sig"}"""
        }
        if (payloadJson == null) return headerPart
        val chunkPlain = """{"sequencenumber":1,"messageid":1,"endofmsg":true,"data":"${b64(payloadJson.toByteArray())}"}"""
        val (pdata, psig) = encryptEnvelope(crypto, chunkPlain.toByteArray())
        return headerPart + """{"payload":"$pdata","signature":"$psig"}"""
    }

    private fun handshakeHeaderJson(): String {
        val keyResponse = """{"encKey":"${b64(encKey)}","hmacKey":"${b64(hmacKey)}"}"""
        return buildJsonObject {
            put("keyresponsedata", buildJsonObject {
                put("mastertoken", buildJsonObject {
                    put("tokendata", masterTokendataV1)
                    put("signature", "c2ln")
                })
                put("scheme", "WIDEVINE")
                put("keydata", buildJsonObject {
                    put("cdmkeyresponse", b64(keyResponse.toByteArray()))
                    put("encryptionkeyid", b64(encKeyId))
                    put("hmackeyid", b64(hmacKeyId))
                })
            })
        }.toString()
    }

    /** Full MSL bridge: handshake (plaintext header) -> encrypted userauth -> encrypted playback. */
    private fun mslBridge(crypto: FakeWidevineCrypto, playbackPayload: String) = RecordingBridge { body ->
        val objs = splitObjects(body)
        val first = objs.first()
        when {
            first.containsKey("entityauthdata") -> ok(
                mslResponse(crypto, handshakeHeaderJson(), payloadJson = null, plaintextHeader = true),
            )
            else -> {
                val headerPlain = decryptEnvelope(
                    crypto,
                    first.getValue("headerdata").jsonPrimitive.content,
                    first.getValue("signature").jsonPrimitive.content,
                ).toString(Charsets.UTF_8)
                when {
                    "EMAIL_PASSWORD" in headerPlain -> ok(
                        mslResponse(
                            crypto,
                            """{"useridtoken":{"tokendata":"$userTokendataV1","signature":"c2ln"}}""",
                            payloadJson = null,
                            plaintextHeader = false,
                        ),
                    )
                    else -> {
                        val chunk = objs[1]
                        val chunkPlain = decryptEnvelope(
                            crypto,
                            chunk.getValue("payload").jsonPrimitive.content,
                            chunk.getValue("signature").jsonPrimitive.content,
                        ).toString(Charsets.UTF_8)
                        val chunkObj = json.parseToJsonElement(chunkPlain).jsonObject
                        val payloadText = unb64(chunkObj.getValue("data").jsonPrimitive.content)
                            .toString(Charsets.UTF_8)
                        assertTrue(payloadText.contains("\"viewableId\":\"801001\""), payloadText)
                        assertTrue(payloadText.contains("\"url\":\"/licensedManifest\""), payloadText)
                        ok(
                            mslResponse(
                                crypto, "{}",
                                payloadJson = playbackPayload,
                                plaintextHeader = false,
                            ),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun login_handshake_uses_widevine_appid_entity_auth_and_stores_tokens() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(crypto, """{"result":[]}""")
        val engine = JsPluginEngine(
            manifest(), bridge,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val out = engine.login(loginConfig)
        assertTrue(out.contains("NFANDROID1-PRV-P-L3-GOOGLPIXEL=9=PRO=XL"), out)
        assertTrue(out.contains(masterTokendataV1), out)
        assertTrue(out.contains(userTokendataV1), out)
        assertTrue(crypto.provided)
        assertEquals(2, bridge.bodies.size)
        val handshake = splitObjects(bridge.bodies[0]).first()
        val entity = handshake.getValue("entityauthdata").jsonObject
        assertEquals("WIDEVINE_APPID", entity.getValue("scheme").jsonPrimitive.content)
        assertEquals("", handshake.getValue("signature").jsonPrimitive.content)
        val headerPlain = unb64(handshake.getValue("headerdata").jsonPrimitive.content)
            .toString(Charsets.UTF_8)
        assertTrue(headerPlain.contains("\"handshake\":true"), headerPlain)
        assertTrue(headerPlain.contains("\"scheme\":\"WIDEVINE\""), headerPlain)
        assertTrue(headerPlain.contains("\"keyrequest\":\"AQID\""), headerPlain)
        val userHeader = decryptEnvelope(
            crypto,
            splitObjects(bridge.bodies[1]).first().getValue("headerdata").jsonPrimitive.content,
            splitObjects(bridge.bodies[1]).first().getValue("signature").jsonPrimitive.content,
        ).toString(Charsets.UTF_8)
        assertTrue(userHeader.contains("\"scheme\":\"EMAIL_PASSWORD\""), userHeader)
        assertTrue(userHeader.contains("\"email\":\"a@b.c\""), userHeader)
        assertTrue(userHeader.contains("\"tokendata\":\"dG9rZW4=\"") ||
            bridge.bodies[1].contains("mastertoken"), bridge.bodies[1])
    }
    }

    @Test
    fun msl_capabilities_advertise_only_implemented_gzip_compression() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(crypto, """{"result":[]}""")
        val engine = JsPluginEngine(
            manifest(), bridge,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        engine.login(loginConfig)
        val header = headerPlainOf(crypto, bridge.bodies[0]).toString()
        assertTrue(header.contains("\"compressionalgos\":[\"GZIP\"]"), header)
        assertTrue(!header.contains("LZW"), header)
    }
    }

    @Test
    fun login_apphmac_matches_decompiled_serialisation() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(crypto, """{"result":[]}""")
        val engine = JsPluginEngine(
            manifest(), bridge,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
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
        // The keyrequest is the CDM streaming key request (AQID), not
        // the provision request.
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
        val crypto = fakeCrypto()
        val bridge = mslBridge(crypto, """{"result":[]}""")
        val engine = JsPluginEngine(
            manifest(), bridge,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val failure = assertFailsWith<IllegalStateException> {
            engine.login("""{"username":"a@b.c","password":"pw"}""")
        }
        assertTrue(failure.message!!.contains("app key is not configured"), failure.message)
        // The refusal names the exact config keys entityAuth reads, in
        // the case cfg() reads them (appId / appKeyVersion / appKey).
        assertTrue(failure.message!!.contains("appId, appKeyVersion and appKey"), failure.message)
        assertTrue(bridge.bodies.isEmpty())
    }
    }

    @Test
    fun first_run_sign_in_without_app_key_fits_error_cap_with_all_keys_and_no_secrets() { runBlocking {
        // Exactly the first-run path: detail screen Sign in with typed
        // credentials and empty app-key config, surfaced through
        // pluginErrorText (280-char cap, credentials as secrets).
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = """{"username":"viewer@example.com","password":"hunter2-secret"}""",
            network = mslBridge(fakeCrypto(), """{"result":[]}"""),
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val failure = assertFailsWith<IllegalStateException> { provider.login() }
        val text = pluginErrorText(failure, "viewer@example.com", "hunter2-secret")
        assertTrue(text.length <= 280, "capped error must fit, was ${text.length}: $text")
        assertTrue(!text.endsWith("…"), "error must not be truncated mid-key: $text")
        for (key in listOf("appId", "appKeyVersion", "appKey")) {
            assertTrue(text.contains(key), "missing $key in: $text")
        }
        assertTrue(text.contains("Advanced settings (JSON)"), text)
        assertTrue(text.contains("Save settings"), text)
        assertTrue(!text.contains("viewer@example.com"), text)
        assertTrue(!text.contains("hunter2-secret"), text)
    }
    }

    @Test
    fun resolve_without_viewable_id_error_also_fits_the_cap() { runBlocking {
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient"}""",
            network = mslBridge(fakeCrypto(), """{"result":[]}"""),
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val failure = assertFailsWith<IllegalStateException> {
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        val text = pluginErrorText(failure, "a@b.c", "pw")
        assertTrue(text.length <= 280, "was ${text.length}: $text")
        assertTrue(!text.endsWith("…"), text)
        assertTrue(text.contains("Netflix title ID (viewableId)"), text)
        assertTrue(text.contains("Save settings"), text)
    }
    }

    @Test
    fun login_without_app_id_names_it_and_custom_esn_is_sanitized() { runBlocking {
        val bridge = mslBridge(fakeCrypto(), """{"result":[]}""")
        val engine = JsPluginEngine(
            manifest(), bridge,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val failure = assertFailsWith<IllegalStateException> {
            engine.login("""{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5"}""")
        }
        assertTrue(failure.message!!.contains("appId"), failure.message)
        assertTrue(bridge.bodies.isEmpty(), "missing appId must refuse before network")
        val crypto = fakeCrypto()
        val bridge2 = mslBridge(crypto, """{"result":[]}""")
        val engine2 = JsPluginEngine(
            manifest(), bridge2,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val out = engine2.login(
            """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5",""" +
                """"appId":"com.netflix.mediaclient","esn":"custom esn!x"}""",
        )
        assertTrue(out.contains("CUSTOM=ESN=X"), out)
        assertTrue(!out.contains("custom esn"), out)
    }
    }

    @Test
    fun login_with_lowercase_config_keys_refuses_like_missing_keys() { runBlocking {
        // cfg() reads raw.appKey etc. exactly; lowercase keys are not
        // seen, so the same first-run refusal must fire.
        val engine = JsPluginEngine(
            manifest(), mslBridge(fakeCrypto(), """{"result":[]}"""),
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val failure = assertFailsWith<IllegalStateException> {
            engine.login("""{"username":"a@b.c","password":"pw","appkey":"dGVzdA==","appid":"x","appkeyversion":"1"}""")
        }
        assertTrue(failure.message!!.contains("appId, appKeyVersion and appKey"), failure.message)
    }
    }

    @Test
    fun non_object_config_is_treated_as_empty() { runBlocking {
        for (config in listOf("null", "123", "\"x\"", "[1,2]", "true")) {
            val engine = JsPluginEngine(
                manifest(), mslBridge(fakeCrypto(), """{"result":[]}"""),
                widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
            )
            val failure = assertFailsWith<IllegalStateException> { engine.login(config) }
            assertTrue(
                failure.message!!.contains("Enter your Netflix email and password"),
                "$config -> ${failure.message}",
            )
            assertTrue(!failure.message!!.contains("TypeError"), failure.message!!)
        }
    }
    }

    @Test
    fun numeric_and_boolean_config_values_are_dropped_not_crashed_on() { runBlocking {
        val engine = JsPluginEngine(
            manifest(), mslBridge(fakeCrypto(), """{"result":[]}"""),
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val failure = assertFailsWith<IllegalStateException> {
            engine.login(
                """{"username":123,"password":true,"appKey":42,"securityLevel":3,""" +
                    """"deviceModel":{"x":1}}""",
            )
        }
        assertTrue(failure.message!!.contains("Enter your Netflix email and password"), failure.message)
        assertTrue(!failure.message!!.contains("TypeError"), failure.message!!)
        // Valid credentials with a numeric appKey: the key is garbage,
        // so the named-keys first-run refusal fires, not a crash.
        val failure2 = assertFailsWith<IllegalStateException> {
            engine.login("""{"username":"a@b.c","password":"pw","appKey":42}""")
        }
        assertTrue(failure2.message!!.contains("appId, appKeyVersion and appKey"), failure2.message)
        // Garbage tokens with no credentials: clean sign-in refusal.
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix",
            configJson = """{"masterToken":123,"userIdToken":{"x":1},"viewableId":"801001"}""",
            network = RecordingBridge { ok("{}") },
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val failure3 = assertFailsWith<IllegalStateException> {
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure3.message!!.contains("Sign in to Netflix"), failure3.message)
        assertTrue(!failure3.message!!.contains("TypeError"), failure3.message!!)
    }
    }

    @Test
    fun numeric_viewable_id_and_app_key_version_still_work_for_backward_compat() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(
            crypto,
            """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}""",
        )
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix",
            configJson = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient",""" +
                """"appKeyVersion":2,"viewableId":801001}""",
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val source = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", source.streamUrl)
        assertTrue(bridge.bodies[0].contains("\"appkeyversion\":2"), bridge.bodies[0])
        // A garbage version string falls back to 1 instead of NaN/null.
        val crypto2 = fakeCrypto()
        val bridge2 = mslBridge(crypto2, """{"result":[]}""")
        val engine = JsPluginEngine(
            manifest(), bridge2,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto2,
        )
        engine.login(
            """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient","appKeyVersion":"abc"}""",
        )
        assertTrue(bridge2.bodies[0].contains("\"appkeyversion\":1"), bridge2.bodies[0])
    }
    }

    @Test
    fun login_msl_error_envelope_surfaces_errorcode_and_errormsg_verbatim() { runBlocking {
        val errJson = """{"errorcode":"ENTITY_REAUTH","errormsg":"entity reauth required","internalcode":42}"""
        val bridge = RecordingBridge {
            ok("""{"errordata":"${b64(errJson.toByteArray())}","signature":""}""")
        }
        val engine = JsPluginEngine(
            manifest(), bridge,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val failure = assertFailsWith<IllegalStateException> { engine.login(loginConfig) }
        assertTrue(failure.message!!.contains("ENTITY_REAUTH"), failure.message)
        assertTrue(failure.message!!.contains("entity reauth required"), failure.message)
    }
    }

    @Test
    fun login_handshake_rejection_surfaces_server_text_verbatim() { runBlocking {
        val bridge = RecordingBridge {
            FetchResult(status = 500, bytes = "MSL entity auth rejected: bad apphmac".toByteArray())
        }
        val engine = JsPluginEngine(
            manifest(), bridge,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val failure = assertFailsWith<IllegalStateException> { engine.login(loginConfig) }
        assertTrue(
            failure.message!!.contains("MSL entity auth rejected: bad apphmac"),
            failure.message,
        )
    }
    }

    @Test
    fun resolves_with_live_session_to_stream() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(
            crypto,
            """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}""",
        )
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = loginConfig,
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture },
            widevineCrypto = crypto,
        )
        val source = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", source.streamUrl)
        assertEquals(3, bridge.bodies.size)
    }
    }

    @Test
    fun full_flow_servers_alternates_and_second_resolve_each_fresh_handshake() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(
            crypto,
            """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}""",
        )
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = loginConfig,
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        // servers() contract: the one advertised server, no network.
        assertEquals(listOf("Netflix"), provider.servers())
        assertEquals(0, bridge.bodies.size)
        // First resolve: handshake -> userauth -> licensedManifest.
        val first = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", first.streamUrl)
        assertEquals(3, bridge.bodies.size)
        val closedAfterFirst = crypto.closedSessions.size
        assertTrue(closedAfterFirst > 0, "first resolve must close its CDM sessions")
        // alternates() contract: one VideoSource with the same stream,
        // produced by a complete fresh flow, not a cached session.
        val alternates = provider.alternates(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals(1, alternates.size)
        assertEquals("https://cdn.example/netflix.mpd", alternates[0].streamUrl)
        assertEquals(6, bridge.bodies.size)
        assertTrue(crypto.closedSessions.size > closedAfterFirst, "alternates must close CDM")
        val closedAfterAlternates = crypto.closedSessions.size
        // Second resolve: another fresh handshake; no stale CDM state
        // from the earlier calls is reused (each triple starts with
        // an entityauthdata handshake body).
        val second = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", second.streamUrl)
        assertEquals(9, bridge.bodies.size)
        assertTrue(crypto.closedSessions.size > closedAfterAlternates, "second resolve must close CDM")
        for (handshakeIndex in listOf(0, 3, 6)) {
            assertTrue(
                splitObjects(bridge.bodies[handshakeIndex]).first().containsKey("entityauthdata"),
                "body $handshakeIndex must be a fresh handshake: ${bridge.bodies[handshakeIndex]}",
            )
        }
    }
    }

    @Test
    fun login_closes_cdm_session_on_success_and_on_error() { runBlocking {
        val crypto = fakeCrypto()
        val engine = JsPluginEngine(
            manifest(), mslBridge(crypto, """{"result":[]}"""),
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        engine.login(loginConfig)
        assertTrue(crypto.closedSessions.isNotEmpty(), "CDM session must be closed after login")
        val crypto2 = fakeCrypto()
        val failing = JsPluginEngine(
            manifest(),
            RecordingBridge { FetchResult(status = 500, bytes = "bad".toByteArray()) },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto2,
        )
        assertFailsWith<IllegalStateException> { failing.login(loginConfig) }
        assertTrue(crypto2.closedSessions.isNotEmpty(), "CDM session must be closed after failed login")
    }
    }

    @Test
    fun resolve_closes_cdm_sessions_on_success_missing_viewable_and_alternates() { runBlocking {
        val crypto = fakeCrypto()
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = loginConfig,
            network = mslBridge(crypto, """{"result":[{"streamUrl":"https://cdn.example/n.mpd"}]}"""),
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertTrue(crypto.closedSessions.isNotEmpty(), "resolve success must close CDM")
        val crypto2 = fakeCrypto()
        val noId = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix",
            configJson = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient"}""",
            network = mslBridge(crypto2, """{"result":[]}"""),
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto2,
        )
        assertFailsWith<IllegalStateException> { noId.resolve(tmdbId = 42, mediaType = MediaType.MOVIE) }
        assertTrue(crypto2.closedSessions.isNotEmpty(), "viewableId error must close CDM")
        assertEquals(emptyList(), noId.alternates(tmdbId = 42, mediaType = MediaType.MOVIE))
        assertTrue(crypto2.closedSessions.size >= 2, "alternates failure must also close CDM: ${crypto2.closedSessions.size}")
    }
    }

    @Test
    fun cdm_unavailable_is_named_on_login_and_on_playback_challenge() { runBlocking {
        val engine = JsPluginEngine(
            manifest(), mslBridge(fakeCrypto(), """{"result":[]}"""),
            widevineKeyRequest = { throw IllegalStateException("Widevine CDM unavailable: no CDM on this device") },
            widevineCrypto = fakeCrypto(),
        )
        val loginFailure = assertFailsWith<IllegalStateException> { engine.login(loginConfig) }
        assertTrue(loginFailure.message!!.contains("Widevine CDM unavailable"), loginFailure.message)
        // Playback challenge: first (MSL) key request succeeds, second fails.
        var calls = 0
        val crypto = fakeCrypto()
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = loginConfig,
            network = mslBridge(crypto, """{"result":[{"streamUrl":"https://cdn.example/n.mpd"}]}"""),
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = {
                calls++
                if (calls > 1) throw IllegalStateException("Widevine CDM unavailable: no CDM on this device")
                widevineFixture
            },
            widevineCrypto = crypto,
        )
        val failure = assertFailsWith<IllegalStateException> {
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("Widevine CDM unavailable"), failure.message)
        assertTrue(failure.message!!.contains("playback challenge"), failure.message)
        assertTrue(crypto.closedSessions.isNotEmpty(), "MSL session must close when playback CDM fails")
    }
    }

    @Test
    fun resolves_without_viewable_id_names_the_missing_id() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(crypto, """{"result":[]}""")
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient"}""",
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture },
            widevineCrypto = crypto,
        )
        val failure = assertFailsWith<IllegalStateException> {
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("viewableId"), failure.message)
        // Guidance must name the Addon detail field exactly as labelled
        // in the UI (phone + TV): "Netflix title ID (viewableId)".
        assertTrue(
            failure.message!!.contains("Netflix title ID (viewableId)"),
            failure.message,
        )
    }
    }

    @Test
    fun resolves_with_netflix_title_url_as_viewable_id() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(
            crypto,
            """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}""",
        )
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient",""" +
                """"viewableId":"https://www.netflix.com/title/801001"}""",
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture },
            widevineCrypto = crypto,
        )
        val source = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", source.streamUrl)
    }
    }

    @Test
    fun resolves_with_netflix_watch_url_as_viewable_id() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(
            crypto,
            """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}""",
        )
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient",""" +
                """"viewableId":"https://www.netflix.com/watch/801001"}""",
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture },
            widevineCrypto = crypto,
        )
        val source = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", source.streamUrl)
    }
    }

    @Test
    fun unparseable_viewable_id_gets_distinct_invalid_error_and_numeric_title_is_not_an_id() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(crypto, """{"result":[]}""")
        val invalid = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix",
            configJson = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient",""" +
                """"viewableId":"not-a-netflix-id"}""",
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val invalidFailure = assertFailsWith<IllegalStateException> {
            invalid.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(invalidFailure.message!!.contains("viewableId invalid"), invalidFailure.message)
        assertTrue(!invalidFailure.message!!.contains("viewableId missing"), invalidFailure.message)
        // A purely numeric catalog title must not be misaccepted as an id.
        val numericTitle = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix",
            configJson = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient"}""",
            network = mslBridge(fakeCrypto(), """{"result":[]}"""),
            titleFor = { _, _ -> "801001" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val missingFailure = assertFailsWith<IllegalStateException> {
            numericTitle.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(missingFailure.message!!.contains("viewableId missing"), missingFailure.message)
    }
    }

    @Test
    fun resolves_persists_refreshed_session_and_handles_chunked_gzip_payload() { runBlocking {
        val crypto = fakeCrypto()
        val saved = mutableListOf<Map<String, String>>()
        // Playback payload split into two chunks, sent out of order;
        // the second chunk is GZIP-compressed (o/C34721pOx.java).
        val full = """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}"""
        val half = full.length / 2
        val part1 = full.substring(0, half)
        val part2 = full.substring(half)
        val gz = java.io.ByteArrayOutputStream().also { bos ->
            java.util.zip.GZIPOutputStream(bos).use { it.write(part2.toByteArray()) }
        }.toByteArray()
        val bridge = RecordingBridge { body ->
            val objs = splitObjects(body)
            val first = objs.first()
            when {
                first.containsKey("entityauthdata") -> ok(
                    mslResponse(crypto, handshakeHeaderJson(), payloadJson = null, plaintextHeader = true),
                )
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
                                """{"useridtoken":{"tokendata":"$userTokendataV1","signature":"c2ln"}}""",
                                payloadJson = null,
                                plaintextHeader = false,
                            ),
                        )
                    } else {
                        val (hdata, hsig) = encryptEnvelope(crypto, "{}".toByteArray())
                        val headerPart =
                            """{"mastertoken":{"tokendata":"$masterTokendataV1","signature":"c2ln"},""" +
                                """"headerdata":"$hdata","signature":"$hsig"}"""
                        fun chunk(seq: Int, end: Boolean, algo: String?, data: ByteArray): String {
                            val algoField = if (algo == null) "" else ""","compressionalgo":"$algo""""
                            val plain = """{"sequencenumber":$seq,"messageid":1,"endofmsg":$end$algoField,""" +
                                """"data":"${b64(data)}"}"""
                            val (pdata, psig) = encryptEnvelope(crypto, plain.toByteArray())
                            return """{"payload":"$pdata","signature":"$psig"}"""
                        }
                        // Sequence 2 arrives before sequence 1.
                        ok(
                            headerPart +
                                chunk(2, true, "GZIP", gz) +
                                chunk(1, false, null, part1.toByteArray()),
                        )
                    }
                }
            }
        }
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = loginConfig,
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saved += it },
            widevineKeyRequest = { widevineFixture },
            widevineCrypto = crypto,
        )
        val source = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", source.streamUrl)
        assertTrue(saved.any { it.containsKey("masterToken") }, saved.toString())
    }
    }

    @Test
    fun stale_or_mismatched_renewed_tokens_are_not_adopted() { runBlocking {
        val crypto = fakeCrypto()
        val saved = mutableListOf<Map<String, String>>()
        val oldMasterData = b64("""{"renewalwindow":1,"expiration":1,"sequencenumber":0,"serialnumber":1}""".toByteArray())
        val wrongUserData = b64("""{"renewalwindow":9999999999,"expiration":9999999999,"mtserialnumber":999,"serialnumber":9}""".toByteArray())
        val bridge = RecordingBridge { body ->
            val objs = splitObjects(body)
            val first = objs.first()
            when {
                first.containsKey("entityauthdata") -> ok(
                    mslResponse(crypto, handshakeHeaderJson(), payloadJson = null, plaintextHeader = true),
                )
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
                                """{"useridtoken":{"tokendata":"$userTokendataV1","signature":"c2ln"}}""",
                                payloadJson = null, plaintextHeader = false,
                            ),
                        )
                    } else {
                        val headerJson = """{"useridtoken":{"tokendata":"$wrongUserData","signature":"c2ln"}}"""
                        val (hdata, hsig) = encryptEnvelope(crypto, headerJson.toByteArray())
                        val headerPart = """{"mastertoken":{"tokendata":"$oldMasterData","signature":"c2ln"},""" +
                            """"headerdata":"$hdata","signature":"$hsig"}"""
                        val payloadJson = """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}"""
                        val chunkPlain = """{"sequencenumber":1,"messageid":1,"endofmsg":true,""" +
                            """"data":"${b64(payloadJson.toByteArray())}"}"""
                        val (pdata, psig) = encryptEnvelope(crypto, chunkPlain.toByteArray())
                        ok(headerPart + """{"payload":"$pdata","signature":"$psig"}""")
                    }
                }
            }
        }
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = loginConfig,
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saved += it },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val source = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", source.streamUrl)
        assertTrue(saved.isNotEmpty(), saved.toString())
        assertTrue(saved.all { it["masterToken"]?.contains(oldMasterData) != true }, saved.toString())
        assertTrue(saved.all { it["userIdToken"]?.contains(wrongUserData) != true }, saved.toString())
        assertTrue(saved.any { it["masterToken"]?.contains(masterTokendataV1) == true }, saved.toString())
    }
    }

    @Test
    fun resolves_adopts_renewed_user_id_token_independently_of_master_token() { runBlocking {
        val crypto = fakeCrypto()
        val saved = mutableListOf<Map<String, String>>()
        val bridge = RecordingBridge { body ->
            val objs = splitObjects(body)
            val first = objs.first()
            when {
                first.containsKey("entityauthdata") -> ok(
                    mslResponse(crypto, handshakeHeaderJson(), payloadJson = null, plaintextHeader = true),
                )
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
                                """{"useridtoken":{"tokendata":"$userTokendataV1","signature":"c2ln"}}""",
                                payloadJson = null,
                                plaintextHeader = false,
                            ),
                        )
                    } else {
                        // Playback response renews only the user token.
                        ok(
                            mslResponse(
                                crypto,
                                """{"useridtoken":{"tokendata":"$renewedUserTokendata","signature":"c2ln"}}""",
                                payloadJson = """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}""",
                                plaintextHeader = false,
                            ),
                        )
                    }
                }
            }
        }
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = loginConfig,
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saved += it },
            widevineKeyRequest = { widevineFixture },
            widevineCrypto = crypto,
        )
        val source = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", source.streamUrl)
        assertTrue(
            saved.any { it["userIdToken"]?.contains(renewedUserTokendata) == true },
            saved.toString(),
        )
    }
    }

    @Test
    fun expired_master_token_without_credentials_names_expiry() { runBlocking {
        val tokendata = b64(
            """{"renewalwindow":1,"expiration":1,"sequencenumber":1,"serialnumber":1}""".toByteArray(),
        )
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = """{"masterToken":"{\"tokendata\":\"$tokendata\",\"signature\":\"c2ln\"}", """ +
                """"viewableId":"801001"}""",
            network = RecordingBridge { ok("{}") },
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture },
            widevineCrypto = fakeCrypto(),
        )
        val failure = assertFailsWith<IllegalStateException> {
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("master token expired"), failure.message)
    }
    }

    private fun headerPlainOf(crypto: FakeWidevineCrypto, body: String): JsonObject {
        val first = splitObjects(body).first()
        return if (first.containsKey("entityauthdata")) {
            json.parseToJsonElement(
                unb64(first.getValue("headerdata").jsonPrimitive.content).toString(Charsets.UTF_8),
            ).jsonObject
        } else {
            json.parseToJsonElement(
                decryptEnvelope(
                    crypto,
                    first.getValue("headerdata").jsonPrimitive.content,
                    first.getValue("signature").jsonPrimitive.content,
                ).toString(Charsets.UTF_8),
            ).jsonObject
        }
    }

    private fun chunksOf(crypto: FakeWidevineCrypto, body: String): List<JsonObject> =
        splitObjects(body).drop(1).map { chunk ->
            json.parseToJsonElement(
                decryptEnvelope(
                    crypto,
                    chunk.getValue("payload").jsonPrimitive.content,
                    chunk.getValue("signature").jsonPrimitive.content,
                ).toString(Charsets.UTF_8),
            ).jsonObject
        }

    private fun assertEnvelopeShape(body: String, encrypted: Boolean) {
        val first = splitObjects(body).first()
        if (!encrypted) {
            assertEquals(setOf("entityauthdata", "headerdata", "signature"), first.keys)
            assertEquals("", first.getValue("signature").jsonPrimitive.content)
            return
        }
        assertTrue(first.containsKey("mastertoken"), first.keys.toString())
        val envelope = json.parseToJsonElement(
            unb64(first.getValue("headerdata").jsonPrimitive.content).toString(Charsets.UTF_8),
        ).jsonObject
        assertEquals(setOf("keyid", "iv", "ciphertext", "sha256"), envelope.keys)
        assertEquals("", envelope.getValue("keyid").jsonPrimitive.content)
        assertEquals("AA==", envelope.getValue("sha256").jsonPrimitive.content)
        assertEquals(16, unb64(envelope.getValue("iv").jsonPrimitive.content).size)
    }

    @Test
    fun e2e_byte_shapes_sequence_and_message_ids_across_handshake_userauth_playback() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(
            crypto,
            """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}""",
        )
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = loginConfig,
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        assertEquals(
            "https://cdn.example/netflix.mpd",
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE).streamUrl,
        )
        assertEquals(3, bridge.bodies.size)
        assertEnvelopeShape(bridge.bodies[0], encrypted = false)
        assertEnvelopeShape(bridge.bodies[1], encrypted = true)
        assertEnvelopeShape(bridge.bodies[2], encrypted = true)
        val ids = bridge.bodies.map { body ->
            headerPlainOf(crypto, body).getValue("messageid").jsonPrimitive.content.toLong()
        }
        // One messageid per MSL message, incrementing by exactly one
        // handshake -> userauth -> licensedManifest in a single session.
        assertEquals(listOf(ids[0], ids[0] + 1, ids[0] + 2), ids)
        bridge.bodies.forEachIndexed { index, body ->
            val headerId = headerPlainOf(crypto, body).getValue("messageid").jsonPrimitive.content.toLong()
            chunksOf(crypto, body).forEachIndexed { chunkIndex, chunk ->
                assertEquals(headerId, chunk.getValue("messageid").jsonPrimitive.content.toLong())
                assertEquals(chunkIndex + 1, chunk.getValue("sequencenumber").jsonPrimitive.content.toInt())
            }
            if (index > 0) {
                assertTrue(chunksOf(crypto, body).isNotEmpty(), body)
                assertEquals(
                    "true",
                    chunksOf(crypto, body).last().getValue("endofmsg").jsonPrimitive.content,
                )
            }
        }
        // Playback chunk carries the licensedManifest payload in one chunk.
        val playbackData = chunksOf(crypto, bridge.bodies[2]).single()
        val payloadText = unb64(playbackData.getValue("data").jsonPrimitive.content).toString(Charsets.UTF_8)
        assertTrue(payloadText.contains("\"method\":\"licensedManifest\"") ||
            payloadText.contains("\"url\":\"/licensedManifest\""), payloadText)
        assertTrue(crypto.closedSessions.isNotEmpty())
    }
    }

    @Test
    fun e2e_large_viewable_id_chunks_payload_at_65536_with_ordered_sequence() { runBlocking {
        val crypto = fakeCrypto()
        val bigId = "8".repeat(70_000)
        var seenChunkSeq: List<Int> = emptyList()
        var seenEndFlags: List<Boolean> = emptyList()
        val bridge = RecordingBridge { body ->
            val objs = splitObjects(body)
            val first = objs.first()
            when {
                first.containsKey("entityauthdata") -> ok(
                    mslResponse(crypto, handshakeHeaderJson(), payloadJson = null, plaintextHeader = true),
                )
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
                                """{"useridtoken":{"tokendata":"$userTokendataV1","signature":"c2ln"}}""",
                                payloadJson = null, plaintextHeader = false,
                            ),
                        )
                    } else {
                        val chunks = chunksOf(crypto, body)
                        seenChunkSeq = chunks.map {
                            it.getValue("sequencenumber").jsonPrimitive.content.toInt()
                        }
                        seenEndFlags = chunks.map {
                            it.getValue("endofmsg").jsonPrimitive.content.toBoolean()
                        }
                        val reassembled = chunks.sortedBy {
                            it.getValue("sequencenumber").jsonPrimitive.content.toInt()
                        }.joinToString("") { chunk ->
                            unb64(chunk.getValue("data").jsonPrimitive.content).toString(Charsets.UTF_8)
                        }
                        assertTrue(reassembled.contains(bigId), "payload must carry the big viewableId")
                        ok(
                            mslResponse(
                                crypto, "{}",
                                payloadJson = """{"result":[{"streamUrl":"https://cdn.example/big.mpd"}]}""",
                                plaintextHeader = false,
                            ),
                        )
                    }
                }
            }
        }
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix",
            configJson = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient",""" +
                """"viewableId":"$bigId"}""",
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        assertEquals(
            "https://cdn.example/big.mpd",
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE).streamUrl,
        )
        assertTrue(seenChunkSeq.size >= 2, "payload over 65536 bytes must chunk: $seenChunkSeq")
        assertEquals((1..seenChunkSeq.size).toList(), seenChunkSeq)
        assertEquals(
            List(seenEndFlags.size - 1) { false } + listOf(true), seenEndFlags,
        )
    }
    }

    @Test
    fun post_handshake_msl_errordata_uses_entity_auth_context_then_surfaced() { runBlocking {
        val crypto = fakeCrypto()
        val errJson = """{"errorcode":"MSL_MASTERTOKEN_EXPIRED","errormsg":"master token expired mid-playback","internalcode":7}"""
        val bridge = RecordingBridge { body ->
            val objs = splitObjects(body)
            val first = objs.first()
            when {
                first.containsKey("entityauthdata") -> ok(
                    mslResponse(crypto, handshakeHeaderJson(), payloadJson = null, plaintextHeader = true),
                )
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
                                """{"useridtoken":{"tokendata":"$userTokendataV1","signature":"c2ln"}}""",
                                payloadJson = null, plaintextHeader = false,
                            ),
                        )
                    } else {
                        // o/C34710pOm.java parses errordata with the
                        // entity-auth (identity) context, not the CDM
                        // session context: plaintext base64, no CDM wrap.
                        ok("""{"errordata":"${b64(errJson.toByteArray())}","signature":""}""")
                    }
                }
            }
        }
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = loginConfig,
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val failure = assertFailsWith<IllegalStateException> {
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("MSL_MASTERTOKEN_EXPIRED"), failure.message)
        assertTrue(failure.message!!.contains("master token expired"), failure.message)
        assertTrue(crypto.closedSessions.isNotEmpty(), "error exit must close CDM")
    }
    }

    @Test
    fun resolves_licence_bytes_only_fails_with_session_binding_reason() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(
            crypto,
            """{"result":[{"movieId":801001,"licenseResponseBase64":"AQIDBA=="}]}""",
        )
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = loginConfig,
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture },
            widevineCrypto = crypto,
        )
        val failure = assertFailsWith<IllegalStateException> {
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("licenseResponseBase64"), failure.message)
    }
    }

    @Test
    fun playback_challenge_uses_int_session_counter_and_xid_based_license_type() { runBlocking {
        fun playbackPayloadText(crypto: FakeWidevineCrypto, bridge: RecordingBridge): String {
            val chunk = chunksOf(crypto, bridge.bodies[2]).single()
            return unb64(chunk.getValue("data").jsonPrimitive.content).toString(Charsets.UTF_8)
        }
        // No xid configured: int counter, limited licence, no xid field.
        val crypto = fakeCrypto()
        val bridge = mslBridge(
            crypto, """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/n.mpd"}]}""",
        )
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = loginConfig,
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        val payload = playbackPayloadText(crypto, bridge)
        assertTrue(payload.contains("\"drmSessionId\":1"), payload)
        assertTrue(!payload.contains("\"drmSessionId\":\""), payload)
        assertTrue(payload.contains("\"licenseType\":\"limited\""), payload)
        assertTrue(!payload.contains("\"xid\""), payload)
        // Xid configured: standard licence with the xid alongside.
        val crypto2 = fakeCrypto()
        val bridge2 = mslBridge(
            crypto2, """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/n.mpd"}]}""",
        )
        val xidConfig = loginConfig.dropLast(1) + ""","xid":"xid-123"}"""
        val provider2 = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = xidConfig,
            network = bridge2, titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto2,
        )
        provider2.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        val payload2 = playbackPayloadText(crypto2, bridge2)
        assertTrue(payload2.contains("\"licenseType\":\"standard\""), payload2)
        assertTrue(payload2.contains("\"xid\":\"xid-123\""), payload2)
    }
    }

    @Test
    fun playback_result_error_surfaces_display_message_and_code_fields() { runBlocking {
        val payload = """{"result":[{"movieId":801001,"error":{"code":"FAIL",""" +
            """"bladeRunnerCode":"BR_42","detail":"device limit reached",""" +
            """"displayCode":"D-7","errorDisplayMessage":"Too many devices in use",""" +
            """"errorNccpCode":"NCCP-9"}}]}"""
        val crypto = fakeCrypto()
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = loginConfig,
            network = mslBridge(crypto, payload),
            titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val failure = assertFailsWith<IllegalStateException> {
            provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("Too many devices in use"), failure.message)
        assertTrue(failure.message!!.contains("device limit reached"), failure.message)
        // FAIL code is replaced by bladeRunnerCode (o/C25453krU.java).
        assertTrue(failure.message!!.contains("BR_42"), failure.message)
        assertTrue(failure.message!!.contains("D-7"), failure.message)
        assertTrue(failure.message!!.contains("NCCP-9"), failure.message)
        assertTrue(!failure.message!!.contains("Netflix returned no stream URL"), failure.message)
    }
    }

    @Test
    fun streaming_manifest_licence_shapes_fail_with_licence_only_reason() { runBlocking {
        val payloads = listOf(
            """{"result":[{"movieId":801001,"licenses":{"primary":["AQIDBA=="]}}]}""",
            """{"result":[{"movieId":801001,"licenses":{"primary":[{"licenseResponseBase64":"AQIDBA=="}]}}]}""",
            """{"result":[{"movieId":801001,"videoTracks":[{"license":"AQIDBA=="}]}]}""",
        )
        for (payload in payloads) {
            val crypto = fakeCrypto()
            val provider = JsStreamProvider(
                manifest = manifest(), displayName = "Netflix", configJson = loginConfig,
                network = mslBridge(crypto, payload),
                titleFor = { _, _ -> "Space Show" to 2024 },
                widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
            )
            val failure = assertFailsWith<IllegalStateException> {
                provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
            }
            assertTrue(failure.message!!.contains("licence bytes"), "$payload -> ${failure.message}")
            assertTrue(failure.message!!.contains("no playable stream URL"), "$payload -> ${failure.message}")
            assertTrue(!failure.message!!.contains("Netflix returned no stream URL"), "$payload -> ${failure.message}")
        }
    }
    }

    // ---------- LOOP7 user journeys (stubbed CDM + network) ----------

    private val renewedUserTokendata: String
        get() = b64("""{"renewalwindow":9999999999,"expiration":9999999999,"mtserialnumber":1,"serialnumber":2}""".toByteArray())

    private val renewedTokendata: String
        get() = b64("""{"renewalwindow":9999999999,"expiration":9999999999,"sequencenumber":2,"serialnumber":1}""".toByteArray())

    /** Handshake -> userauth -> playback; playback renews the master token. */
    private fun journeyBridge(
        crypto: FakeWidevineCrypto,
        playbackPayload: () -> String,
    ) = RecordingBridge { body ->
        val objs = splitObjects(body)
        val first = objs.first()
        when {
            first.containsKey("entityauthdata") -> ok(
                mslResponse(crypto, handshakeHeaderJson(), payloadJson = null, plaintextHeader = true),
            )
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
                            """{"useridtoken":{"tokendata":"$userTokendataV1","signature":"c2ln"}}""",
                            payloadJson = null, plaintextHeader = false,
                        ),
                    )
                } else {
                    val (hdata, hsig) = encryptEnvelope(crypto, "{}".toByteArray())
                    val headerPart = """{"mastertoken":{"tokendata":"$renewedTokendata","signature":"c2ln"},""" +
                        """"headerdata":"$hdata","signature":"$hsig"}"""
                    val chunkPlain = """{"sequencenumber":1,"messageid":1,"endofmsg":true,""" +
                        """"data":"${b64(playbackPayload().toByteArray())}"}"""
                    val (pdata, psig) = encryptEnvelope(crypto, chunkPlain.toByteArray())
                    ok(headerPart + """{"payload":"$pdata","signature":"$psig"}""")
                }
            }
        }
    }

    private fun mergedConfig(base: String, vararg overlays: Map<String, String>): String {
        val obj = json.parseToJsonElement(base).jsonObject
        val merged = obj.toMutableMap()
        for (overlay in overlays) for ((k, v) in overlay) {
            merged[k] = kotlinx.serialization.json.JsonPrimitive(v)
        }
        return JsonObject(merged).toString()
    }

    @Test
    fun journey1_triple_viewable_login_resolve_renew_signout_resolve() { runBlocking {
        val crypto = fakeCrypto()
        val saved = mutableListOf<Map<String, String>>()
        val bridge = journeyBridge(crypto) {
            """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}"""
        }
        fun provider(config: String) = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = config,
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saved += it },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        // login: handshake + userauth, CDM closed exactly once.
        val login = provider(loginConfig).login()
        assertTrue(login["masterToken"]!!.contains(masterTokendataV1), login.toString())
        assertTrue(login["userIdToken"]!!.contains(userTokendataV1), login.toString())
        assertEquals(2, bridge.bodies.size)
        assertEquals(1, crypto.closedSessions.size)
        // resolve with the host-merged login session: fresh handshake.
        var config = mergedConfig(loginConfig, login)
        val first = provider(config).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", first.streamUrl)
        assertEquals(5, bridge.bodies.size)
        assertEquals(3, crypto.closedSessions.size)
        assertTrue(
            splitObjects(bridge.bodies[2]).first().containsKey("entityauthdata"),
            "resolve must start with a fresh handshake",
        )
        // Master-token renewal mid-journey is adopted + persisted.
        assertTrue(
            saved.any { it["masterToken"]?.contains(renewedTokendata) == true },
            "renewed master token must be saved: $saved",
        )
        config = mergedConfig(config, saved.last())
        // resolve again: another fresh handshake, CDM closed again.
        val second = provider(config).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", second.streamUrl)
        assertEquals(8, bridge.bodies.size)
        assertEquals(5, crypto.closedSessions.size)
        assertTrue(splitObjects(bridge.bodies[5]).first().containsKey("entityauthdata"))
        // Sign-out (user action): session keys removed, credentials/options kept.
        val signedOut = removeConfigKeys(config, ADDON_SESSION_KEYS)
        assertTrue(!isAddonSignedIn(signedOut), signedOut)
        val signedOutObj = json.parseToJsonElement(signedOut).jsonObject
        for (key in ADDON_SESSION_KEYS) {
            assertTrue(!signedOutObj.containsKey(key), "$key must be removed by sign-out: $signedOut")
        }
        assertEquals("a@b.c", signedOutObj.getValue("username").jsonPrimitive.content)
        assertEquals("801001", signedOutObj.getValue("viewableId").jsonPrimitive.content)
        assertTrue(signedOutObj.containsKey("appKey"), signedOut)
        // Resolve after sign-out re-handshakes from credentials.
        val third = provider(signedOut).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", third.streamUrl)
        assertEquals(11, bridge.bodies.size)
        assertEquals(7, crypto.closedSessions.size)
        assertTrue(
            splitObjects(bridge.bodies[8]).first().containsKey("entityauthdata"),
            "post-sign-out resolve must re-handshake",
        )
    }
    }

    @Test
    fun journey2_no_triple_signin_refused_before_any_network() { runBlocking {
        val bridge = journeyBridge(fakeCrypto()) { """{"result":[]}""" }
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix",
            configJson = """{"username":"viewer@example.com","password":"hunter2-secret"}""",
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val failure = assertFailsWith<IllegalStateException> { provider.login() }
        val text = pluginErrorText(failure, "viewer@example.com", "hunter2-secret")
        assertTrue(text.length <= 280, "was ${text.length}: $text")
        assertTrue(!text.endsWith("…"), text)
        for (key in listOf("appId", "appKeyVersion", "appKey")) {
            assertTrue(text.contains(key), "missing $key in: $text")
        }
        assertTrue(!text.contains("hunter2-secret"), text)
        assertEquals(0, bridge.bodies.size, "refusal must happen before any MSL POST")
    }
    }

    @Test
    fun journey3_triple_no_viewable_login_ok_resolve_names_field_no_half_session() { runBlocking {
        val crypto = fakeCrypto()
        val saved = mutableListOf<Map<String, String>>()
        val bridge = journeyBridge(crypto) { """{"result":[]}""" }
        val noIdConfig = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient"}"""
        fun provider(config: String) = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = config,
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saved += it },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        // Login succeeds and returns a complete session (not a half one).
        val login = provider(noIdConfig).login()
        assertTrue(login["masterToken"]!!.isNotBlank(), login.toString())
        assertTrue(login["userIdToken"]!!.isNotBlank(), login.toString())
        assertEquals(1, crypto.closedSessions.size)
        val bodiesAfterLogin = bridge.bodies.size
        // Resolve fails naming the viewableId field; it stores no new
        // (half) session from its internal re-login and closes its CDM.
        val failure = assertFailsWith<IllegalStateException> {
            provider(noIdConfig).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("Netflix title ID (viewableId)"), failure.message)
        assertTrue(saved.isEmpty(), "failed resolve must not store a session: $saved")
        assertEquals(2, crypto.closedSessions.size)
        assertEquals(bodiesAfterLogin + 2, bridge.bodies.size)
    }
    }

    @Test
    fun journey4_licence_bytes_only_named_unplayable_and_session_persisted_for_retry() { runBlocking {
        val crypto = fakeCrypto()
        val saved = mutableListOf<Map<String, String>>()
        var licenceOnly = true
        val bridge = journeyBridge(crypto) {
            if (licenceOnly) """{"result":[{"movieId":801001,"licenseResponseBase64":"AQIDBA=="}]}"""
            else """{"result":[{"movieId":801001,"streamUrl":"https://cdn.example/netflix.mpd"}]}"""
        }
        fun provider(config: String) = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = config,
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saved += it },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val failure = assertFailsWith<IllegalStateException> {
            provider(loginConfig).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("licenseResponseBase64"), failure.message)
        assertTrue(failure.message!!.contains("no playable stream URL"), failure.message)
        assertEquals(2, crypto.closedSessions.size)
        // The (renewed) session from this journey is persisted, so a
        // retry starts from the saved session state, not a blank slate.
        assertTrue(
            saved.any { it["masterToken"]?.contains(renewedTokendata) == true },
            "licence failure must still persist the renewed session: $saved",
        )
        licenceOnly = false
        val config = mergedConfig(loginConfig, saved.last())
        val retry = provider(config).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", retry.streamUrl)
    }
    }

    @Test
    fun journey5_wrong_password_userauth_errordata_verbatim_cdm_closed() { runBlocking {
        val crypto = fakeCrypto()
        val errJson = """{"errorcode":"USERAUTH_INVALID_PASSWORD","errormsg":"Invalid password for this account","internalcode":5007}"""
        val bridge = RecordingBridge { body ->
            val objs = splitObjects(body)
            val first = objs.first()
            if (first.containsKey("entityauthdata")) {
                ok(mslResponse(crypto, handshakeHeaderJson(), payloadJson = null, plaintextHeader = true))
            } else {
                // Entity-auth context errordata (identity), as above.
                ok("""{"errordata":"${b64(errJson.toByteArray())}","signature":""}""")
            }
        }
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = loginConfig,
            network = bridge, titleFor = { _, _ -> "Space Show" to 2024 },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val failure = assertFailsWith<IllegalStateException> { provider.login() }
        assertTrue(failure.message!!.contains("USERAUTH_INVALID_PASSWORD"), failure.message)
        assertTrue(failure.message!!.contains("Invalid password for this account"), failure.message)
        assertTrue(failure.message!!.contains("5007"), failure.message)
        assertEquals(2, bridge.bodies.size, "handshake + userauth only, no playback call")
        assertEquals(1, crypto.closedSessions.size)
    }
    }

    @Test
    fun probe_with_stored_session_is_presence_only() { runBlocking {
        val tokenData = b64("""{"expiration":9999999999,"renewalwindow":9999999999}""".toByteArray())
        val master = "{\"tokendata\":\"" + tokenData + "\",\"signature\":\"c2ln\"}"
        val config = "{\"masterToken\":\"" + master.replace("\"", "\\\"") + "\",\"userIdToken\":\"dXQ=\"," +
            "\"appKey\":\"dGVzdC1hcHAta2V5\",\"appId\":\"com.example.app\",\"appKeyVersion\":\"1\"}"
        val bridge = RecordingBridge { FetchResult(status = 500, bytes = ByteArray(0)) }
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = config,
            network = bridge,
            widevineKeyRequest = { widevineFixture },
            widevineCrypto = fakeCrypto(),
        )
        val result = provider.probe()
        assertTrue(result.ok, result.detail)
        assertEquals("session", result.stage)
        assertTrue(bridge.bodies.isEmpty(), "valid-token fast path must make no network call")
    }
    }

    @Test
    fun probe_with_valid_token_but_missing_app_key_names_each_missing_key() { runBlocking {
        val tokenData = b64("""{"expiration":9999999999,"renewalwindow":9999999999}""".toByteArray())
        val master = "{\"tokendata\":\"" + tokenData + "\",\"signature\":\"c2ln\"}"
        val full = mapOf(
            "appKey" to "dGVzdC1hcHAta2V5",
            "appId" to "com.example.app",
            "appKeyVersion" to "1",
        )
        for (omitted in full.keys) {
            val bridge = RecordingBridge { ok("{}") }
            val config = buildJsonObject {
                put("masterToken", master)
                for ((key, value) in full) if (key != omitted) put(key, value)
            }.toString()
            val provider = JsStreamProvider(
                manifest = manifest(), displayName = "Netflix", configJson = config,
                network = bridge,
                widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
            )
            val result = provider.probe()
            assertEquals(false, result.ok, omitted)
            assertEquals("config", result.stage, omitted)
            assertTrue(result.detail.contains(omitted), result.detail)
            for ((_, value) in full) {
                assertTrue(!result.detail.contains(value), "detail must never carry values: ${result.detail}")
            }
            assertTrue(bridge.bodies.isEmpty(), "config probe must not use network: $omitted")
        }
        // All three missing names all three keys.
        val bridge = RecordingBridge { ok("{}") }
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix",
            configJson = buildJsonObject { put("masterToken", master) }.toString(),
            network = bridge,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val result = provider.probe()
        assertEquals(false, result.ok)
        assertEquals("config", result.stage)
        for (key in full.keys) assertTrue(result.detail.contains(key), result.detail)
        assertTrue(bridge.bodies.isEmpty())
    }
    }

    private val probeLoginConfig =
        """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5","appId":"com.netflix.mediaclient",""" +
            """"appId":"com.netflix.mediaclient","appKeyVersion":"1",""" +
            """"viewableId":"801001","deviceManufacturer":"Google","deviceModel":"Pixel 9 Pro XL"}"""

    @Test
    fun probe_without_valid_token_attempts_one_login_and_persists_session() { runBlocking {
        val crypto = fakeCrypto()
        val bridge = mslBridge(crypto, """{"result":[]}""")
        val saved = mutableListOf<Map<String, String>>()
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = probeLoginConfig,
            network = bridge, onSaveConfig = { saved += it },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val result = provider.probe()
        assertTrue(result.ok, result.detail)
        assertEquals("login", result.stage)
        // One login only: handshake + user auth, no playback call.
        assertEquals(2, bridge.bodies.size)
        // Host persists the session carried on the probe result.
        assertTrue(saved.any { it["masterToken"]?.contains(masterTokendataV1) == true }, saved.toString())
    }
    }

    @Test
    fun probe_with_expired_token_and_credentials_attempts_login() { runBlocking {
        val expiredData = b64("""{"renewalwindow":1,"expiration":1}""".toByteArray())
        val expiredMaster = "{\"tokendata\":\"$expiredData\",\"signature\":\"c2ln\"}"
        val config = buildJsonObject {
            for ((k, v) in json.parseToJsonElement(probeLoginConfig).jsonObject) put(k, v)
            put("masterToken", expiredMaster)
        }.toString()
        val crypto = fakeCrypto()
        val bridge = mslBridge(crypto, """{"result":[]}""")
        val saved = mutableListOf<Map<String, String>>()
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = config,
            network = bridge, onSaveConfig = { saved += it },
            widevineKeyRequest = { widevineFixture }, widevineCrypto = crypto,
        )
        val result = provider.probe()
        assertTrue(result.ok, result.detail)
        assertEquals("login", result.stage)
        assertEquals(2, bridge.bodies.size)
        assertTrue(saved.any { it.containsKey("masterToken") }, saved.toString())
    }
    }

    @Test
    fun probe_login_failure_returns_login_error_text_verbatim() { runBlocking {
        val bridge = RecordingBridge {
            FetchResult(status = 500, bytes = "MSL entity auth rejected: bad apphmac".toByteArray())
        }
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix", configJson = probeLoginConfig,
            network = bridge,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val result = provider.probe()
        assertEquals(false, result.ok)
        assertEquals("login", result.stage)
        assertTrue(result.detail.contains("MSL entity auth rejected: bad apphmac"), result.detail)
        assertEquals(1, bridge.bodies.size, "exactly one login attempt")
    }
    }

    @Test
    fun probe_with_credentials_but_missing_app_key_fails_at_config_without_network() { runBlocking {
        val bridge = RecordingBridge { ok("{}") }
        val provider = JsStreamProvider(
            manifest = manifest(), displayName = "Netflix",
            configJson = """{"username":"a@b.c","password":"pw","appKey":"dGVzdC1hcHAta2V5"}""",
            network = bridge,
            widevineKeyRequest = { widevineFixture }, widevineCrypto = fakeCrypto(),
        )
        val result = provider.probe()
        assertEquals(false, result.ok)
        assertEquals("config", result.stage)
        assertTrue(result.detail.contains("appId"), result.detail)
        assertTrue(result.detail.contains("appKeyVersion"), result.detail)
        assertTrue(bridge.bodies.isEmpty())
    }
    }

    @Test
    fun probe_with_malformed_master_token_reports_corrupt_session() { runBlocking {
        for (garbage in listOf("not-json-at-all", "12345", "{\"tokendata\":\"!!!\"}")) {
            val bridge = RecordingBridge { ok("{}") }
            val escaped = garbage.replace("\\", "\\\\").replace("\"", "\\\"")
            val provider = JsStreamProvider(
                manifest = manifest(),
                displayName = "Netflix",
                configJson = "{\"masterToken\":\"$escaped\"}",
                network = bridge,
                widevineKeyRequest = { widevineFixture },
                widevineCrypto = fakeCrypto(),
            )
            val result = provider.probe()
            assertEquals(false, result.ok, garbage)
            assertEquals("session", result.stage, garbage)
            assertTrue(result.detail.contains("corrupt"), result.detail)
            assertTrue(result.detail.contains("sign in again"), result.detail)
            assertTrue(bridge.bodies.isEmpty(), "malformed probe must not use network: $garbage")
        }
    }
    }

    @Test
    fun probe_without_session_fails_at_session_stage() { runBlocking {
        val provider = JsStreamProvider(
            manifest = manifest(),
            displayName = "Netflix",
            configJson = "{}",
            network = object : NetworkBridge {
                override suspend fun fetch(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                ): FetchResult = FetchResult(status = 500, bytes = ByteArray(0))
            },
        )
        val result = provider.probe()
        assertEquals(false, result.ok)
        assertEquals("session", result.stage)
    }
    }

}
