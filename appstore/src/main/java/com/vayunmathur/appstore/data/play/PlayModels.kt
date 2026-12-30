package com.vayunmathur.appstore.data.play

import com.vayunmathur.appstore.data.UnifiedApp
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.util.Locale
import java.util.Properties

/**
 * Authenticated Google Play session state persisted between launches and sent on every DFE request.
 */
@Serializable
data class PlayAuthData(
    val email: String,
    val aasToken: String = "",
    val authToken: String = "",
    val isAnonymous: Boolean = true,
    val gsfId: String = "",
    val deviceCheckInConsistencyToken: String = "",
    val deviceConfigToken: String = "",
    val dfeCookie: String = "",
    val localeTag: String = "en_US",
    val deviceProperties: Map<String, String> = emptyMap(),
) {
    /** HTTP `Accept-Language` tag derived from [localeTag]. */
    val acceptLanguage: String
        get() = localeTag.replace('_', '-')

    /**
     * Builds a normalized [PlayDeviceProfile] from [deviceProperties], synthesizing missing
     * Vending version strings or Build.ID / Build.VERSION.RELEASE fields from Build.FINGERPRINT.
     */
    fun deviceProfile(): PlayDeviceProfile = PlayDeviceProfile(ensureCompatibility(deviceProperties), localeTag)

    /** Factory and compatibility normalization helpers for [PlayAuthData]. */
    companion object {
        private const val FALLBACK_VENDING_VERSION = "7.1.15"
        private const val MIN_VENDING_CODE_LEN = 6
        private const val VENDING_SUBSTR_START = 2
        private const val VENDING_SUBSTR_END = 6
        private const val MIN_FINGERPRINT_TOKENS = 5
        private const val FALLBACK_RELEASE = "15"

        /**
         * Creates a [PlayAuthData] snapshot from a Java [Properties] device profile.
         */
        @Suppress("LongParameterList")
        fun fromProperties(
            email: String,
            authToken: String,
            properties: Properties,
            locale: Locale = Locale.getDefault(),
            isAnonymous: Boolean = true,
            aasToken: String = "",
        ): PlayAuthData {
            val map = LinkedHashMap<String, String>(properties.size)
            for (name in properties.stringPropertyNames()) {
                val value = properties.getProperty(name)
                if (value != null) {
                    map[name] = value
                }
            }
            return PlayAuthData(
                email = email,
                aasToken = aasToken,
                authToken = authToken,
                isAnonymous = isAnonymous,
                localeTag = locale.toString(),
                deviceProperties = map,
            )
        }

        private fun ensureCompatibility(raw: Map<String, String>): Map<String, String> {
            val props = LinkedHashMap(raw)
            fillMissingVendingVersionString(props)
            fillMissingBuildFields(props)
            if (!props.containsKey("Build.VERSION.SDK_INT") && props.containsKey("Build.SDK_INT")) {
                props["Build.VERSION.SDK_INT"] = props["Build.SDK_INT"].orEmpty()
            }
            return props
        }

        private fun fillMissingVendingVersionString(props: MutableMap<String, String>) {
            if (props.containsKey("Vending.versionString") || !props.containsKey("Vending.version")) {
                return
            }
            val vc = props["Vending.version"].orEmpty()
            val synthesized =
                if (vc.length > MIN_VENDING_CODE_LEN) {
                    StringBuilder(vc.substring(VENDING_SUBSTR_START, VENDING_SUBSTR_END))
                        .insert(2, ".")
                        .insert(1, ".")
                        .toString()
                } else {
                    FALLBACK_VENDING_VERSION
                }
            props["Vending.versionString"] = synthesized
        }

        private fun fillMissingBuildFields(props: MutableMap<String, String>) {
            if (!props.containsKey("Build.FINGERPRINT")) {
                if (!props.containsKey("Build.VERSION.RELEASE") && props.containsKey("Build.RELEASE")) {
                    props["Build.VERSION.RELEASE"] = props["Build.RELEASE"].orEmpty()
                }
                return
            }
            val needId = !props.containsKey("Build.ID")
            val needRelease = !props.containsKey("Build.VERSION.RELEASE")
            if (!needId && !needRelease) return

            val (extractedRelease, extractedId) = extractFromFingerprint(props["Build.FINGERPRINT"].orEmpty())
            if (needId) props["Build.ID"] = extractedId
            if (needRelease) {
                props["Build.VERSION.RELEASE"] = props["Build.RELEASE"] ?: extractedRelease
            }
        }

        private fun extractFromFingerprint(fingerprint: String): Pair<String, String> {
            val tokens = fingerprint.split("/")
            var release = FALLBACK_RELEASE
            var id = ""
            if (tokens.size > MIN_FINGERPRINT_TOKENS) {
                var releaseFound = false
                for (token in tokens) {
                    if (token.contains(":")) {
                        val parts = token.split(":")
                        if (parts.size > 1) release = parts[1]
                        releaseFound = true
                    } else if (releaseFound) {
                        id = token
                        break
                    }
                }
            }
            return release to id
        }
    }
}

/**
 * Normalized device properties used to format Google Play User-Agent headers and checkin/config protos.
 */
data class PlayDeviceProfile(
    val properties: Map<String, String>,
    val localeString: String,
) {
    /** Android API level reported to Play (`Build.VERSION.SDK_INT`, fallback `Build.SDK_INT`). */
    val sdkVersion: Int
        get() =
            properties["Build.VERSION.SDK_INT"]?.toIntOrNull()
                ?: properties["Build.SDK_INT"]?.toIntOrNull()
                ?: DEFAULT_SDK_VERSION

    /** Google Services Framework version code (`GSF.version`). */
    val playServicesVersion: Int
        get() = intProp("GSF.version", DEFAULT_GSF_VERSION)

    /** SIM operator MCC/MNC reported in `X-DFE-MCCMNC`. */
    val mccMnc: String
        get() = prop("SimOperator")

    /** `User-Agent` sent on Google Auth and checkin endpoints. */
    val authUserAgentString: String
        get() = "GoogleAuth/1.4 (${prop("Build.DEVICE")} ${prop("Build.ID")})"

    /** `User-Agent` sent on Google Play FDFE endpoints. */
    val userAgentString: String
        get() {
            val platforms = listProp("Platforms").joinToString(";")
            val parts =
                listOf(
                    "api=3",
                    "versionCode=${prop("Vending.version")}",
                    "sdk=${prop("Build.VERSION.SDK_INT", sdkVersion.toString())}",
                    "device=${prop("Build.DEVICE")}",
                    "hardware=${prop("Build.HARDWARE")}",
                    "product=${prop("Build.PRODUCT")}",
                    "platformVersionRelease=${prop("Build.VERSION.RELEASE", prop("Build.RELEASE"))}",
                    "model=${prop("Build.MODEL")}",
                    "buildId=${prop("Build.ID")}",
                    "isWideScreen=0",
                    "supportedAbis=$platforms",
                )
            return "Android-Finsky/${prop("Vending.versionString")} (${parts.joinToString(",")})"
        }

    /** Returns a string property or [default] when absent. */
    fun prop(
        key: String,
        default: String = "",
    ): String = properties[key] ?: default

    /** Returns an integer property or [default] when absent or non-numeric. */
    fun intProp(
        key: String,
        default: Int = 0,
    ): Int = properties[key]?.toIntOrNull() ?: default

    /** Returns a long property or [default] when absent or non-numeric. */
    fun longProp(
        key: String,
        default: Long = 0L,
    ): Long = properties[key]?.toLongOrNull() ?: default

    /** Returns a boolean property or [default] when absent or not `"true"`/`"false"`. */
    fun boolProp(
        key: String,
        default: Boolean = false,
    ): Boolean = properties[key]?.toBooleanStrictOrNull() ?: default

    /** Splits a comma-separated property into trimmed, non-empty values. */
    fun listProp(key: String): List<String> =
        properties[key]
            .orEmpty()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** Default Pixel 9a SDK and GSF version constants. */
    companion object {
        private const val DEFAULT_SDK_VERSION = 35
        private const val DEFAULT_GSF_VERSION = 251_333_035
    }
}

/**
 * One downloadable APK, split APK, OBB, or patch file returned by Play's delivery endpoint.
 */
data class PlayFile(
    val name: String = "",
    val url: String = "",
    val size: Long = 0L,
    val type: Type = Type.BASE,
    val sha1: String = "",
    val sha256: String = "",
) {
    /** Classification of a delivered Play package file. */
    enum class Type {
        BASE,
        OBB,
        PATCH,
        SPLIT,
    }
}

/** Star rating summary returned in a Play listing's `AggregateRating`. */
data class PlayRating(
    val average: Float = 0f,
    val oneStar: Long = 0L,
    val twoStar: Long = 0L,
    val threeStar: Long = 0L,
    val fourStar: Long = 0L,
    val fiveStar: Long = 0L,
)

/** Decoded Google Play app listing metadata from DFE details, bulk details, or stream items. */
data class PlayApp(
    val packageName: String,
    val displayName: String = "",
    val shortDescription: String = "",
    val description: String = "",
    val iconUrl: String = "",
    val coverUrl: String = "",
    val screenshots: List<String> = emptyList(),
    val developerName: String = "",
    val categoryName: String = "",
    val versionName: String = "",
    val versionCode: Long = 0L,
    val size: Long = 0L,
    val offerType: Int = 0,
    val isFree: Boolean = false,
    val changes: String = "",
    val targetSdk: Int = 0,
    val rating: PlayRating = PlayRating(),
    val installs: Long = 0L,
    val updatedOn: String = "",
    val contentRating: String = "",
    val privacyPolicyUrl: String = "",
    val containsAds: Boolean = false,
    val permissions: List<String> = emptyList(),
    val certificateSha256s: List<String> = emptyList(),
)

/** A titled row of apps, as Play's own home screen is built from. */
data class PlayCluster(
    val title: String,
    val apps: List<UnifiedApp>,
)

/** One decoded cluster of Play apps inside a [PlayStreamBundle]. */
data class PlayStreamCluster(
    val title: String = "",
    val subtitle: String = "",
    val nextPageUrl: String = "",
    val browseUrl: String = "",
    val apps: List<PlayApp> = emptyList(),
)

/** One page of Play stream clusters with an optional pagination token ([nextPageUrl]). */
data class PlayStreamBundle(
    val title: String = "",
    val nextPageUrl: String = "",
    val clusters: List<PlayStreamCluster> = emptyList(),
) {
    /** True when another stream page is advertised by Play. */
    fun hasNext(): Boolean = nextPageUrl.isNotBlank()
}

/** Category filter for Play home stream requests. */
enum class PlayStreamCategory(
    val value: String,
) {
    APPLICATION("APPLICATION"),
    GAME("GAME"),
    NONE("NONE"),
}

/** App/game scope for Play top chart requests. */
enum class PlayTopChartType(
    val value: String,
) {
    GAME("GAME"),
    APPLICATION("APPLICATION"),
}

/** Ranking list selector for Play top chart requests. */
enum class PlayTopChart(
    val value: String,
) {
    TOP_SELLING_FREE("apps_topselling_free"),
    TOP_SELLING_PAID("apps_topselling_paid"),
    TOP_GROSSING("apps_topgrossing"),
    MOVERS_SHAKERS("apps_movers_shakers"),
}

/** Typed error hierarchy raised by [PlayDfeClient] and [PlayAuthClient] on Play refusals. */
sealed class PlayException(
    val code: Int,
    message: String,
) : Exception(message) {
    /** HTTP 401/403 authentication or session refusal. */
    class AuthException(
        code: Int,
        message: String = "Authentication failed",
    ) : PlayException(code, message)

    /** Delivery status 3: app must be purchased before delivery. */
    class AppNotPurchased(
        code: Int = DEFAULT_CODE,
        message: String = "App not purchased",
    ) : PlayException(code, message) {
        /** Holds the default Play delivery status code for unpurchased apps. */
        companion object {
            const val DEFAULT_CODE = 3
        }
    }

    /** Delivery status 2 or 9: app is incompatible with this device profile. */
    class AppNotSupported(
        code: Int = DEFAULT_CODE,
        message: String = "App not supported",
    ) : PlayException(code, message) {
        /** Holds the default Play delivery status code for unsupported apps. */
        companion object {
            const val DEFAULT_CODE = 2
        }
    }

    /** Delivery status 7: app was removed or is unavailable. */
    class AppRemoved(
        code: Int = DEFAULT_CODE,
        message: String = "App removed",
    ) : PlayException(code, message) {
        /** Holds the default Play delivery status code for removed apps. */
        companion object {
            const val DEFAULT_CODE = 7
        }
    }

    /** HTTP 404: requested document or endpoint not found. */
    class NotFound(
        code: Int = DEFAULT_CODE,
        message: String = "Not found",
    ) : PlayException(code, message) {
        /** Holds the HTTP 404 status code. */
        companion object {
            const val DEFAULT_CODE = 404
        }
    }

    /** HTTP 5xx server failure returned by Play. */
    class Server(
        code: Int,
        message: String = "Server error",
    ) : PlayException(code, message)

    /** Any other non-success HTTP status (including 429) or unrecognized delivery status. */
    class Unknown(
        code: Int,
        message: String = "Request failed",
    ) : PlayException(code, message)
}

/** Raw HTTP answer returned by [PlayTransport]. */
data class PlayResponse(
    val responseBytes: ByteArray = ByteArray(0),
    val errorBytes: ByteArray = ByteArray(0),
    val errorString: String = "",
    val isSuccessful: Boolean = false,
    val code: Int = 0,
    val contentType: String? = null,
) {
    /** True when the response `Content-Type` advertises a protobuf payload. */
    val isProto: Boolean
        get() = contentType?.contains("protobuf", ignoreCase = true) == true

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PlayResponse) return false
        return responseBytes.contentEquals(other.responseBytes) &&
            errorBytes.contentEquals(other.errorBytes) &&
            errorString == other.errorString &&
            isSuccessful == other.isSuccessful &&
            code == other.code &&
            contentType == other.contentType
    }

    override fun hashCode(): Int {
        var result = responseBytes.contentHashCode()
        result = 31 * result + errorBytes.contentHashCode()
        result = 31 * result + errorString.hashCode()
        result = 31 * result + isSuccessful.hashCode()
        result = 31 * result + code
        result = 31 * result + (contentType?.hashCode() ?: 0)
        return result
    }
}

/**
 * HTTP transport contract used by [PlayAuthClient], [PlayDfeClient], and [PlayStoreApi].
 * Production uses [PlayHttpClient] over `:library:network`; tests supply an in-memory fake.
 */
interface PlayTransport {
    /** Most recently observed HTTP status code. */
    val responseCode: StateFlow<Int>

    /** Issues an HTTP GET with [headers]. */
    suspend fun get(
        url: String,
        headers: Map<String, String>,
    ): PlayResponse

    /** Issues an HTTP GET appending URL-encoded [params] to [url]. */
    suspend fun get(
        url: String,
        headers: Map<String, String>,
        params: Map<String, String>,
    ): PlayResponse

    /** Issues an HTTP GET appending raw [paramString] to [url]. */
    suspend fun get(
        url: String,
        headers: Map<String, String>,
        paramString: String,
    ): PlayResponse

    /** Issues an unauthenticated HTTP GET. */
    suspend fun getAuth(url: String): PlayResponse

    /** Issues an HTTP POST with [params] encoded into the query string and an empty body. */
    suspend fun post(
        url: String,
        headers: Map<String, String>,
        params: Map<String, String>,
    ): PlayResponse

    /** Issues an HTTP POST with raw [body] bytes (defaults to `application/x-protobuf`). */
    suspend fun post(
        url: String,
        headers: Map<String, String>,
        body: ByteArray,
    ): PlayResponse

    /** Issues an HTTP POST with JSON [body] bytes (`application/json`). */
    suspend fun postAuth(
        url: String,
        body: ByteArray,
    ): PlayResponse
}
