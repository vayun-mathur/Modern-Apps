package com.vayunmathur.appstore.data.play

import java.io.IOException
import java.util.Locale
import java.util.Properties

/**
 * Pure-Kotlin Google Play session bootstrapper: performs `/checkin`, `/fdfe/uploadDeviceConfig`,
 * best-effort `/fdfe/toc` (+ `/fdfe/acceptTos`), and session validity probing over [PlayTransport].
 */
class PlayAuthClient(
    private val transport: PlayTransport,
) {
    /**
     * Completes Play device checkin, config upload, and best-effort ToS/cookie fetch for an
     * anonymous or authenticated [email] + [token] pair.
     */
    suspend fun build(
        email: String,
        token: String,
        isAnonymous: Boolean = true,
        properties: Properties,
        locale: Locale = Locale.getDefault(),
    ): PlayAuthData {
        var auth =
            PlayAuthData.fromProperties(
                email = email,
                authToken = token,
                properties = properties,
                locale = locale,
                isAnonymous = isAnonymous,
            )
        val profile = auth.deviceProfile()

        val checkinResponse =
            transport.post(
                url = CHECKIN_URL,
                headers =
                    PlayHeaders.authHeaders(auth) +
                        mapOf(
                            "Content-Type" to "application/x-protobuffer",
                            "Host" to PLAY_HOST,
                        ),
                body = PlayProtoCodec.encodeCheckinRequest(profile),
            )
        val checkinBytes = PlayDfeClient.bytesOrThrow(checkinResponse)
        val checkin = PlayProtoCodec.decodeCheckinResponse(checkinBytes)
        if (checkin.gsfId.isBlank()) {
            throw IOException("Checkin response contained no androidId / GSF ID")
        }
        auth =
            auth.copy(
                gsfId = checkin.gsfId,
                deviceCheckInConsistencyToken = checkin.consistencyToken,
            )

        val configResponse =
            transport.post(
                url = "$FDFE_URL/uploadDeviceConfig",
                headers = PlayHeaders.defaultHeaders(auth),
                body = PlayProtoCodec.encodeUploadDeviceConfigRequest(profile),
            )
        val configBytes = PlayDfeClient.bytesOrThrow(configResponse)
        val deviceConfigToken = PlayProtoCodec.decodeUploadDeviceConfigResponse(configBytes)
        auth = auth.copy(deviceConfigToken = deviceConfigToken)

        val dfeCookie = runCatching { toc(auth) }.getOrDefault("")
        if (dfeCookie.isNotBlank()) {
            auth = auth.copy(dfeCookie = dfeCookie)
        }
        return auth
    }

    /**
     * Fetches `/fdfe/toc` and accepts Terms of Service when Play advertises a pending ToS token,
     * returning the resulting `X-DFE-Cookie` (or empty string if absent).
     */
    suspend fun toc(authData: PlayAuthData): String {
        val headers = PlayHeaders.defaultHeaders(authData)
        val response = transport.get("$FDFE_URL/toc", headers)
        val bytes = PlayDfeClient.bytesOrThrow(response)
        val toc = PlayProtoCodec.decodeTocResponse(bytes)
        if (toc.tosContent.isNotBlank() && toc.tosToken.isNotBlank()) {
            val acceptResponse =
                transport.post(
                    url = "$FDFE_URL/acceptTos",
                    headers = headers,
                    params =
                        mapOf(
                            "tost" to toc.tosToken,
                            "toscme" to "false",
                        ),
                )
            PlayDfeClient.bytesOrThrow(acceptResponse)
        }
        return toc.cookie
    }

    /**
     * Probes whether [authData] is still accepted by Google Play by requesting details for
     * [packageName]. Returns false on any transport or Play refusal.
     */
    suspend fun isValid(
        authData: PlayAuthData,
        packageName: String = DEFAULT_PROBE_PACKAGE,
    ): Boolean =
        try {
            val app = PlayDfeClient(authData, transport).details(packageName)
            app != null && app.packageName == packageName && app.displayName.isNotEmpty()
        } catch (_: IOException) {
            false
        } catch (_: IllegalStateException) {
            false
        } catch (_: PlayException) {
            false
        }

    /** Holds Play checkin and FDFE endpoint constants. */
    companion object {
        private const val PLAY_HOST = "android.clients.google.com"
        const val CHECKIN_URL = "https://$PLAY_HOST/checkin"
        const val FDFE_URL = "https://$PLAY_HOST/fdfe"
        private const val DEFAULT_PROBE_PACKAGE = "com.google.android.apps.maps"
    }
}
