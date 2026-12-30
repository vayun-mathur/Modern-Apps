package com.vayunmathur.appstore.data.play

import android.util.Base64
import java.io.IOException
import java.math.BigInteger
import java.security.SecureRandom

/** Decoded result of Google's `/checkin` response. */
data class CheckinResult(
    val gsfId: String,
    val securityToken: Long,
    val consistencyToken: String,
)

/** Decoded result of Play's `/fdfe/toc` response. */
data class TocResult(
    val tosContent: String,
    val tosToken: String,
    val cookie: String,
)

/** Decoded result of Play's `/fdfe/delivery` response. */
data class DeliveryResult(
    val status: Int,
    val files: List<PlayFile>,
)

private const val NONCE_BYTES = 256
private const val HEX_RADIX = 16
private const val MILLIS_PER_SECOND = 1000L
private const val DEFAULT_TOTAL_MEMORY_BYTES = 8_589_935_000L
private const val DEFAULT_CPU_CORES = 8
private const val CHECKIN_VERSION = 3

// ResponseWrapper / PreFetch
private const val F_WRAPPER_PAYLOAD = 1
private const val F_WRAPPER_PREFETCH = 3
private const val F_PREFETCH_RESPONSE = 2

// Payload
private const val F_PAYLOAD_LIST = 1
private const val F_PAYLOAD_DETAILS = 2
private const val F_PAYLOAD_BUY = 4
private const val F_PAYLOAD_SEARCH = 5
private const val F_PAYLOAD_TOC = 6
private const val F_PAYLOAD_BULK_DETAILS = 19
private const val F_PAYLOAD_DELIVERY = 21
private const val F_PAYLOAD_UPLOAD_CONFIG = 28

// ServerResponse / Error
private const val F_SERVER_ERROR = 2
private const val F_ERROR_MESSAGE = 2

// Details / BulkDetails / List / Search / Toc / UploadDeviceConfig / Buy
private const val F_DETAILS_ITEM = 4
private const val F_BULK_REQ_DOC_ID = 1
private const val F_BULK_RESP_ENTRY = 1
private const val F_BULK_ENTRY_ITEM = 1
private const val F_LIST_ITEM = 2
private const val F_SEARCH_ITEM = 5
private const val F_SEARCH_NEXT_PAGE_URL = 10
private const val F_TOC_CONTENT = 3
private const val F_TOC_TOKEN = 7
private const val F_TOC_COOKIE = 22
private const val F_UPLOAD_CONFIG_REQ_CFG = 1
private const val F_UPLOAD_CONFIG_RESP_TOKEN = 1
private const val F_BUY_DELIVERY_TOKEN = 55

// DeliveryResponse / AndroidAppDeliveryData / AppFileMetadata / SplitDeliveryData
private const val F_DELIVERY_STATUS = 1
private const val F_DELIVERY_DATA = 2
private const val F_DATA_DOWNLOAD_SIZE = 1
private const val F_DATA_SHA1 = 2
private const val F_DATA_DOWNLOAD_URL = 3
private const val F_DATA_ADDITIONAL_FILE = 4
private const val F_DATA_SPLIT = 15
private const val F_DATA_SHA256 = 19
private const val F_ADD_FILE_TYPE = 1
private const val F_ADD_FILE_VERSION = 2
private const val F_ADD_FILE_SIZE = 3
private const val F_ADD_FILE_URL = 4
private const val F_ADD_FILE_SHA1 = 8
private const val F_SPLIT_NAME = 1
private const val F_SPLIT_SIZE = 2
private const val F_SPLIT_SHA1 = 4
private const val F_SPLIT_URL = 5
private const val F_SPLIT_SHA256 = 9

// Checkin Request / Proto / Build / DeviceConfiguration / Response
private const val F_CHECKIN_REQ_ID = 2
private const val F_CHECKIN_REQ_CHECKIN = 4
private const val F_CHECKIN_REQ_LOCALE = 6
private const val F_CHECKIN_REQ_TIMEZONE = 12
private const val F_CHECKIN_REQ_VERSION = 14
private const val F_CHECKIN_REQ_DEVICE_CFG = 18
private const val F_CHECKIN_REQ_FRAGMENT = 20
private const val F_CHECKIN_BUILD = 1
private const val F_CHECKIN_LAST_MSEC = 2
private const val F_CHECKIN_CELL_OP = 6
private const val F_CHECKIN_SIM_OP = 7
private const val F_CHECKIN_ROAMING = 8
private const val F_CHECKIN_USER_NUM = 9
private const val F_BUILD_ID = 1
private const val F_BUILD_PRODUCT = 2
private const val F_BUILD_CARRIER = 3
private const val F_BUILD_RADIO = 4
private const val F_BUILD_BOOTLOADER = 5
private const val F_BUILD_CLIENT = 6
private const val F_BUILD_TIMESTAMP = 7
private const val F_BUILD_GSF = 8
private const val F_BUILD_DEVICE = 9
private const val F_BUILD_SDK = 10
private const val F_BUILD_MODEL = 11
private const val F_BUILD_MANUFACTURER = 12
private const val F_BUILD_BUILD_PRODUCT = 13
private const val F_BUILD_OTA = 14
private const val F_CFG_TOUCH = 1
private const val F_CFG_KEYBOARD = 2
private const val F_CFG_NAV = 3
private const val F_CFG_SCREEN_LAYOUT = 4
private const val F_CFG_HARD_KB = 5
private const val F_CFG_FIVE_WAY = 6
private const val F_CFG_DENSITY = 7
private const val F_CFG_GL_VERSION = 8
private const val F_CFG_SHARED_LIB = 9
private const val F_CFG_FEATURE = 10
private const val F_CFG_PLATFORM = 11
private const val F_CFG_SCREEN_WIDTH = 12
private const val F_CFG_SCREEN_HEIGHT = 13
private const val F_CFG_LOCALE = 14
private const val F_CFG_GL_EXT = 15
private const val F_CFG_DEVICE_CLASS = 16
private const val F_CFG_LOW_RAM = 19
private const val F_CFG_TOTAL_MEM = 20
private const val F_CFG_CPU_CORES = 21
private const val F_CFG_DEVICE_FEATURE = 26
private const val F_CHECKIN_RESP_ANDROID_ID = 7
private const val F_CHECKIN_RESP_SECURITY_TOKEN = 8
private const val F_CHECKIN_RESP_CONSISTENCY_TOKEN = 12

// AcquireRequest / AcquireResponseWrapper
private const val F_ACQ_PACKAGE = 1
private const val F_ACQ_PKG_TYPE = 3
private const val F_ACQ_VERSION = 12
private const val F_ACQ_OFFER_TYPE = 13
private const val F_ACQ_FIELD15 = 15
private const val F_ACQ_NONCE = 22
private const val F_ACQ_FIELD25 = 25
private const val F_ACQ_M30 = 30
private const val F_ACQ_RESP_WRAPPER = 1
private const val F_ACQ_RESP_PAYLOAD = 94
private const val F_ACQ_PAYLOAD_PURCHASE = 3
private const val F_ACQ_GAME_PURCHASE = 12
private const val F_ACQ_APP_PURCHASE = 15

/**
 * Wire-exact pure-Kotlin protobuf encoder/decoder for Google Play's checkin and FDFE endpoints.
 */
object PlayProtoCodec {
    private val secureRandom = SecureRandom()

    // --- Encoders -----------------------------------------------------------------

    /** Encodes a `BulkDetailsRequest` containing [packageNames]. */
    fun encodeBulkDetailsRequest(packageNames: List<String>): ByteArray =
        ProtoWriter()
            .apply {
                for (pkg in packageNames) {
                    writeString(F_BULK_REQ_DOC_ID, pkg)
                }
            }.toByteArray()

    /** Encodes an `UploadDeviceConfigRequest` from [profile]. */
    fun encodeUploadDeviceConfigRequest(profile: PlayDeviceProfile): ByteArray =
        ProtoWriter()
            .apply {
                writeMessage(F_UPLOAD_CONFIG_REQ_CFG) {
                    writeDeviceConfiguration(profile)
                }
            }.toByteArray()

    /** Encodes an `AndroidCheckinRequest` from [profile] at epoch [timeSec]. */
    fun encodeCheckinRequest(
        profile: PlayDeviceProfile,
        timeSec: Long = System.currentTimeMillis() / MILLIS_PER_SECOND,
    ): ByteArray =
        ProtoWriter()
            .apply {
                writeVarint(F_CHECKIN_REQ_ID, 0L)
                writeMessage(F_CHECKIN_REQ_CHECKIN) { writeCheckinProto(profile, timeSec) }
                writeString(F_CHECKIN_REQ_LOCALE, profile.localeString)
                writeString(F_CHECKIN_REQ_TIMEZONE, profile.prop("TimeZone"))
                writeInt32(F_CHECKIN_REQ_VERSION, CHECKIN_VERSION)
                writeMessage(F_CHECKIN_REQ_DEVICE_CFG) { writeDeviceConfiguration(profile) }
                writeInt32(F_CHECKIN_REQ_FRAGMENT, 0)
            }.toByteArray()

    /** Encodes a Play `AcquireRequest` for [packageName] at [versionCode] and [offerType]. */
    fun encodeAcquireRequest(
        packageName: String,
        versionCode: Long,
        offerType: Int,
        nonce: String = generateAcquireNonce(),
    ): ByteArray =
        ProtoWriter()
            .apply {
                writeMessage(F_ACQ_PACKAGE) {
                    writeMessage(1) {
                        writeString(1, packageName)
                        writeInt32(2, 1)
                        writeInt32(F_ACQ_PKG_TYPE, F_ACQ_PKG_TYPE)
                    }
                    writeInt32(2, 1)
                }
                writeMessage(F_ACQ_VERSION) {
                    writeVarint(1, versionCode)
                    writeInt32(F_ACQ_PKG_TYPE, 0)
                }
                writeInt32(F_ACQ_OFFER_TYPE, offerType)
                writeInt32(F_ACQ_FIELD15, 0)
                writeString(F_ACQ_NONCE, nonce)
                writeInt32(F_ACQ_FIELD25, 2)
                writeMessage(F_ACQ_M30) {
                    writeInt32(1, 2)
                    writeInt32(2, 0)
                }
            }.toByteArray()

    // --- Decoders -----------------------------------------------------------------

    /** Decodes an `AndroidCheckinResponse` into [CheckinResult]. */
    fun decodeCheckinResponse(bytes: ByteArray): CheckinResult {
        var androidId = 0L
        var securityToken = 0L
        var consistencyToken = ""
        val reader = ProtoReader(bytes)
        reader.forEachField { f, w ->
            when {
                f == F_CHECKIN_RESP_ANDROID_ID && w == ProtoWire.FIXED64 ->
                    androidId = reader.readFixed64()
                f == F_CHECKIN_RESP_SECURITY_TOKEN && w == ProtoWire.FIXED64 ->
                    securityToken = reader.readFixed64()
                f == F_CHECKIN_RESP_CONSISTENCY_TOKEN && w == ProtoWire.LEN ->
                    consistencyToken = reader.readString()
                else -> reader.skipField(f, w)
            }
        }
        val gsfId: String = if (androidId != 0L) BigInteger.valueOf(androidId).toString(HEX_RADIX) else ""
        return CheckinResult(gsfId, securityToken, consistencyToken)
    }

    /** Extracts the `uploadDeviceConfigToken` from a `ResponseWrapper`. */
    fun decodeUploadDeviceConfigResponse(bytes: ByteArray): String {
        var token = ""
        extractPayload(bytes, F_PAYLOAD_UPLOAD_CONFIG, preferPrefetch = false) {
            forEachField { f, w ->
                if (f == F_UPLOAD_CONFIG_RESP_TOKEN && w == ProtoWire.LEN) {
                    token = readString()
                } else {
                    skipField(f, w)
                }
            }
        }
        return token
    }

    /** Extracts `TocResponse` fields from a `ResponseWrapper`. */
    fun decodeTocResponse(bytes: ByteArray): TocResult {
        var tosContent = ""
        var tosToken = ""
        var cookie = ""
        extractPayload(bytes, F_PAYLOAD_TOC, preferPrefetch = false) {
            forEachField { f, w ->
                when {
                    f == F_TOC_CONTENT && w == ProtoWire.LEN -> tosContent = readString()
                    f == F_TOC_TOKEN && w == ProtoWire.LEN -> tosToken = readString()
                    f == F_TOC_COOKIE && w == ProtoWire.LEN -> cookie = readString()
                    else -> skipField(f, w)
                }
            }
        }
        return TocResult(tosContent, tosToken, cookie)
    }

    /** Extracts `BuyResponse.encodedDeliveryToken` from a `ResponseWrapper`. */
    fun decodeBuyResponse(bytes: ByteArray): String {
        var token = ""
        extractPayload(bytes, F_PAYLOAD_BUY, preferPrefetch = false) {
            forEachField { f, w ->
                if (f == F_BUY_DELIVERY_TOKEN && w == ProtoWire.LEN) {
                    token = readString()
                } else {
                    skipField(f, w)
                }
            }
        }
        return token
    }

    /** Decodes a `DeliveryResponse` inside a `ResponseWrapper` for [packageName]. */
    fun decodeDeliveryResponse(
        bytes: ByteArray,
        packageName: String,
    ): DeliveryResult {
        var status = 0
        var files: List<PlayFile> = emptyList()
        extractPayload(bytes, F_PAYLOAD_DELIVERY, preferPrefetch = false) {
            forEachField { f, w ->
                when {
                    f == F_DELIVERY_STATUS && w == ProtoWire.VARINT -> status = readVarint32()
                    f == F_DELIVERY_DATA && w == ProtoWire.LEN ->
                        readMessage { files = decodeDeliveryData(this, packageName) }
                    else -> skipField(f, w)
                }
            }
        }
        return DeliveryResult(status, files)
    }

    /** Decodes a `DetailsResponse` inside a `ResponseWrapper` into a [PlayApp] (or null if absent). */
    fun decodeDetailsResponse(bytes: ByteArray): PlayApp? {
        var item: DecodedItem? = null
        extractPayload(bytes, F_PAYLOAD_DETAILS, preferPrefetch = false) {
            forEachField { f, w ->
                if (f == F_DETAILS_ITEM && w == ProtoWire.LEN) {
                    readMessage { item = PlayItemDecoder.decodeItem(this) }
                } else {
                    skipField(f, w)
                }
            }
        }
        return item?.takeIf { it.id.isNotBlank() }?.toPlayApp()
    }

    /** Decodes a `BulkDetailsResponse` inside a `ResponseWrapper` into a list of [PlayApp]s. */
    fun decodeBulkDetailsResponse(bytes: ByteArray): List<PlayApp> {
        val apps = mutableListOf<PlayApp>()
        extractPayload(bytes, F_PAYLOAD_BULK_DETAILS, preferPrefetch = false) {
            forEachField { f, w ->
                if (f == F_BULK_RESP_ENTRY && w == ProtoWire.LEN) {
                    readMessage {
                        forEachField { ef, ew ->
                            if (ef == F_BULK_ENTRY_ITEM && ew == ProtoWire.LEN) {
                                readMessage {
                                    val decoded = PlayItemDecoder.decodeItem(this)
                                    if (decoded.id.isNotBlank()) apps += decoded.toPlayApp()
                                }
                            } else {
                                skipField(ef, ew)
                            }
                        }
                    }
                } else {
                    skipField(f, w)
                }
            }
        }
        return apps
    }

    /**
     * Decodes a `ListResponse` (or `SearchResponse` fallback) inside a `ResponseWrapper`
     * into a [PlayStreamBundle].
     */
    fun decodeStreamBundle(
        bytes: ByteArray,
        preferPrefetch: Boolean = false,
    ): PlayStreamBundle {
        val listItems = mutableListOf<DecodedItem>()
        extractPayload(bytes, F_PAYLOAD_LIST, preferPrefetch) {
            forEachField { f, w ->
                if (f == F_LIST_ITEM && w == ProtoWire.LEN) {
                    readMessage { listItems += PlayItemDecoder.decodeItem(this) }
                } else {
                    skipField(f, w)
                }
            }
        }
        if (listItems.isNotEmpty()) {
            return PlayItemDecoder.listItemsToStreamBundle(listItems)
        }
        val searchItems = mutableListOf<DecodedItem>()
        var nextPageUrl = ""
        extractPayload(bytes, F_PAYLOAD_SEARCH, preferPrefetch) {
            forEachField { f, w ->
                when {
                    f == F_SEARCH_ITEM && w == ProtoWire.LEN ->
                        readMessage { searchItems += PlayItemDecoder.decodeItem(this) }
                    f == F_SEARCH_NEXT_PAGE_URL && w == ProtoWire.LEN ->
                        nextPageUrl = readString()
                    else -> skipField(f, w)
                }
            }
        }
        return PlayItemDecoder.searchItemsToStreamBundle(searchItems, nextPageUrl)
    }

    /** Decodes an `AcquireResponseWrapper`; returns true when a purchase record is present. */
    fun decodeAcquireResponse(bytes: ByteArray): Boolean {
        var purchased = false
        val reader = ProtoReader(bytes)
        reader.forEachField { f, w ->
            if (f == F_ACQ_RESP_WRAPPER && w == ProtoWire.LEN) {
                reader.readMessage { purchased = readAcquireResponse(this) }
            } else {
                reader.skipField(f, w)
            }
        }
        return purchased
    }

    /** Extracts `ServerResponse.Error.message` from a protobuf error body, or null if absent/invalid. */
    fun decodeServerError(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        return try {
            var message: String? = null
            val reader = ProtoReader(bytes)
            reader.forEachField { f, w ->
                if (f == F_SERVER_ERROR && w == ProtoWire.LEN) {
                    reader.readMessage {
                        forEachField { ef, ew ->
                            if (ef == F_ERROR_MESSAGE && ew == ProtoWire.LEN) {
                                message = readString()
                            } else {
                                skipField(ef, ew)
                            }
                        }
                    }
                } else {
                    reader.skipField(f, w)
                }
            }
            message?.takeIf { it.isNotBlank() }
        } catch (_: IOException) {
            null
        }
    }

    // --- Internal helpers ---------------------------------------------------------

    private fun generateAcquireNonce(): String {
        val randomBytes = ByteArray(NONCE_BYTES)
        secureRandom.nextBytes(randomBytes)
        val encoded: String =
            Base64.encodeToString(
                randomBytes,
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
            )
        return "nonce=$encoded"
    }

    private fun ProtoWriter.writeCheckinProto(
        profile: PlayDeviceProfile,
        timeSec: Long,
    ) {
        writeMessage(F_CHECKIN_BUILD) {
            writeString(F_BUILD_ID, profile.prop("Build.FINGERPRINT"))
            writeString(F_BUILD_PRODUCT, profile.prop("Build.HARDWARE"))
            writeString(F_BUILD_CARRIER, profile.prop("Build.BRAND"))
            writeString(F_BUILD_RADIO, profile.prop("Build.RADIO"))
            writeString(F_BUILD_BOOTLOADER, profile.prop("Build.BOOTLOADER"))
            writeString(F_BUILD_CLIENT, profile.prop("Client"))
            writeVarint(F_BUILD_TIMESTAMP, timeSec)
            writeInt32(F_BUILD_GSF, profile.playServicesVersion)
            writeString(F_BUILD_DEVICE, profile.prop("Build.DEVICE"))
            writeInt32(F_BUILD_SDK, profile.sdkVersion)
            writeString(F_BUILD_MODEL, profile.prop("Build.MODEL"))
            writeString(F_BUILD_MANUFACTURER, profile.prop("Build.MANUFACTURER"))
            writeString(F_BUILD_BUILD_PRODUCT, profile.prop("Build.PRODUCT"))
            writeBool(F_BUILD_OTA, profile.boolProp("OtaInstalled", false))
        }
        writeVarint(F_CHECKIN_LAST_MSEC, 0L)
        writeString(F_CHECKIN_CELL_OP, profile.prop("CellOperator"))
        writeString(F_CHECKIN_SIM_OP, profile.prop("SimOperator"))
        writeString(F_CHECKIN_ROAMING, profile.prop("Roaming"))
        writeInt32(F_CHECKIN_USER_NUM, 0)
    }

    private fun ProtoWriter.writeDeviceConfiguration(profile: PlayDeviceProfile) {
        writeInt32(F_CFG_TOUCH, profile.intProp("TouchScreen"))
        writeInt32(F_CFG_KEYBOARD, profile.intProp("Keyboard"))
        writeInt32(F_CFG_NAV, profile.intProp("Navigation"))
        writeInt32(F_CFG_SCREEN_LAYOUT, profile.intProp("ScreenLayout"))
        writeBool(F_CFG_HARD_KB, profile.boolProp("HasHardKeyboard"))
        writeBool(F_CFG_FIVE_WAY, profile.boolProp("HasFiveWayNavigation"))
        writeInt32(F_CFG_DENSITY, profile.intProp("Screen.Density"))
        writeInt32(F_CFG_GL_VERSION, profile.intProp("GL.Version"))
        profile.listProp("SharedLibraries").forEach { writeString(F_CFG_SHARED_LIB, it) }
        val features = profile.listProp("Features")
        features.forEach { writeString(F_CFG_FEATURE, it) }
        profile.listProp("Platforms").forEach { writeString(F_CFG_PLATFORM, it) }
        writeInt32(F_CFG_SCREEN_WIDTH, profile.intProp("Screen.Width"))
        writeInt32(F_CFG_SCREEN_HEIGHT, profile.intProp("Screen.Height"))
        profile.listProp("Locales").forEach { writeString(F_CFG_LOCALE, it) }
        profile.listProp("GL.Extensions").forEach { writeString(F_CFG_GL_EXT, it) }
        writeInt32(F_CFG_DEVICE_CLASS, 0)
        writeInt32(F_CFG_LOW_RAM, profile.intProp("LowRamDevice", 0))
        writeVarint(F_CFG_TOTAL_MEM, profile.longProp("TotalMemoryBytes", DEFAULT_TOTAL_MEMORY_BYTES))
        writeInt32(F_CFG_CPU_CORES, profile.intProp("MaxNumOfCPUCores", DEFAULT_CPU_CORES))
        features.forEach { feat ->
            writeMessage(F_CFG_DEVICE_FEATURE) {
                writeString(1, feat)
                writeInt32(2, 0)
            }
        }
    }

    private fun extractPayload(
        wrapperBytes: ByteArray,
        payloadField: Int,
        preferPrefetch: Boolean,
        block: ProtoReader.() -> Unit,
    ) {
        val directPayloads = mutableListOf<ByteArray>()
        val prefetchPayloads = mutableListOf<ByteArray>()
        collectPayloads(wrapperBytes, directPayloads, prefetchPayloads)
        val ordered =
            if (preferPrefetch) {
                prefetchPayloads + directPayloads
            } else {
                directPayloads + prefetchPayloads
            }
        for (payloadBytes in ordered) {
            var matched = false
            val payloadReader = ProtoReader(payloadBytes)
            payloadReader.forEachField { f, w ->
                if (f == payloadField && w == ProtoWire.LEN) {
                    matched = true
                    payloadReader.readMessage(block)
                } else {
                    payloadReader.skipField(f, w)
                }
            }
            if (matched) return
        }
    }

    private fun collectPayloads(
        wrapperBytes: ByteArray,
        direct: MutableList<ByteArray>,
        prefetch: MutableList<ByteArray>,
    ) {
        val reader = ProtoReader(wrapperBytes)
        reader.forEachField { f, w ->
            when {
                f == F_WRAPPER_PAYLOAD && w == ProtoWire.LEN -> direct += reader.readBytes()
                f == F_WRAPPER_PREFETCH && w == ProtoWire.LEN ->
                    reader.readMessage {
                        forEachField { pf, pw ->
                            if (pf == F_PREFETCH_RESPONSE && pw == ProtoWire.LEN) {
                                collectPayloads(readBytes(), prefetch, prefetch)
                            } else {
                                skipField(pf, pw)
                            }
                        }
                    }
                else -> reader.skipField(f, w)
            }
        }
    }

    private class DeliveryDataAcc {
        var downloadSize = 0L
        var sha1 = ""
        var sha256 = ""
        var downloadUrl = ""
        val additionalFiles = mutableListOf<PlayFile>()
        val splits = mutableListOf<PlayFile>()

        fun build(packageName: String): List<PlayFile> =
            buildList {
                if (downloadUrl.isNotBlank()) {
                    add(
                        PlayFile(
                            name = "$packageName.apk",
                            url = downloadUrl,
                            size = downloadSize,
                            type = PlayFile.Type.BASE,
                            sha1 = CertUtil.decodeHash(sha1),
                            sha256 = CertUtil.decodeHash(sha256),
                        ),
                    )
                }
                addAll(additionalFiles)
                addAll(splits)
            }
    }

    private fun decodeDeliveryData(
        reader: ProtoReader,
        packageName: String,
    ): List<PlayFile> {
        val acc = DeliveryDataAcc()
        reader.forEachField { f, w ->
            if (!readDeliveryDataField(reader, f, w, packageName, acc)) {
                reader.skipField(f, w)
            }
        }
        return acc.build(packageName)
    }

    private fun readDeliveryDataField(
        reader: ProtoReader,
        f: Int,
        w: Int,
        packageName: String,
        acc: DeliveryDataAcc,
    ): Boolean {
        if (f == F_DATA_DOWNLOAD_SIZE && w == ProtoWire.VARINT) {
            acc.downloadSize = reader.readVarint64()
            return true
        }
        if (w != ProtoWire.LEN) return false
        return when (f) {
            F_DATA_SHA1 -> {
                acc.sha1 = reader.readString()
                true
            }
            F_DATA_DOWNLOAD_URL -> {
                acc.downloadUrl = reader.readString()
                true
            }
            F_DATA_ADDITIONAL_FILE -> {
                reader.readMessage { decodeAdditionalFile(this, packageName)?.let { acc.additionalFiles += it } }
                true
            }
            F_DATA_SPLIT -> {
                reader.readMessage { decodeSplitFile(this)?.let { acc.splits += it } }
                true
            }
            F_DATA_SHA256 -> {
                acc.sha256 = reader.readString()
                true
            }
            else -> false
        }
    }

    private class AdditionalFileAcc {
        var fileType = 0
        var versionCode = 0
        var size = 0L
        var url = ""
        var sha1 = ""

        fun build(packageName: String): PlayFile? {
            if (url.isBlank()) return null
            val isMain = fileType == 0
            val prefix = if (isMain) "main" else "patch"
            val type = if (isMain) PlayFile.Type.OBB else PlayFile.Type.PATCH
            return PlayFile(
                name = "$prefix.$versionCode.$packageName.obb",
                url = url,
                size = size,
                type = type,
                sha1 = CertUtil.decodeHash(sha1),
            )
        }
    }

    private fun decodeAdditionalFile(
        reader: ProtoReader,
        packageName: String,
    ): PlayFile? {
        val acc = AdditionalFileAcc()
        reader.forEachField { f, w ->
            if (!readAdditionalFileField(reader, f, w, acc)) {
                reader.skipField(f, w)
            }
        }
        return acc.build(packageName)
    }

    private fun readAdditionalFileField(
        reader: ProtoReader,
        f: Int,
        w: Int,
        acc: AdditionalFileAcc,
    ): Boolean =
        when (w) {
            ProtoWire.VARINT ->
                when (f) {
                    F_ADD_FILE_TYPE -> {
                        acc.fileType = reader.readVarint32()
                        true
                    }
                    F_ADD_FILE_VERSION -> {
                        acc.versionCode = reader.readVarint32()
                        true
                    }
                    F_ADD_FILE_SIZE -> {
                        acc.size = reader.readVarint64()
                        true
                    }
                    else -> false
                }
            ProtoWire.LEN ->
                when (f) {
                    F_ADD_FILE_URL -> {
                        acc.url = reader.readString()
                        true
                    }
                    F_ADD_FILE_SHA1 -> {
                        acc.sha1 = reader.readString()
                        true
                    }
                    else -> false
                }
            else -> false
        }

    private fun decodeSplitFile(reader: ProtoReader): PlayFile? {
        var name = ""
        var size = 0L
        var sha1 = ""
        var sha256 = ""
        var url = ""
        reader.forEachField { f, w ->
            when {
                f == F_SPLIT_NAME && w == ProtoWire.LEN -> name = reader.readString()
                f == F_SPLIT_SIZE && w == ProtoWire.VARINT -> size = reader.readVarint64()
                f == F_SPLIT_SHA1 && w == ProtoWire.LEN -> sha1 = reader.readString()
                f == F_SPLIT_URL && w == ProtoWire.LEN -> url = reader.readString()
                f == F_SPLIT_SHA256 && w == ProtoWire.LEN -> sha256 = reader.readString()
                else -> reader.skipField(f, w)
            }
        }
        if (url.isBlank()) return null
        return PlayFile(
            name = "$name.apk",
            url = url,
            size = size,
            type = PlayFile.Type.SPLIT,
            sha1 = CertUtil.decodeHash(sha1),
            sha256 = CertUtil.decodeHash(sha256),
        )
    }

    private fun readAcquireResponse(reader: ProtoReader): Boolean {
        var purchased = false
        reader.forEachField { f, w ->
            if (f == F_ACQ_RESP_PAYLOAD && w == ProtoWire.LEN) {
                reader.readMessage {
                    forEachField { pf, pw ->
                        if (pf == F_ACQ_PAYLOAD_PURCHASE && pw == ProtoWire.LEN) {
                            readMessage {
                                forEachField { cf, cw ->
                                    if (cf == F_ACQ_GAME_PURCHASE || cf == F_ACQ_APP_PURCHASE) {
                                        purchased = true
                                    }
                                    skipField(cf, cw)
                                }
                            }
                        } else {
                            skipField(pf, pw)
                        }
                    }
                }
            } else {
                reader.skipField(f, w)
            }
        }
        return purchased
    }
}
