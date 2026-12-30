package com.vayunmathur.appstore.data.accrescent

import app.accrescent.appstore.v1.AppDownloadInfo
import app.accrescent.appstore.v1.AppListing
import app.accrescent.appstore.v1.AppUpdateInfo
import app.accrescent.appstore.v1.DeviceAttributes
import app.accrescent.appstore.v1.GetAppDownloadInfoRequest
import app.accrescent.appstore.v1.GetAppDownloadInfoResponse
import app.accrescent.appstore.v1.GetAppListingRequest
import app.accrescent.appstore.v1.GetAppListingResponse
import app.accrescent.appstore.v1.GetAppPackageInfoRequest
import app.accrescent.appstore.v1.GetAppPackageInfoResponse
import app.accrescent.appstore.v1.GetAppUpdateInfoRequest
import app.accrescent.appstore.v1.GetAppUpdateInfoResponse
import app.accrescent.appstore.v1.ListAppListingsRequest
import app.accrescent.appstore.v1.ListAppListingsResponse
import app.accrescent.appstore.v1.PackageInfo

/** The device this app runs on cannot install the requested Accrescent app (FAILED_PRECONDITION). */
class IncompatibleDeviceException(message: String) : Exception(message)

/** Accrescent's API does not list the requested app id (NOT_FOUND). */
class AccrescentNotFoundException(message: String) : Exception(message)

/**
 * Thin coroutine wrapper over Accrescent's unary gRPC `accrescent.appstore.v1.AppService`.
 *
 * Runs directly on `:library:network`'s pure-Kotlin pooled HTTP/2 engine via [GrpcHttp2Client]
 * against [AccrescentRepo.APP_STORE_API_DOMAIN]. gRPC status codes are mapped to intent-revealing
 * exceptions so callers can distinguish "incompatible device" and "no such app" from a generic
 * failure.
 */
class AccrescentApi(
    private val grpcClient: GrpcHttp2Client = GrpcHttp2Client(DEFAULT_BASE_URL),
) {
    /** Targets a custom base URL (e.g. a loopback TLS HTTP/2 server in tests). */
    constructor(
        baseUrl: String,
        transport: GrpcHttpTransport = GrpcHttp2Client.defaultNetworkTransport(),
    ) : this(GrpcHttp2Client(baseUrl, transport))

    /** Uses an injectable [GrpcHttpTransport] (e.g. hermetic offline or in-memory test doubles). */
    constructor(
        transport: GrpcHttpTransport,
    ) : this(GrpcHttp2Client(DEFAULT_BASE_URL, transport))

    suspend fun listAppListings(
        pageSize: Int,
        pageToken: String,
        preferredLanguages: List<String>,
    ): ListAppListingsResponse =
        call {
            val request =
                ListAppListingsRequest
                    .newBuilder()
                    .setPageSize(pageSize)
                    .addAllPreferredLanguages(preferredLanguages)
            // page_token is a proto3 `optional` field: setting it to "" marks it present, and the
            // server rejects an empty-but-present token ("provided page token is invalid"). Only set
            // it for continuation requests so the initial request omits it entirely.
            if (pageToken.isNotEmpty()) request.pageToken = pageToken
            grpcClient.unary(
                service = SERVICE_NAME,
                method = "ListAppListings",
                request = request.build(),
                parser = ListAppListingsResponse.parser(),
            )
        }

    suspend fun getAppListing(
        appId: String,
        preferredLanguages: List<String>,
    ): AppListing =
        call {
            grpcClient
                .unary(
                    service = SERVICE_NAME,
                    method = "GetAppListing",
                    request =
                        GetAppListingRequest
                            .newBuilder()
                            .setAppId(appId)
                            .addAllPreferredLanguages(preferredLanguages)
                            .build(),
                    parser = GetAppListingResponse.parser(),
                ).listing
        }

    suspend fun getAppPackageInfo(appId: String): PackageInfo =
        call {
            grpcClient
                .unary(
                    service = SERVICE_NAME,
                    method = "GetAppPackageInfo",
                    request = GetAppPackageInfoRequest.newBuilder().setAppId(appId).build(),
                    parser = GetAppPackageInfoResponse.parser(),
                ).packageInfo
        }

    suspend fun getAppDownloadInfo(
        appId: String,
        deviceAttributes: DeviceAttributes,
    ): AppDownloadInfo =
        call {
            grpcClient
                .unary(
                    service = SERVICE_NAME,
                    method = "GetAppDownloadInfo",
                    request =
                        GetAppDownloadInfoRequest
                            .newBuilder()
                            .setAppId(appId)
                            .setDeviceAttributes(deviceAttributes)
                            .build(),
                    parser = GetAppDownloadInfoResponse.parser(),
                ).appDownloadInfo
        }

    /** Null when the app is up to date (the response's update-info field is absent). */
    suspend fun getAppUpdateInfo(
        appId: String,
        deviceAttributes: DeviceAttributes,
        baseVersionCode: Long,
    ): AppUpdateInfo? =
        call {
            val response =
                grpcClient.unary(
                    service = SERVICE_NAME,
                    method = "GetAppUpdateInfo",
                    request =
                        GetAppUpdateInfoRequest
                            .newBuilder()
                            .setAppId(appId)
                            .setDeviceAttributes(deviceAttributes)
                            .setBaseVersionCode(baseVersionCode)
                            .build(),
                    parser = GetAppUpdateInfoResponse.parser(),
                )
            if (response.hasAppUpdateInfo()) response.appUpdateInfo else null
        }

    /** No-op: HTTP/2 sockets are managed and idle-reaped by `:library:network`'s connection pool. */
    fun shutdown() = Unit

    private suspend inline fun <T> call(block: () -> T): T =
        try {
            block()
        } catch (e: GrpcStatusException) {
            throw mapStatus(e)
        }

    private fun mapStatus(e: GrpcStatusException): Exception =
        when (e.code) {
            GrpcStatusCode.FAILED_PRECONDITION ->
                IncompatibleDeviceException(e.grpcMessage.ifBlank { "device is not compatible" })
            GrpcStatusCode.NOT_FOUND ->
                AccrescentNotFoundException(e.grpcMessage.ifBlank { "app not found" })
            else -> e
        }

    private companion object {
        private const val DEFAULT_BASE_URL = "https://${AccrescentRepo.APP_STORE_API_DOMAIN}"
        private const val SERVICE_NAME = "accrescent.appstore.v1.AppService"
    }
}
