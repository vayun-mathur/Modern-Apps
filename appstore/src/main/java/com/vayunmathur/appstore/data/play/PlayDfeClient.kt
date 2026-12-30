package com.vayunmathur.appstore.data.play

/**
 * Pure-Kotlin Google Play FDFE client for app details, bulk details, search, home streams,
 * top charts, and free-app acquisition + delivery.
 */
class PlayDfeClient(
    private val authData: PlayAuthData,
    private val transport: PlayTransport,
) {
    /** Fetches full metadata for a single [packageName], or null when Play omits the item. */
    suspend fun details(packageName: String): PlayApp? {
        val response =
            transport.get(
                url = "$FDFE_URL/details",
                headers = PlayHeaders.defaultHeaders(authData),
                params = mapOf("doc" to packageName),
            )
        return PlayProtoCodec.decodeDetailsResponse(bytesOrThrow(response))
    }

    /** Fetches metadata for a batch of [packageNames] in one `/fdfe/bulkDetails` call. */
    suspend fun bulkDetails(packageNames: List<String>): List<PlayApp> {
        if (packageNames.isEmpty()) return emptyList()
        val response =
            transport.post(
                url = "$FDFE_URL/bulkDetails",
                headers = PlayHeaders.defaultHeaders(authData),
                body = PlayProtoCodec.encodeBulkDetailsRequest(packageNames),
            )
        return PlayProtoCodec.decodeBulkDetailsResponse(bytesOrThrow(response))
    }

    /**
     * Fetches one page of Play search results. Pass an empty [nextPageUrl] for page 1, or the
     * previous [PlayStreamBundle.nextPageUrl] to paginate.
     */
    suspend fun search(
        query: String,
        nextPageUrl: String = "",
    ): PlayStreamBundle {
        val headers = PlayHeaders.defaultHeaders(authData)
        val response =
            if (nextPageUrl.isBlank()) {
                transport.get(
                    url = "$FDFE_URL/search",
                    headers = headers,
                    params = mapOf("q" to query, "c" to CORPUS_APPS, "ksm" to "1"),
                )
            } else {
                val targetUrl =
                    if (nextPageUrl.startsWith("https://") || nextPageUrl.startsWith("http://")) {
                        nextPageUrl
                    } else {
                        "$FDFE_URL/${nextPageUrl.trimStart('/')}"
                    }
                transport.get(targetUrl, headers)
            }
        return PlayProtoCodec.decodeStreamBundle(bytesOrThrow(response), preferPrefetch = true)
    }

    /** Fetches Play's editorial home clusters for [category]. */
    suspend fun homeClusters(category: PlayStreamCategory = PlayStreamCategory.APPLICATION): PlayStreamBundle {
        val params =
            buildMap {
                put("c", CORPUS_APPS)
                if (category != PlayStreamCategory.NONE) {
                    put("cat", category.value)
                }
            }
        val response =
            transport.get(
                url = "$FDFE_URL/getHomeStream",
                headers = PlayHeaders.defaultHeaders(authData),
                params = params,
            )
        return PlayProtoCodec.decodeStreamBundle(bytesOrThrow(response), preferPrefetch = false)
    }

    /** Fetches a Play top chart using Play's legacy Finsky User-Agent override. */
    suspend fun topCharts(
        type: PlayTopChartType = PlayTopChartType.APPLICATION,
        chart: PlayTopChart = PlayTopChart.TOP_SELLING_FREE,
    ): PlayStreamCluster {
        val headers = PlayHeaders.defaultHeaders(authData) + ("User-Agent" to PlayHeaders.LEGACY_USER_AGENT)
        val response =
            transport.get(
                url = "$FDFE_URL/listTopChartItems",
                headers = headers,
                params =
                    mapOf(
                        "c" to CORPUS_APPS,
                        "stcid" to chart.value,
                        "scat" to type.value,
                    ),
            )
        val bundle = PlayProtoCodec.decodeStreamBundle(bytesOrThrow(response), preferPrefetch = false)
        return bundle.clusters.firstOrNull { it.apps.isNotEmpty() }
            ?: bundle.clusters.firstOrNull()
            ?: PlayStreamCluster()
    }

    /**
     * Runs Play's acquire -> purchase -> delivery sequence for [packageName] at [versionCode]
     * and returns every downloadable [PlayFile].
     */
    suspend fun purchase(
        packageName: String,
        versionCode: Long,
        offerType: Int = 0,
        certHash: String? = null,
    ): List<PlayFile> {
        runCatching { acquire(packageName, versionCode, offerType) }

        val headers = PlayHeaders.defaultHeaders(authData)
        val baseParams =
            buildMap {
                put("ot", offerType.toString())
                put("doc", packageName)
                put("vc", versionCode.toString())
                if (!certHash.isNullOrBlank()) {
                    put("ch", certHash)
                }
            }

        val purchaseResp = transport.post("$FDFE_URL/purchase", headers, baseParams)
        val deliveryToken =
            if (purchaseResp.isSuccessful && purchaseResp.responseBytes.isNotEmpty()) {
                runCatching { PlayProtoCodec.decodeBuyResponse(purchaseResp.responseBytes) }.getOrDefault("")
            } else {
                ""
            }

        val deliveryParams =
            if (deliveryToken.isNotBlank()) {
                baseParams + ("dtok" to deliveryToken)
            } else {
                baseParams
            }
        val deliveryResp = transport.get("$FDFE_URL/delivery", headers, deliveryParams)
        val delivery = PlayProtoCodec.decodeDeliveryResponse(bytesOrThrow(deliveryResp), packageName)
        return mapDeliveryResult(delivery)
    }

    private suspend fun acquire(
        packageName: String,
        versionCode: Long,
        offerType: Int,
    ): Boolean {
        val response =
            transport.post(
                url = "$FDFE_URL/acquire",
                headers = PlayHeaders.defaultHeaders(authData),
                body = PlayProtoCodec.encodeAcquireRequest(packageName, versionCode, offerType),
            )
        if (!response.isSuccessful || response.responseBytes.isEmpty()) return false
        return PlayProtoCodec.decodeAcquireResponse(response.responseBytes)
    }

    private fun mapDeliveryResult(delivery: DeliveryResult): List<PlayFile> {
        if (delivery.status == DELIVERY_OK && delivery.files.isNotEmpty()) {
            return delivery.files
        }
        throw deliveryFailure(delivery)
    }

    private fun deliveryFailure(delivery: DeliveryResult): PlayException =
        when (delivery.status) {
            DELIVERY_OK -> PlayException.Unknown(-1, "Delivery returned no files")
            DELIVERY_NOT_SUPPORTED, DELIVERY_INCOMPATIBLE -> PlayException.AppNotSupported(delivery.status)
            DELIVERY_NOT_PURCHASED -> PlayException.AppNotPurchased(delivery.status)
            DELIVERY_REMOVED -> PlayException.AppRemoved(delivery.status)
            else -> PlayException.Unknown(delivery.status, "Delivery failed (status ${delivery.status})")
        }

    /** Holds FDFE constants and shared HTTP response error mapping. */
    companion object {
        const val FDFE_URL = PlayAuthClient.FDFE_URL
        private const val CORPUS_APPS = "3"

        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_SERVER_MIN = 500
        private const val HTTP_SERVER_MAX = 599

        private const val DELIVERY_OK = 1
        private const val DELIVERY_NOT_SUPPORTED = 2
        private const val DELIVERY_NOT_PURCHASED = 3
        private const val DELIVERY_REMOVED = 7
        private const val DELIVERY_INCOMPATIBLE = 9

        /**
         * Returns [response]'s payload bytes on 2xx or throws a typed [PlayException], extracting
         * any protobuf `ServerResponse.Error.message` when present.
         */
        internal fun bytesOrThrow(response: PlayResponse): ByteArray {
            if (response.isSuccessful) return response.responseBytes
            val protoMessage =
                if (response.isProto || response.errorBytes.isNotEmpty()) {
                    PlayProtoCodec.decodeServerError(response.errorBytes)
                } else {
                    null
                }
            val message =
                protoMessage?.takeIf { it.isNotBlank() }
                    ?: response.errorString.ifBlank { "HTTP ${response.code}" }
            throw mapHttpError(response.code, message)
        }

        private fun mapHttpError(
            code: Int,
            message: String,
        ): PlayException =
            when (code) {
                HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> PlayException.AuthException(code, message)
                HTTP_NOT_FOUND -> PlayException.NotFound(code, message)
                in HTTP_SERVER_MIN..HTTP_SERVER_MAX -> PlayException.Server(code, message)
                else -> PlayException.Unknown(code, message)
            }
    }
}
