package com.vayunmathur.appstore.data.play

import android.util.Base64
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.Locale
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Wire-level protobuf codec tests covering every Google Play checkin and FDFE request/response
 * message, proto2 groups, PreFetch wrappers, hash decoding, and malformed-wire rejection.
 */
@RunWith(RobolectricTestRunner::class)
class PlayProtoCodecTest {
    private fun sampleProfile(): PlayDeviceProfile =
        PlayAuthData
            .fromProperties(
                email = "anon@example.org",
                authToken = "tok",
                properties =
                    Properties().apply {
                        setProperty(
                            "Build.FINGERPRINT",
                            "google/tegu/tegu:15/BD4A.250405.003/13238919:user/release-keys",
                        )
                        setProperty("Build.HARDWARE", "tegu")
                        setProperty("Build.BRAND", "google")
                        setProperty("Build.RADIO", "g5300t")
                        setProperty("Build.BOOTLOADER", "tegu-16.0")
                        setProperty("Build.DEVICE", "tegu")
                        setProperty("Build.MODEL", "Pixel 9a")
                        setProperty("Build.MANUFACTURER", "Google")
                        setProperty("Build.PRODUCT", "tegu")
                        setProperty("Build.ID", "BD4A.250405.003")
                        setProperty("Build.VERSION.SDK_INT", "35")
                        setProperty("Build.VERSION.RELEASE", "15")
                        setProperty("Client", "android-google")
                        setProperty("CellOperator", "310")
                        setProperty("SimOperator", "38")
                        setProperty("Roaming", "mobile-notroaming")
                        setProperty("TimeZone", "UTC-10")
                        setProperty("GSF.version", "251333035")
                        setProperty("Vending.version", "84582130")
                        setProperty("Vending.versionString", "45.8.21-31 [0] [PR] 747433787")
                        setProperty("TouchScreen", "3")
                        setProperty("Keyboard", "1")
                        setProperty("Navigation", "1")
                        setProperty("ScreenLayout", "2")
                        setProperty("HasHardKeyboard", "false")
                        setProperty("HasFiveWayNavigation", "false")
                        setProperty("Screen.Density", "420")
                        setProperty("Screen.Width", "1080")
                        setProperty("Screen.Height", "2424")
                        setProperty("GL.Version", "196610")
                        setProperty("SharedLibraries", "android.ext.shared,com.google.android.gms")
                        setProperty("Features", "android.hardware.touchscreen,android.hardware.camera")
                        setProperty("Platforms", "arm64-v8a")
                        setProperty("Locales", "en_US,de_DE")
                        setProperty("GL.Extensions", "GL_OES_EGL_image")
                        setProperty("OtaInstalled", "false")
                    },
                locale = Locale.US,
            ).deviceProfile()

    @Test
    fun `bulk details request encodes repeated docId field 1`() {
        val bytes = PlayProtoCodec.encodeBulkDetailsRequest(listOf("com.a.one", "com.b.two"))
        val docIds = mutableListOf<String>()
        val reader = ProtoReader(bytes)
        reader.forEachField { f, w ->
            assertEquals(1, f)
            assertEquals(ProtoWire.LEN, w)
            docIds += reader.readString()
        }
        assertEquals(listOf("com.a.one", "com.b.two"), docIds)
    }

    @Test
    fun `upload device config request encodes full device configuration`() {
        val bytes = PlayProtoCodec.encodeUploadDeviceConfigRequest(sampleProfile())
        var sawConfig = false
        val features = mutableListOf<String>()
        val deviceFeatures = mutableListOf<Pair<String, Int>>()
        var totalMemory = 0L
        var cpuCores = 0
        val reader = ProtoReader(bytes)
        reader.forEachField { f, w ->
            assertEquals(1, f)
            assertEquals(ProtoWire.LEN, w)
            sawConfig = true
            reader.readMessage {
                forEachField { cf, cw ->
                    when (cf) {
                        10 -> features += readString()
                        20 -> totalMemory = readVarint64()
                        21 -> cpuCores = readVarint32()
                        26 ->
                            readMessage {
                                var name = ""
                                var value = -1
                                forEachField { df, _ ->
                                    when (df) {
                                        1 -> name = readString()
                                        2 -> value = readVarint32()
                                        else -> skipField(df, ProtoWire.VARINT)
                                    }
                                }
                                deviceFeatures += name to value
                            }
                        else -> skipField(cf, cw)
                    }
                }
            }
        }
        assertTrue(sawConfig)
        assertEquals(listOf("android.hardware.touchscreen", "android.hardware.camera"), features)
        assertEquals(
            listOf("android.hardware.touchscreen" to 0, "android.hardware.camera" to 0),
            deviceFeatures,
        )
        assertEquals(8_589_935_000L, totalMemory)
        assertEquals(8, cpuCores)
    }

    @Test
    fun `checkin request and response round trip fixed64 androidId to hex gsfId`() {
        val reqBytes = PlayProtoCodec.encodeCheckinRequest(sampleProfile(), timeSec = 1_700_000_000L)
        var locale = ""
        var timeZone = ""
        var version = 0
        var buildTimestamp = 0L
        var buildSdk = 0
        val reader = ProtoReader(reqBytes)
        reader.forEachField { f, w ->
            when (f) {
                4 ->
                    reader.readMessage {
                        forEachField { cf, cw ->
                            if (cf == 1) {
                                readMessage {
                                    forEachField { bf, bw ->
                                        when (bf) {
                                            7 -> buildTimestamp = readVarint64()
                                            10 -> buildSdk = readVarint32()
                                            else -> skipField(bf, bw)
                                        }
                                    }
                                }
                            } else {
                                skipField(cf, cw)
                            }
                        }
                    }
                6 -> locale = reader.readString()
                12 -> timeZone = reader.readString()
                14 -> version = reader.readVarint32()
                else -> reader.skipField(f, w)
            }
        }
        assertEquals("en_US", locale)
        assertEquals("UTC-10", timeZone)
        assertEquals(3, version)
        assertEquals(1_700_000_000L, buildTimestamp)
        assertEquals(35, buildSdk)

        val androidId = 0x3a4b5c6d7e8f1234L
        val securityToken = 0x1122334455667788L
        val respBytes =
            ProtoWriter()
                .apply {
                    writeFixed64(7, androidId)
                    writeFixed64(8, securityToken)
                    writeString(12, "consistency-tok")
                }.toByteArray()
        val decoded = PlayProtoCodec.decodeCheckinResponse(respBytes)
        assertEquals("3a4b5c6d7e8f1234", decoded.gsfId)
        assertEquals(securityToken, decoded.securityToken)
        assertEquals("consistency-tok", decoded.consistencyToken)
    }

    @Test
    fun `acquire request encodes package, version, offer, and nonce`() {
        val req =
            PlayProtoCodec.encodeAcquireRequest(
                packageName = "com.example.game",
                versionCode = 99L,
                offerType = 1,
                nonce = "nonce=fixed-nonce",
            )
        var pkg = ""
        var vc = 0L
        var offer = 0
        var nonce = ""
        val reader = ProtoReader(req)
        reader.forEachField { f, w ->
            when (f) {
                1 ->
                    reader.readMessage {
                        forEachField { pf, pw ->
                            if (pf == 1) {
                                readMessage {
                                    forEachField { ipf, ipw ->
                                        if (ipf == 1) pkg = readString() else skipField(ipf, ipw)
                                    }
                                }
                            } else {
                                skipField(pf, pw)
                            }
                        }
                    }
                12 ->
                    reader.readMessage {
                        forEachField { vf, vw ->
                            if (vf == 1) vc = readVarint64() else skipField(vf, vw)
                        }
                    }
                13 -> offer = reader.readVarint32()
                22 -> nonce = reader.readString()
                else -> reader.skipField(f, w)
            }
        }
        assertEquals("com.example.game", pkg)
        assertEquals(99L, vc)
        assertEquals(1, offer)
        assertEquals("nonce=fixed-nonce", nonce)
    }

    @Test
    fun `acquire response decodes app and game purchases`() {
        fun wrapPurchase(purchaseField: Int?): ByteArray =
            ProtoWriter()
                .apply {
                    writeMessage(1) {
                        writeMessage(94) {
                            writeMessage(3) {
                                if (purchaseField != null) writeMessage(purchaseField) { writeInt32(1, 1) }
                            }
                        }
                    }
                }.toByteArray()

        assertTrue(PlayProtoCodec.decodeAcquireResponse(wrapPurchase(15)))
        assertTrue(PlayProtoCodec.decodeAcquireResponse(wrapPurchase(12)))
        assertFalse(PlayProtoCodec.decodeAcquireResponse(wrapPurchase(null)))
    }

    private fun buildRichDetailsWrapper(): ByteArray =
        ProtoWriter()
            .apply {
                writeMessage(1) {
                    writeMessage(2) {
                        writeMessage(4) {
                            writeString(1, "com.example.rich")
                            writeInt32(3, 1)
                            writeString(5, "Rich App")
                            writeString(6, "Fallback Creator")
                            writeString(7, "<p>Full description</p>")
                            writeMessage(8) {
                                writeVarint(1, 0L)
                                writeInt32(8, 1)
                            }
                            writeGroup(99) {
                                writeString(1, "ignored-group-data")
                                writeGroup(2) { writeVarint(5, 123L) }
                            }
                            writeMessage(10) {
                                writeInt32(1, 4)
                                writeGroup(2) {
                                    writeInt32(3, 512)
                                    writeInt32(4, 512)
                                    writeInt32(18, 1)
                                }
                                writeString(5, "https://cdn.example/icon.png")
                            }
                            writeMessage(10) {
                                writeInt32(1, 2)
                                writeString(28, "https://cdn.example/cover.png")
                            }
                            writeMessage(13) { writeRichAppDetails() }
                            writeMessage(14) {
                                writeFloat(2, 4.75f)
                                writeVarint(4, 10L)
                                writeVarint(5, 20L)
                                writeVarint(6, 30L)
                                writeVarint(7, 40L)
                                writeVarint(8, 500L)
                            }
                            writeMessage(15) {
                                writeString(18, "https://example.org/privacy")
                                writeMessage(94) {
                                    writeMessage(1) {
                                        writeMessage(4) {
                                            writeInt32(1, 1)
                                            writeString(5, "https://cdn.example/section-shot-1.png")
                                        }
                                    }
                                }
                            }
                            writeString(27, "Short promo")
                            writeMessage(50) { writeString(1, "Everyone") }
                        }
                    }
                }
            }.toByteArray()

    private fun ProtoWriter.writeRichAppDetails() {
        writeMessage(1) {
            writeString(1, "Official Dev")
            writeVarint(3, 420L)
            writeString(4, "4.2.0")
            writeVarint(9, 12_345_678L)
            writeString(10, "android.permission.INTERNET")
            writeString(10, "android.permission.CAMERA")
            writeString(13, "10,000,000+")
            writeString(15, "Bug fixes")
            writeString(16, "Dec 1, 2026")
            writeMessage(22) {
                writeString(1, "legacy-sha1")
                writeString(2, "ab".repeat(32))
            }
            writeString(30, "Contains ads")
            writeInt32(32, 35)
            writeString(48, "Productivity")
        }
    }

    @Test
    fun `details response decodes full item with proto2 group images, float rating, certs, and unknown skips`() {
        val app = assertNotNull(PlayProtoCodec.decodeDetailsResponse(buildRichDetailsWrapper()))
        assertEquals("com.example.rich", app.packageName)
        assertEquals("Rich App", app.displayName)
        assertEquals("Short promo", app.shortDescription)
        assertEquals("<p>Full description</p>", app.description)
        assertEquals("https://cdn.example/icon.png", app.iconUrl)
        assertEquals("https://cdn.example/cover.png", app.coverUrl)
        assertEquals(listOf("https://cdn.example/section-shot-1.png"), app.screenshots)
        assertEquals("Official Dev", app.developerName)
        assertEquals("Productivity", app.categoryName)
        assertEquals("4.2.0", app.versionName)
        assertEquals(420L, app.versionCode)
        assertEquals(12_345_678L, app.size)
        assertEquals(1, app.offerType)
        assertTrue(app.isFree)
        assertEquals("Bug fixes", app.changes)
        assertEquals(35, app.targetSdk)
        assertEquals(4.75f, app.rating.average)
        assertEquals(10L, app.rating.oneStar)
        assertEquals(500L, app.rating.fiveStar)
        assertEquals(10_000_000L, app.installs)
        assertEquals("Dec 1, 2026", app.updatedOn)
        assertEquals("Everyone", app.contentRating)
        assertEquals("https://example.org/privacy", app.privacyPolicyUrl)
        assertTrue(app.containsAds)
        assertEquals(listOf("android.permission.INTERNET", "android.permission.CAMERA"), app.permissions)
        assertEquals(listOf("ab".repeat(32)), app.certificateSha256s)
    }

    @Test
    fun `bulk details and search fallback decode cleanly`() {
        val bulkBytes =
            ProtoWriter()
                .apply {
                    writeMessage(1) {
                        writeMessage(19) {
                            writeMessage(1) {
                                writeMessage(1) {
                                    writeString(1, "com.example.one")
                                    writeString(5, "App One")
                                    writeString(6, "Creator One")
                                }
                            }
                            writeMessage(1) {
                                writeMessage(1) {
                                    writeString(1, "com.example.two")
                                    writeString(5, "App Two")
                                }
                            }
                        }
                    }
                }.toByteArray()
        val bulk = PlayProtoCodec.decodeBulkDetailsResponse(bulkBytes)
        assertEquals(listOf("com.example.one", "com.example.two"), bulk.map { it.packageName })
        assertEquals("Creator One", bulk.first().developerName)

        val searchFallbackBytes =
            ProtoWriter()
                .apply {
                    writeMessage(1) {
                        writeMessage(5) {
                            writeMessage(5) {
                                writeString(1, "com.example.fallback")
                                writeInt32(3, 1)
                                writeString(5, "Fallback App")
                            }
                            writeString(10, "search?q=fallback&p=2")
                        }
                    }
                }.toByteArray()
        val fallbackBundle = PlayProtoCodec.decodeStreamBundle(searchFallbackBytes, preferPrefetch = true)
        assertEquals("search?q=fallback&p=2", fallbackBundle.nextPageUrl)
        assertEquals(
            listOf("com.example.fallback"),
            fallbackBundle.clusters
                .single()
                .apps
                .map { it.packageName },
        )
    }

    @Test
    fun `prefetched list response filters non-app items and reads container metadata`() {
        val prefetchedStream =
            ProtoWriter()
                .apply {
                    writeMessage(1) {
                        writeMessage(1) { writeMessage(2) { writeString(5, "Outer Empty") } }
                    }
                    writeMessage(3) {
                        writeString(1, "search?q=maps")
                        writeMessage(2) {
                            writeMessage(1) {
                                writeMessage(1) {
                                    writeMessage(2) {
                                        writeString(5, "Search Root")
                                        writeMessage(12) { writeString(2, "search?q=maps&o=20") }
                                        writeMessage(11) {
                                            writeString(5, "Top Matches")
                                            writeString(22, "Best hits")
                                            writeMessage(12) { writeString(1, "browse/top") }
                                            writeMessage(11) {
                                                writeString(1, "com.example.maps")
                                                writeInt32(3, 1)
                                                writeString(5, "Maps")
                                            }
                                            writeMessage(11) {
                                                writeString(1, "promo.card")
                                                writeInt32(3, 2)
                                                writeString(5, "Promo")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }.toByteArray()

        val bundle = PlayProtoCodec.decodeStreamBundle(prefetchedStream, preferPrefetch = true)
        assertEquals("Search Root", bundle.title)
        assertEquals("search?q=maps&o=20", bundle.nextPageUrl)
        assertTrue(bundle.hasNext())
        assertEquals(1, bundle.clusters.size)
        assertEquals("Top Matches", bundle.clusters[0].title)
        assertEquals("Best hits", bundle.clusters[0].subtitle)
        assertEquals("browse/top", bundle.clusters[0].browseUrl)
        assertEquals(listOf("com.example.maps"), bundle.clusters[0].apps.map { it.packageName })
    }

    private fun buildDeliveryWrapper(
        sha1B64: String,
        sha256B64: String,
    ): ByteArray =
        ProtoWriter()
            .apply {
                writeMessage(1) {
                    writeMessage(21) {
                        writeInt32(1, 1)
                        writeMessage(2) {
                            writeVarint(1, 5000L)
                            writeString(2, sha1B64)
                            writeString(3, "https://cdn.example/base.apk")
                            writeString(19, sha256B64)
                            writeMessage(4) {
                                writeInt32(1, 0)
                                writeInt32(2, 42)
                                writeVarint(3, 9000L)
                                writeString(4, "https://cdn.example/main.obb")
                                writeString(8, sha1B64)
                            }
                            writeMessage(4) {
                                writeInt32(1, 1)
                                writeInt32(2, 42)
                                writeVarint(3, 1200L)
                                writeString(4, "https://cdn.example/patch.obb")
                                writeString(8, sha1B64)
                            }
                            writeMessage(15) {
                                writeString(1, "config.arm64_v8a")
                                writeVarint(2, 2500L)
                                writeString(4, sha1B64)
                                writeString(5, "https://cdn.example/arm64.apk")
                                writeString(9, sha256B64)
                            }
                        }
                    }
                }
            }.toByteArray()

    @Test
    fun `delivery response decodes base, splits, obb, patch, and base64url hashes`() {
        val sha1Raw = ByteArray(20) { (it + 1).toByte() }
        val sha256Raw = ByteArray(32) { (0xA0 + it).toByte() }
        val sha1B64 = Base64.encodeToString(sha1Raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val sha256B64 = Base64.encodeToString(sha256Raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val result = PlayProtoCodec.decodeDeliveryResponse(buildDeliveryWrapper(sha1B64, sha256B64), "com.example.pkg")
        assertEquals(1, result.status)
        assertEquals(4, result.files.size)

        val expectedSha1 = sha1Raw.joinToString("") { "%02x".format(Locale.US, it) }
        val expectedSha256 = sha256Raw.joinToString("") { "%02x".format(Locale.US, it) }

        val base = result.files[0]
        assertEquals("com.example.pkg.apk", base.name)
        assertEquals(PlayFile.Type.BASE, base.type)
        assertEquals(5000L, base.size)
        assertEquals(expectedSha1, base.sha1)
        assertEquals(expectedSha256, base.sha256)

        assertEquals("main.42.com.example.pkg.obb", result.files[1].name)
        assertEquals(PlayFile.Type.OBB, result.files[1].type)
        assertEquals(expectedSha1, result.files[1].sha1)

        assertEquals("patch.42.com.example.pkg.obb", result.files[2].name)
        assertEquals(PlayFile.Type.PATCH, result.files[2].type)

        assertEquals("config.arm64_v8a.apk", result.files[3].name)
        assertEquals(PlayFile.Type.SPLIT, result.files[3].type)
        assertEquals(expectedSha256, result.files[3].sha256)
    }

    @Test
    fun `server error extraction and malformed wire rejection`() {
        val errBytes =
            ProtoWriter()
                .apply {
                    writeMessage(2) { writeString(2, "DF-DFERH-01") }
                }.toByteArray()
        assertEquals("DF-DFERH-01", PlayProtoCodec.decodeServerError(errBytes))
        assertNull(PlayProtoCodec.decodeServerError(byteArrayOf(0xFF.toByte())))

        // Truncated varint
        assertFailsWith<IOException> {
            val r = ProtoReader(byteArrayOf(0x08, 0x80.toByte()))
            r.forEachField { f, w -> r.skipField(f, w) }
        }
        // Overlong (>10 byte) varint
        assertFailsWith<IOException> {
            val bad = ByteArray(12) { 0x80.toByte() }.apply { this[0] = 0x08 }
            val r = ProtoReader(bad)
            r.forEachField { f, w -> r.skipField(f, w) }
        }
        // Length exceeding buffer
        assertFailsWith<IOException> {
            val r = ProtoReader(byteArrayOf(0x0A, 0x7F, 0x01, 0x02))
            r.forEachField { f, w -> r.skipField(f, w) }
        }
        // Unmatched END_GROUP at top level
        assertFailsWith<IOException> {
            val r = ProtoReader(byteArrayOf((1 shl 3 or ProtoWire.END_GROUP).toByte()))
            r.forEachField { f, w -> r.skipField(f, w) }
        }
        // Truncated START_GROUP without END_GROUP
        assertFailsWith<IOException> {
            val r = ProtoReader(byteArrayOf((2 shl 3 or ProtoWire.START_GROUP).toByte(), 0x08, 0x01))
            r.forEachField { f, w -> r.skipField(f, w) }
        }
        // Excessive group nesting (> MAX_RECURSION_DEPTH)
        assertFailsWith<IOException> {
            val deep = ByteArray(40) { (1 shl 3 or ProtoWire.START_GROUP).toByte() }
            val r = ProtoReader(deep)
            r.forEachField { f, w -> r.skipField(f, w) }
        }
    }

    @Test
    fun `device profile compatibility synthesizes vending version and build fields from fingerprint`() {
        val auth =
            PlayAuthData.fromProperties(
                email = "anon@example.org",
                authToken = "tok",
                properties =
                    Properties().apply {
                        setProperty("Vending.version", "84582130")
                        setProperty(
                            "Build.FINGERPRINT",
                            "google/tegu/tegu:15/BD4A.250405.003/13238919:user/release-keys",
                        )
                        setProperty("Build.DEVICE", "tegu")
                        setProperty("Build.HARDWARE", "tegu")
                        setProperty("Build.PRODUCT", "tegu")
                        setProperty("Build.MODEL", "Pixel 9a")
                        setProperty("Build.SDK_INT", "35")
                        setProperty("Platforms", "arm64-v8a,armeabi-v7a")
                    },
                locale = Locale.US,
            )
        val profile = auth.deviceProfile()
        assertEquals("5.8.21", profile.prop("Vending.versionString"))
        assertEquals("BD4A.250405.003", profile.prop("Build.ID"))
        assertEquals("15", profile.prop("Build.VERSION.RELEASE"))
        assertEquals(35, profile.sdkVersion)
        assertEquals("GoogleAuth/1.4 (tegu BD4A.250405.003)", profile.authUserAgentString)
        assertTrue(profile.userAgentString.startsWith("Android-Finsky/5.8.21 (api=3,versionCode=84582130,sdk=35"))
        assertTrue(profile.userAgentString.contains("supportedAbis=arm64-v8a;armeabi-v7a"))
    }
}
