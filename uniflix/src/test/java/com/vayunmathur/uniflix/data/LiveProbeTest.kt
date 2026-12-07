package com.vayunmathur.uniflix.data

import org.junit.Assume
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Anonymous (no-credential) live verification probes for the four maintained
 * plugins. These convert audit items marked "unverifiable from decompiled
 * code" into observed facts. They never send a real username/password: the
 * only credential-shaped call is Max `/login` with an explicitly EMPTY
 * username/password body, sent to observe the server error shape.
 *
 * The probes are OFF by default so the normal unit-test suite stays hermetic:
 *
 *   UNIFLIX_LIVE_PROBE=1 ./gradlew :uniflix:testDevUnitTest --tests "*LiveProbeTest*"
 *
 * Proxy resolution order: `UNIFLIX_LIVE_PROXY` env, JVM proxy system
 * properties (the repo's JAVA_TOOL_OPTIONS sets them), `https_proxy` /
 * `http_proxy` env, then direct. Every result is printed as one
 * `LIVE-PROBE` line and appended to `build/live-probe-results.txt`.
 * Transport failures (timeouts, resets, TLS errors) are recorded as
 * `TRANSPORT_ERROR` — on a CDN-filtered egress that is NOT evidence about
 * the endpoint; only a real HTTP status/body is.
 *
 * The plugin-shaped Max chain and the Paramount anonymous-session-token
 * probe record key shapes only: anon/labs/session token and HMAC key
 * values are never printed or written to the results file.
 */
class LiveProbeTest {
    // ---------- minimal JSON (unit-test classpath has no safe JSON lib) ----------

    private class JsonParser(
        private val s: String,
    ) {
        private var i = 0

        fun parse(): Any? {
            ws()
            return value()
        }

        private fun ws() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun value(): Any? {
            ws()
            if (i >= s.length) return null
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> {
                    lit("true")
                    true
                }
                'f' -> {
                    lit("false")
                    false
                }
                'n' -> {
                    lit("null")
                    null
                }
                else -> num()
            }
        }

        private fun lit(w: String) {
            if (s.regionMatches(i, w, 0, w.length)) i += w.length
        }

        private fun obj(): Map<String, Any?> {
            val m = linkedMapOf<String, Any?>()
            i++ // {
            ws()
            if (i < s.length && s[i] == '}') {
                i++
                return m
            }
            while (i < s.length) {
                ws()
                val k = str()
                ws()
                if (i < s.length && s[i] == ':') i++
                m[k] = value()
                ws()
                if (i < s.length && s[i] == ',') {
                    i++
                    continue
                }
                if (i < s.length && s[i] == '}') {
                    i++
                }
                break
            }
            return m
        }

        private fun arr(): List<Any?> {
            val l = mutableListOf<Any?>()
            i++ // [
            ws()
            if (i < s.length && s[i] == ']') {
                i++
                return l
            }
            while (i < s.length) {
                l += value()
                ws()
                if (i < s.length && s[i] == ',') {
                    i++
                    continue
                }
                if (i < s.length && s[i] == ']') {
                    i++
                }
                break
            }
            return l
        }

        private fun str(): String {
            val b = StringBuilder()
            i++ // opening quote
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') break
                if (c == '\\' && i < s.length) {
                    when (val e = s[i++]) {
                        'n' -> b.append('\n')
                        't' -> b.append('\t')
                        'r' -> b.append('\r')
                        'u' -> {
                            if (i + 4 <= s.length) {
                                b.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                        }
                        else -> b.append(e)
                    }
                } else {
                    b.append(c)
                }
            }
            return b.toString()
        }

        private fun num(): Any {
            val start = i
            while (i < s.length && s[i] in "-+0123456789.eE") i++
            val txt = s.substring(start, i)
            return txt.toDoubleOrNull() ?: txt
        }
    }

    private fun parseJson(text: String): Any? =
        try {
            JsonParser(text).parse()
        } catch (e: Exception) {
            null
        }

    @Suppress("UNCHECKED_CAST")
    private fun Any?.asObj(): Map<String, Any?> = this as? Map<String, Any?> ?: emptyMap()

    @Suppress("UNCHECKED_CAST")
    private fun Any?.asArr(): List<Any?> = this as? List<Any?> ?: emptyList()

    private fun keyShape(v: Any?): String =
        when (v) {
            is Map<*, *> ->
                v.keys
                    .map { it.toString() }
                    .sorted()
                    .joinToString(prefix = "{", postfix = "}")
            is List<*> -> "array(size=${v.size})"
            null -> "null"
            else -> v.javaClass.simpleName
        }

    // ---------- HTTP (proxy-aware, graceful on filtered egress) ----------

    private data class HttpResult(
        val status: Int?,
        val text: String,
        val transportError: String?,
    )

    private fun resolveProxy(): Proxy {
        val candidates =
            listOf(
                System.getenv("UNIFLIX_LIVE_PROXY"),
                System.getProperty("https.proxyHost")?.let { h ->
                    "http://$h:${System.getProperty("https.proxyPort") ?: "8080"}"
                },
                System.getenv("https_proxy"),
                System.getenv("HTTPS_PROXY"),
                System.getenv("http_proxy"),
                System.getenv("HTTP_PROXY"),
            )
        for (raw in candidates) {
            if (raw.isNullOrBlank()) continue
            try {
                val uri = URI(raw.trim())
                val host = uri.host ?: continue
                val port = if (uri.port > 0) uri.port else 8080
                return Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port))
            } catch (e: Exception) {
                // try next candidate
            }
        }
        return Proxy.NO_PROXY
    }

    private fun http(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
    ): HttpResult {
        var conn: HttpURLConnection? = null
        return try {
            conn =
                (URI(url).toURL().openConnection(resolveProxy()) as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 20_000
                    readTimeout = 20_000
                    instanceFollowRedirects = true
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                    if (body != null) {
                        doOutput = true
                        outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.readBytes()?.toString(Charsets.UTF_8) ?: ""
            HttpResult(status, text.take(400_000), null)
        } catch (e: Exception) {
            HttpResult(null, "", "${e.javaClass.simpleName}: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    // ---------- reporting ----------

    private val reportFile = File("build/live-probe-results.txt")

    private fun record(
        service: String,
        endpoint: String,
        outcome: String,
        detail: String,
    ) {
        val line = "LIVE-PROBE service=$service endpoint=$endpoint outcome=$outcome detail=$detail"
        println(line)
        try {
            reportFile.parentFile?.mkdirs()
            reportFile.appendText(line + "\n")
        } catch (e: Exception) {
            // reporting must never fail a probe
        }
    }

    private fun outcomeOf(r: HttpResult): String =
        when {
            r.transportError != null -> "TRANSPORT_ERROR(filtered-or-offline?)"
            else -> "HTTP_${r.status}"
        }

    private fun requireLive() {
        val on =
            System.getenv("UNIFLIX_LIVE_PROBE") == "1" ||
                System.getProperty("uniflix.liveProbe") == "true"
        Assume.assumeTrue("set UNIFLIX_LIVE_PROBE=1 to run anonymous live probes", on)
    }

    // ---------- Paramount+ ----------

    private val pplusBase = "https://www.paramountplus.com"
    private val pplusUa =
        "Dalvik/2.1.0 (Linux; U; Android 17; Pixel 9 Pro XL Build/CP4A.261105.040.A1) " +
            "androidphone/17.5.0"

    private fun atToken(): String {
        val keyHex = "302a6a0d70a7e9b967f91d39fef3e387816e3095925ae4537bce96063311f9c5"
        val key =
            ByteArray(keyHex.length / 2) {
                keyHex.substring(it * 2, it * 2 + 2).toInt(16).toByte()
            }
        val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
        // FIXTURE RELATIVE-TIME EXCEPTION: a live `at` token must carry server-current time.
        val plain = "${System.currentTimeMillis()}|6cba3247567fb390".toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val ct = cipher.doFinal(plain)
        return Base64.getEncoder().encodeToString(byteArrayOf(0, 16) + iv + ct)
    }

    private fun withAt(url: String): String {
        val sep = if ("?" in url) "&" else "?"
        return url + sep + "at=" + URLEncoder.encode(atToken(), "UTF-8")
    }

    @Test
    fun paramount_ip_and_search_anonymous() {
        requireLive()
        val headers = mapOf("Accept" to "application/json", "User-Agent" to pplusUa)

        val ipNoAt = http("$pplusBase/apps/user/ip.json", headers = headers)
        val ipObj = parseJson(ipNoAt.text).asObj()
        record(
            "paramount",
            "GET /apps/user/ip.json (no at)",
            outcomeOf(ipNoAt),
            "keys=${keyShape(ipObj)} success=${ipObj["success"]} region=${ipObj["region"]} " +
                "ipPresent=${ipObj["ip"] != null} excerpt=${ipNoAt.text.take(160)}",
        )
        val ipAt = http(withAt("$pplusBase/apps/user/ip.json"), headers = headers)
        val ipAtObj = parseJson(ipAt.text).asObj()
        record(
            "paramount",
            "GET /apps/user/ip.json (with at)",
            outcomeOf(ipAt),
            "keys=${keyShape(ipAtObj)} success=${ipAtObj["success"]} region=${ipAtObj["region"]}",
        )

        val searchUrl = "$pplusBase/apps-api/v3.0/androidphone/contentsearch/search.json?term=Star%20Trek"
        val noAt = http(searchUrl, headers = headers)
        record(
            "paramount",
            "GET contentsearch/search.json (no at)",
            outcomeOf(noAt),
            "bodyBytes=${noAt.text.length} excerpt=${noAt.text.take(160)}",
        )
        val withAtR = http(withAt(searchUrl), headers = headers)
        val searchObj = parseJson(withAtR.text).asObj()
        val terms = searchObj["terms"].asArr()
        val termTypes = terms.groupingBy { it.asObj()["term_type"] }.eachCount()
        val first = terms.firstOrNull().asObj()
        record(
            "paramount",
            "GET contentsearch/search.json (with at, anonymous, no cookie)",
            outcomeOf(withAtR),
            "keys=${keyShape(searchObj)} terms=${terms.size} termTypes=$termTypes " +
                "firstTermKeys=${keyShape(first)} firstShowId=${first["show_id"]} " +
                "firstMovieContentId=${first["movie_content_id"]}",
        )
        val contentUrl = "$pplusBase/apps-api/v3.0/androidphone/content/contentsearch/search.json?term=Star%20Trek"
        val contentR = http(withAt(contentUrl), headers = headers)
        record(
            "paramount",
            "GET {content}=/content variant (with at)",
            outcomeOf(contentR),
            "excerpt=${contentR.text.take(220)}",
        )
        assertTrue(ipNoAt.transportError != null || ipNoAt.status != null)
    }

    @Test
    fun paramount_topaz_anonymous() {
        requireLive()
        val headers =
            mapOf(
                "Content-Type" to "application/json",
                "Accept" to "application/json",
                "User-Agent" to pplusUa,
            )
        val body =
            """{"playbackInfoRequest":{"contentId":"61456549","platform":"androidphone",""" +
                """"version":"17.5.0","model":"Pixel 9 Pro XL","firmwareVersion":"17",""" +
                """"drmLevel":["widevine:L1"],"videoSupport":["h264","h265"],"audioSupport":["aac"]},""" +
                """"clientSettings":{"deviceId":"00000000-0000-0000-0000-000000000000",""" +
                """"userAgent":"$pplusUa","deviceLanguage":"en-US","selectedLanguage":"en-US",""" +
                """"domain":"paramountplus.com"},"supplemental":{"platformType":"androidphone","streamType":"vod"}}"""
        val url = "$pplusBase/apps-api/v3.4/androidphone/irdeto-control/session-token.json"
        val noAt = http(url, "POST", headers, body)
        record(
            "paramount",
            "POST irdeto-control/session-token.json (no at, no cookie)",
            outcomeOf(noAt),
            "bodyBytes=${noAt.text.length} excerpt=${noAt.text.take(200)}",
        )
        val withAtR = http(withAt(url), "POST", headers, body)
        val j = parseJson(withAtR.text).asObj()
        record(
            "paramount",
            "POST irdeto-control/session-token.json (with at, anonymous, no cookie)",
            outcomeOf(withAtR),
            "keys=${keyShape(j)} success=${j["success"]} isLoggedIn=${j["isLoggedIn"]} " +
                "errors=${j["errors"]} message=${j["message"]} invalidIp=${j["invalidIp"]} " +
                "excerpt=${withAtR.text.take(300)}",
        )
        assertTrue(withAtR.transportError != null || withAtR.status != null)
    }

    // ---------- Max ----------

    private val bolt = "https://default.any-any.prd.api.discomax.com"
    private val labsProject = "d8665e86-8706-415d-8d84-d55ceddccfb5"

    private fun hmacSha256(
        key: ByteArray,
        msg: ByteArray,
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(msg)
    }

    private fun hexNoPad(bytes: ByteArray): String {
        val s = bytes.joinToString("") { "%02x".format(it) }.trimStart('0')
        return s.ifEmpty { "0" }
    }

    @Test
    fun max_labs_and_empty_login_anonymous() {
        requireLive()
        val labs =
            http(
                "$bolt/labs/api/v1/sessions/feature-flags/decisions",
                "POST",
                mapOf("Content-Type" to "application/json"),
                """{"projectId":"$labsProject"}""",
            )
        val labsObj = parseJson(labs.text).asObj()
        val flag = labsObj["config-hmac"].asObj()
        val confRaw = flag["config"]
        val conf =
            when (confRaw) {
                is String -> parseJson(confRaw).asObj()
                else -> confRaw.asObj()
            }
        val keyB64 = conf["key"] as? String ?: ""
        val keyDecodedLen =
            try {
                Base64.getDecoder().decode(keyB64).size
            } catch (e: Exception) {
                -1
            }
        record(
            "max",
            "POST /labs/api/v1/sessions/feature-flags/decisions (unsigned)",
            outcomeOf(labs),
            "topKeys=${keyShape(labsObj)} configHmacPresent=${labsObj.containsKey("config-hmac")} " +
                "flagKeys=${keyShape(flag)} confIdPresent=${conf["id"] != null} " +
                "confKeyPresent=${keyB64.isNotEmpty()} confKeyB64Len=${keyB64.length} " +
                "confKeyDecodedLen=$keyDecodedLen excerpt=${labs.text.take(220)}",
        )

        val emptyBody = """{"credentials":{"username":"","password":""}}"""
        val unsigned =
            http(
                "$bolt/login",
                "POST",
                mapOf("Content-Type" to "application/json", "x-gisdk-auth-token-req" to "true"),
                emptyBody,
            )
        record(
            "max",
            "POST /login EMPTY-credential body (unsigned, no real credential)",
            outcomeOf(unsigned),
            "excerpt=${unsigned.text.take(300)}",
        )

        if (conf["id"] != null && keyB64.isNotEmpty()) {
            val secretText =
                try {
                    String(Base64.getDecoder().decode(keyB64), Charsets.UTF_8)
                } catch (e: Exception) {
                    ""
                }
            // FIXTURE RELATIVE-TIME EXCEPTION: Bolt HMAC signing needs server-current time.
            val ts = (System.currentTimeMillis() / 1000).toString()
            val sig =
                hexNoPad(
                    hmacSha256(
                        secretText.toByteArray(Charsets.UTF_8),
                        "$ts:POST:/login:$emptyBody".toByteArray(Charsets.UTF_8),
                    ),
                )
            val signed =
                http(
                    "$bolt/login",
                    "POST",
                    mapOf(
                        "Content-Type" to "application/json",
                        "x-gisdk-auth-token-req" to "true",
                        "x-disco-client-id" to "${conf["id"]}:$ts:$sig",
                    ),
                    emptyBody,
                )
            val sj = parseJson(signed.text).asObj()
            val errs = sj["errors"].asArr()
            val e0 = errs.firstOrNull().asObj()
            record(
                "max",
                "POST /login EMPTY-credential body (labs-signed, no real credential)",
                outcomeOf(signed),
                "keys=${keyShape(sj)} errorCode=${e0["code"]} errorDetail=${e0["detail"]} " +
                    "errorStatus=${e0["status"]} excerpt=${signed.text.take(300)}",
            )
        } else {
            record(
                "max",
                "POST /login signed-empty",
                "SKIPPED",
                "labs config-hmac unavailable (see labs outcome above); unsigned result is the record",
            )
        }
        assertTrue(labs.transportError != null || labs.status != null)
    }

    // ---------- Disney+ ----------

    private val bootstrapUrl =
        "https://client-sdk-configs.bamgrid.com/bam-sdk/v7.0/" +
            "disney-svod-3d9324fc/android/v27.0.0/google/handset/prod.json"

    @Test
    fun disney_bootstrap_and_siteconfig_anonymous() {
        requireLive()
        val boot = http(bootstrapUrl, headers = mapOf("Accept" to "application/json"))
        val doc = parseJson(boot.text).asObj()
        val services = doc["services"].asObj()
        record(
            "disney",
            "GET bam-sdk bootstrap config (anonymous)",
            outcomeOf(boot),
            "topKeys=${keyShape(doc)} bytes=${boot.text.length} services=${services.keys.sorted()} " +
                "commonValues=${doc["commonValues"]}",
        )
        for (svc in listOf("explore", "content", "media", "drm", "orchestration", "federatedGraph", "token")) {
            val eps = services[svc].asObj()["client"].asObj()["endpoints"].asObj()
            val wanted =
                when (svc) {
                    "explore" -> listOf("search")
                    "content" -> listOf("getSearchResults", "getDmcSeasons", "getDmcEpisodes", "getDmcSeries", "search")
                    "media" -> listOf("mediaPayload")
                    "drm" -> listOf("widevineLicense", "widevineCapability")
                    else -> eps.keys.sorted()
                }
            for (k in wanted) {
                val ep = eps[k].asObj()
                if (ep.isEmpty()) continue
                record(
                    "disney",
                    "bootstrap $svc.$k",
                    outcomeOf(boot),
                    "method=${ep["method"]} href=${ep["href"]} headerKeys=${ep["headers"].asObj().keys.sorted()}",
                )
            }
        }
        val mediaExtras = services["media"].asObj()["extras"].asObj()
        record(
            "disney",
            "bootstrap media extras",
            outcomeOf(boot),
            "playbackEncryptionDefault=${mediaExtras["playbackEncryptionDefault"]} " +
                "mediaQualityDefault=${mediaExtras["mediaQualityDefault"]}",
        )

        // Percent-encode (not form-encode): GraphQL in a query string needs
        // %20 for spaces, matching the plugin's encodeURIComponent.
        fun pct(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        val siteQuery =
            pct(
                "query getSiteConfig(\$input: GetSiteConfigInput!) { getSiteConfig(input: \$input) " +
                    "{ security { reCAPTCHA { enabled siteKey } } } }",
            )
        val siteVars = pct("""{"input":{"countryCode":"US"}}""")
        val siteUrl = "https://login.disney.com/api/graphql/?query=$siteQuery&variables=$siteVars"
        val baseSiteHeaders =
            mapOf(
                "Content-Type" to "application/json",
                "x-apollo-operation-name" to "getSiteConfig",
                "x-disney-identity-client-id" to "DTCI-DPLUS-PHONE-G.AND",
            )
        val site = http(siteUrl, headers = baseSiteHeaders)
        val siteObj = parseJson(site.text).asObj()
        val rc =
            siteObj["data"]
                .asObj()["getSiteConfig"]
                .asObj()["security"]
                .asObj()["reCAPTCHA"]
                .asObj()
        record(
            "disney",
            "GET login site-config getSiteConfig(US) (anonymous)",
            outcomeOf(site),
            "keys=${keyShape(siteObj)} reCaptchaEnabled=${rc["enabled"]} " +
                "siteKeyPresent=${rc["siteKey"] != null} excerpt=${site.text.take(220)}",
        )
        // The plugin also sends x-disney-identity-language-preference; record
        // that variant separately — the two disagree live.
        val siteLang =
            http(
                siteUrl,
                headers = baseSiteHeaders + ("x-disney-identity-language-preference" to "en_US"),
            )
        record(
            "disney",
            "GET login site-config with language-preference header (as plugin sends)",
            outcomeOf(siteLang),
            "excerpt=${siteLang.text.take(260)}",
        )
        val jgc =
            http(
                "https://global.edge.bamgrid.com/jgc/v8/client/DTCI-DISNEYPLUS.GC.AND-PROD/",
                headers = mapOf("Accept" to "application/json"),
            )
        record(
            "disney",
            "GET jgc config (anonymous, apiKey hunt)",
            outcomeOf(jgc),
            "bytes=${jgc.text.length} containsApiKeyField=${jgc.text.contains("apiKey")} " +
                "excerpt=${jgc.text.take(200)}",
        )
        assertTrue(boot.transportError != null || boot.status != null)
    }

    // ---------- Round-3 proven anonymous chains (graceful when egress is blocked) ----------

    @Test
    fun max_anonToken_thenLabs_shape() {
        requireLive()
        val anon = http("$bolt/v2_token?realm=bolt", headers = mapOf("Accept" to "application/json"))
        val anonObj = parseJson(anon.text).asObj()
        val anonToken = anonObj["data"].asObj()["attributes"].asObj()["token"]
        record(
            "max",
            "GET /v2_token?realm=bolt (anonymous) -> labs chain",
            outcomeOf(anon),
            "keys=${keyShape(anonObj)} anonTokenPresent=${anonToken != null} excerpt=${anon.text.take(200)}",
        )
        if (anon.transportError != null || anonToken == null) {
            record("max", "labs 200 shape assertion", "SKIPPED", "egress blocked or no anon token; not evidence about the endpoint")
            return
        }
        val labs = http(
            "$bolt/labs/api/v1/sessions/feature-flags/decisions",
            method = "POST",
            headers = mapOf(
                "Authorization" to "Bearer $anonToken",
                "Content-Type" to "application/json",
                "x-disco-params" to "realm=bolt,bid=beam,features=ar,rr",
            ),
            body = """{"projectId":"$labsProject"}""",
        )
        val labsObj = parseJson(labs.text).asObj()
        record(
            "max",
            "POST labs decisions with anon token (200 shape)",
            outcomeOf(labs),
            "keys=${keyShape(labsObj)} excerpt=${labs.text.take(240)}",
        )
        if (labs.transportError != null) {
            record("max", "labs 200 shape assertion", "SKIPPED", "transport error on labs call")
            return
        }
        if (labs.status == 200) {
            assertTrue(
                labsObj.containsKey("config-hmac") || labsObj.isNotEmpty(),
                "labs 200 shape: ${labs.text.take(240)}",
            )
        }
    }

    @Test
    fun disney_enUS_siteConfig_dataNonNull() {
        requireLive()
        fun pct(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        val siteQuery = pct(
            "query getSiteConfig(\$input: GetSiteConfigInput!) { getSiteConfig(input: \$input) " +
                "{ security { reCAPTCHA { enabled siteKey } } } }",
        )
        val siteVars = pct("""{"input":{"countryCode":"US"}}""")
        val siteUrl = "https://login.disney.com/api/graphql/?query=$siteQuery&variables=$siteVars"
        val site = http(
            siteUrl,
            headers = mapOf(
                "Content-Type" to "application/json",
                "x-apollo-operation-name" to "getSiteConfig",
                "x-disney-identity-client-id" to "DTCI-DPLUS-PHONE-G.AND",
                "x-disney-identity-language-preference" to "en-US",
            ),
        )
        val siteObj = parseJson(site.text).asObj()
        record(
            "disney",
            "GET login site-config en-US (data non-null chain)",
            outcomeOf(site),
            "keys=${keyShape(siteObj)} dataPresent=${siteObj["data"] != null} excerpt=${site.text.take(240)}",
        )
        if (site.transportError != null) {
            record("disney", "site-config data assertion", "SKIPPED", "egress blocked; not evidence about the endpoint")
            return
        }
        if (site.status == 200) {
            assertTrue(siteObj["data"] != null, "en-US site-config data was null: ${site.text.take(240)}")
        }
    }

    @Test
    fun paramount_topaz_post_v34_authShape() {
        requireLive()
        val headers = mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json",
            "User-Agent" to pplusUa,
        )
        val body =
            """{"playbackInfoRequest":{"contentId":"61456549","platform":"androidphone",""" +
                """"version":"17.5.0","model":"Pixel 9 Pro XL","firmwareVersion":"17",""" +
                """"drmLevel":["widevine:L1"],"videoSupport":["h264","h265"],"audioSupport":["aac"]},""" +
                """"clientSettings":{"deviceId":"00000000-0000-0000-0000-000000000000",""" +
                """"userAgent":"$pplusUa","deviceLanguage":"en-US","selectedLanguage":"en-US",""" +
                """"domain":"paramountplus.com"},"supplemental":{"platformType":"androidphone","streamType":"vod"}}"""
        val url = "$pplusBase/apps-api/v3.4/androidphone/irdeto-control/session-token.json"
        val r = http(withAt(url), "POST", headers, body)
        val j = parseJson(r.text).asObj()
        record(
            "paramount",
            "POST v3.4 Topaz session-token (auth shape, anonymous with at)",
            outcomeOf(r),
            "keys=${keyShape(j)} success=${j["success"]} excerpt=${r.text.take(300)}",
        )
        if (r.transportError != null) {
            record("paramount", "Topaz v3.4 shape assertion", "SKIPPED", "egress blocked; not evidence about the endpoint")
            return
        }
        assertTrue(r.status != null)
        if (r.status in 200..499) {
            assertTrue(j.isNotEmpty() || r.text.isNotBlank(), "Topaz v3.4 returned an empty body")
        }
    }

    // ---------- Round-9: plugin-shaped chains (byte-for-byte header mirror) ----------

    // Mirror of max.js guid(): 16 random bytes, hex, grouped 8-4-4-4-12.
    // SecureRandom mirrors the plugin's __urand; it is not a test fixture.
    private fun guidLike(): String {
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" +
            hex.substring(12, 16) + "-" + hex.substring(16, 20) + "-" + hex.substring(20)
    }

    // Mirror of max.js discoHeaders(c, extra) with a fresh device/fingerprint
    // pair and no session state: the GUID-derived android-id is the deviceId
    // with non-hex characters stripped, lower-cased, zero-padded to 16 chars
    // and truncated to 16, inside the interceptor's detailed device string.
    private fun discoHeaders(
        deviceId: String,
        fingerprintId: String,
        extra: Map<String, String> = emptyMap(),
    ): Map<String, String> {
        var androidId = deviceId.replace(Regex("[^0-9a-f]", RegexOption.IGNORE_CASE), "").lowercase()
        while (androidId.length < 16) androidId += "0"
        val headers =
            linkedMapOf(
                "User-Agent" to "BEAM-Android/22.1.0 (Google/Pixel 9 Pro XL)",
                "x-disco-client" to "ANDROID:17:max:22.1.0",
                "x-disco-params" to "realm=bolt,bid=beam,features=ar,rr",
                "x-wbd-time-zone" to "UTC",
                "x-device-info" to
                    "BEAM-Android/22.1.0 (Google/Pixel 9 Pro XL; ANDROID/17; " +
                    androidId.take(16) + "/b6746ddc-7bc7-471f-a16c-f6aaf0c34d26)",
                "x-fingerprint-id" to fingerprintId,
            )
        headers.putAll(extra)
        return headers
    }

    @Test
    fun max_plugin_shaped_anon_chain_bootstrap_labs() {
        requireLive()
        val deviceId = guidLike()
        val fingerprintId = guidLike()

        // Control: the bare call the round-7 gate observed failing. Kept in
        // this test so the contrast with the plugin-shaped call is recorded
        // in one run, on one egress, back to back.
        val bare = http("$bolt/v2_token?realm=bolt", headers = mapOf("Accept" to "application/json"))
        record(
            "max",
            "GET /v2_token?realm=bolt BARE (no disco headers, control)",
            outcomeOf(bare),
            "excerpt=${bare.text.take(200)}",
        )
        if (bare.transportError != null) {
            record("max", "plugin-shaped anon chain", "SKIPPED", "transport error on control call; egress blocked")
            return
        }

        // ensureAnon(c): GET /v2_token?realm=bolt with discoHeaders(c) only.
        val anon =
            http("$bolt/v2_token?realm=bolt", headers = discoHeaders(deviceId, fingerprintId))
        val anonObj = parseJson(anon.text).asObj()
        val anonData = anonObj["data"].asObj()
        val anonAttrs = anonData["attributes"].asObj()
        val anonToken = anonAttrs["token"] as? String
        record(
            "max",
            "GET /v2_token?realm=bolt plugin-shaped (discoHeaders, ensureAnon)",
            outcomeOf(anon),
            "topKeys=${keyShape(anonObj)} dataKeys=${keyShape(anonData)} " +
                "attributeKeys=${keyShape(anonAttrs)} tokenPresent=${!anonToken.isNullOrEmpty()} " +
                if (anon.status == 200) {
                    "tokenType=${anonToken?.javaClass?.simpleName}"
                } else {
                    "excerpt=${anon.text.take(200)}"
                },
        )
        if (anon.transportError != null) {
            record("max", "bootstrap + labs (plugin-shaped)", "SKIPPED", "transport error on anon token call")
            return
        }
        if (anon.status == 200) {
            assertTrue(
                !anonToken.isNullOrEmpty(),
                "plugin-shaped anon 200 carried no token: keys=${keyShape(anonAttrs)}",
            )
        }
        if (anonToken.isNullOrEmpty()) {
            record(
                "max",
                "bootstrap + labs (plugin-shaped)",
                "SKIPPED",
                "no anon token (status ${anon.status}); downstream chain cannot run",
            )
            return
        }

        // bootstrap(c, "/login") as labsKey triggers it: POST headwaiter
        // bootstrap on the any-any host, disco headers + Bearer anon token,
        // body "{}". Best-effort in the plugin: labs runs either way.
        val boot =
            http(
                "$bolt/session-context/headwaiter/v1/bootstrap",
                "POST",
                discoHeaders(
                    deviceId,
                    fingerprintId,
                    mapOf("Authorization" to "Bearer $anonToken", "Content-Type" to "application/json"),
                ),
                "{}",
            )
        val bootObj = parseJson(boot.text).asObj()
        val routing = bootObj["routing"].asObj()
        record(
            "max",
            "POST /session-context/headwaiter/v1/bootstrap plugin-shaped (anon Bearer, body {})",
            outcomeOf(boot),
            "topKeys=${keyShape(bootObj)} routingKeys=${keyShape(routing)} " +
                "homeMarket=${routing["homeMarket"]} tenant=${routing["tenant"]} " +
                if (boot.status == 200) {
                    "sessionStatePresent=${bootObj.containsKey("sessionState")}"
                } else {
                    "excerpt=${boot.text.take(200)}"
                },
        )

        // labsKey(c): POST labs decisions on the any-any host with the same
        // disco header set + Bearer anon token. Assert the config-hmac
        // id/key shape from keys only: values are never recorded.
        val labs =
            http(
                "$bolt/labs/api/v1/sessions/feature-flags/decisions",
                "POST",
                discoHeaders(
                    deviceId,
                    fingerprintId,
                    mapOf("Authorization" to "Bearer $anonToken", "Content-Type" to "application/json"),
                ),
                """{"projectId":"$labsProject"}""",
            )
        val labsObj = parseJson(labs.text).asObj()
        val flag = labsObj["config-hmac"].asObj()
        val confRaw = flag["config"]
        val conf =
            when (confRaw) {
                is String -> parseJson(confRaw).asObj()
                else -> confRaw.asObj()
            }
        val confId = conf["id"] as? String
        val confKey = conf["key"] as? String
        record(
            "max",
            "POST labs decisions plugin-shaped (anon Bearer, after bootstrap)",
            outcomeOf(labs),
            "topKeys=${keyShape(labsObj)} configHmacPresent=${labsObj.containsKey("config-hmac")} " +
                "flagKeys=${keyShape(flag)} configType=${confRaw?.javaClass?.simpleName} " +
                "configKeys=${keyShape(conf)} idPresent=${!confId.isNullOrEmpty()} " +
                "keyPresent=${!confKey.isNullOrEmpty()} " +
                if (labs.status == 200) {
                    "idType=${confId?.javaClass?.simpleName} keyType=${confKey?.javaClass?.simpleName}"
                } else {
                    "excerpt=${labs.text.take(200)}"
                },
        )
        if (labs.transportError != null) {
            record("max", "labs config-hmac shape assertion", "SKIPPED", "transport error on labs call")
            return
        }
        if (labs.status == 200) {
            assertTrue(labsObj.containsKey("config-hmac"), "labs 200 carried no config-hmac: keys=${keyShape(labsObj)}")
            assertTrue(!confId.isNullOrEmpty(), "labs config-hmac carried no id: configKeys=${keyShape(conf)}")
            assertTrue(!confKey.isNullOrEmpty(), "labs config-hmac carried no key: configKeys=${keyShape(conf)}")
        }
    }

    @Test
    fun paramount_anonymous_session_token_probe() {
        requireLive()
        // Signed-out free-content endpoint (paramountplus.js streamingUrl):
        // POST anonymous-session-token.json with the `at` token and NO
        // cookie, body mirroring the plugin's current buildBody, including
        // its ip.json lookup: ipAddress/clientRegion are sent when that
        // lookup succeeds and omitted (never fabricated) when it fails.
        // Record status + top-level keys only: a success body carries a
        // session token, which is never recorded.
        val deviceId = guidLike()
        val ipResult =
            http(
                withAt("$pplusBase/apps/user/ip.json"),
                headers = mapOf("Accept" to "application/json", "User-Agent" to pplusUa),
            )
        val ipObj = parseJson(ipResult.text).asObj()
        val ip = ipObj["ip"] as? String ?: ""
        val region = ipObj["region"] as? String ?: ""
        val ipFields =
            (if (ip.isNotEmpty()) ""","ipAddress":"$ip"""" else "") +
                (if (region.isNotEmpty()) ""","clientRegion":"$region"""" else "")
        val body =
            """{"playbackInfoRequest":{"contentId":"61456549","platform":"PP_AndroidApp",""" +
                """"version":"PP_AndroidApp 17.5.0","model":"Pixel 9 Pro XL","firmwareVersion":"17",""" +
                """"drm":"widevine","drmLevel":["L1"],"download":false,"debug":false},""" +
                """"clientSettings":{"deviceId":"$deviceId",""" +
                """"userAgent":"Paramount+/17.5.0 (com.cbs.app; build:420001043; Android SDK 37; """ +
                """mobile; Pixel 9 Pro XL)",""" +
                """"deviceLanguage":"en-US","selectedLanguage":"en-US"$ipFields},""" +
                """"supplemental":{"bundle":"com.cbs.ott","coppa":"0","continuousPlay":"0",""" +
                """"continuousPlaySession":"0","continuousPlayPreroll":"0","endCard":"false",""" +
                """"platformType":"mobile"}}"""
        val url = "$pplusBase/apps-api/v3.4/androidphone/irdeto-control/anonymous-session-token.json"
        val r =
            http(
                withAt(url),
                "POST",
                mapOf(
                    "Content-Type" to "application/json",
                    "Accept" to "application/json",
                    "User-Agent" to pplusUa,
                ),
                body,
            )
        val j = parseJson(r.text).asObj()
        record(
            "paramount",
            "POST v3.4 anonymous-session-token.json (with at, anonymous, no cookie)",
            outcomeOf(r),
            "topKeys=${keyShape(j)} success=${j["success"]} isLoggedIn=${j["isLoggedIn"]} " +
                "message=${j["message"]} errors=${j["errors"]} " +
                "streamingUrlPresent=${j["streamingUrl"] != null} lsSessionPresent=${j["ls_session"] != null} " +
                "ipIncluded=${ip.isNotEmpty()} regionIncluded=${region.isNotEmpty()} bodyBytes=${r.text.length}",
        )
        if (r.transportError != null) {
            record(
                "paramount",
                "anonymous-session-token shape assertion",
                "SKIPPED",
                "egress blocked; not evidence about the endpoint",
            )
            return
        }
        assertTrue(r.status != null)
        if (r.status in 200..499) {
            assertTrue(j.isNotEmpty() || r.text.isNotBlank(), "anonymous-session-token returned an empty body")
        }
    }

    // Disney switchProfile shape stays account-gated: no anonymous probe is
    // added for it (recorded in earlier rounds; a profile switch needs an
    // authenticated account session this probe never holds).

    // ---------- Netflix ----------

    @Test
    fun netflix_no_anonymous_probe_by_design() {
        record(
            "netflix",
            "MSL entity auth / licensedManifest",
            "SKIPPED_BY_DESIGN",
            "MSL needs Widevine CDM entity auth + ESN registration; no anonymous HTTPS probe exists",
        )
    }
}
