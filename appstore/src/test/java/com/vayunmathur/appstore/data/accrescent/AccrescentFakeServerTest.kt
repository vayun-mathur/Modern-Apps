package com.vayunmathur.appstore.data.accrescent

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import app.accrescent.appstore.v1.AppDownloadInfo
import app.accrescent.appstore.v1.AppListing
import app.accrescent.appstore.v1.AppUpdateInfo
import app.accrescent.appstore.v1.GetAppDownloadInfoRequest
import app.accrescent.appstore.v1.GetAppDownloadInfoResponse
import app.accrescent.appstore.v1.GetAppListingRequest
import app.accrescent.appstore.v1.GetAppListingResponse
import app.accrescent.appstore.v1.GetAppPackageInfoRequest
import app.accrescent.appstore.v1.GetAppPackageInfoResponse
import app.accrescent.appstore.v1.GetAppUpdateInfoRequest
import app.accrescent.appstore.v1.GetAppUpdateInfoResponse
import app.accrescent.appstore.v1.Image
import app.accrescent.appstore.v1.ListAppListingsRequest
import app.accrescent.appstore.v1.ListAppListingsResponse
import app.accrescent.appstore.v1.PackageInfo
import app.accrescent.appstore.v1.SplitDownloadInfo
import app.accrescent.appstore.v1.SplitUpdateInfo
import com.vayunmathur.appstore.data.AccrescentTrustEntity
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [AccrescentRepository] and [AccrescentApi] against a real loopback TLS + ALPN `"h2"` HTTP/2
 * gRPC server: verifies LPM framing, `grpc-status` in HTTP/2 trailing `HEADERS`, `Trailers-Only`
 * error responses with percent-encoded UTF-8 `grpc-message`, gzip-compressed response frames,
 * HTTP/2 multiplexing over 1 socket, pagination, trust-signer merge, and split mapping.
 */
@RunWith(RobolectricTestRunner::class)
class AccrescentFakeServerTest {
    private var packageVersionCode = 10L
    private var updateAvailable = true
    private var compressResponses = false
    private val seenRequests = CopyOnWriteArrayList<GrpcTestRequest>()

    private lateinit var db: AppDatabase
    private lateinit var server: AccrescentGrpcTestServer
    private lateinit var api: AccrescentApi
    private lateinit var repo: AccrescentRepository

    private fun listing(
        id: String,
        name: String,
    ) = AppListing
        .newBuilder()
        .setAppId(id)
        .setName(name)
        .setShortDescription("$name summary")
        .setIcon(Image.newBuilder().setUrl("https://example.org/$id.png"))
        .build()

    private fun handleRpc(req: GrpcTestRequest): GrpcTestResponse {
        seenRequests.add(req)
        return when (req.path) {
            "/accrescent.appstore.v1.AppService/ListAppListings" -> {
                val r = ListAppListingsRequest.parseFrom(req.payload)
                val builder = ListAppListingsResponse.newBuilder()
                val msg =
                    if (r.pageToken == "p2") {
                        builder.addListings(listing("app.gamma", "Gamma")).build()
                    } else {
                        builder
                            .addListings(listing("app.beta", "Beta"))
                            .addListings(listing("app.alpha", "Alpha"))
                            .setNextPageToken("p2")
                            .build()
                    }
                GrpcTestResponse.Ok(msg.toByteArray(), gzip = compressResponses)
            }
            "/accrescent.appstore.v1.AppService/GetAppListing" -> {
                val r = GetAppListingRequest.parseFrom(req.payload)
                if (r.appId == "app.missing") {
                    GrpcTestResponse.TrailersOnlyError(GrpcStatusCode.NOT_FOUND, "no such app + café")
                } else {
                    val msg =
                        GetAppListingResponse
                            .newBuilder()
                            .setListing(listing(r.appId, "Alpha"))
                            .build()
                    GrpcTestResponse.Ok(msg.toByteArray(), gzip = compressResponses)
                }
            }
            "/accrescent.appstore.v1.AppService/GetAppPackageInfo" -> {
                GetAppPackageInfoRequest.parseFrom(req.payload)
                val msg =
                    GetAppPackageInfoResponse
                        .newBuilder()
                        .setPackageInfo(
                            PackageInfo
                                .newBuilder()
                                .setVersionCode(packageVersionCode)
                                .setVersionName("1.$packageVersionCode")
                                .build(),
                        ).build()
                GrpcTestResponse.Ok(msg.toByteArray(), gzip = compressResponses)
            }
            "/accrescent.appstore.v1.AppService/GetAppDownloadInfo" -> {
                val r = GetAppDownloadInfoRequest.parseFrom(req.payload)
                if (r.appId == "app.incompatible") {
                    GrpcTestResponse.ErrorInTrailers(
                        GrpcStatusCode.FAILED_PRECONDITION,
                        "no build for device + ABI",
                    )
                } else {
                    val msg =
                        GetAppDownloadInfoResponse
                            .newBuilder()
                            .setAppDownloadInfo(
                                AppDownloadInfo.newBuilder().addSplitDownloadInfo(
                                    SplitDownloadInfo
                                        .newBuilder()
                                        .setUrl("https://example.org/base.apk")
                                        .setDownloadSize(123)
                                        .build(),
                                ),
                            ).build()
                    GrpcTestResponse.Ok(msg.toByteArray(), gzip = compressResponses)
                }
            }
            "/accrescent.appstore.v1.AppService/GetAppUpdateInfo" -> {
                GetAppUpdateInfoRequest.parseFrom(req.payload)
                val msg =
                    if (!updateAvailable) {
                        GetAppUpdateInfoResponse.getDefaultInstance()
                    } else {
                        GetAppUpdateInfoResponse
                            .newBuilder()
                            .setAppUpdateInfo(
                                AppUpdateInfo.newBuilder().addSplitUpdateInfo(
                                    SplitUpdateInfo
                                        .newBuilder()
                                        .setApkUrl("https://example.org/update.apk")
                                        .setApkDownloadSize(55)
                                        .build(),
                                ),
                            ).build()
                    }
                GrpcTestResponse.Ok(msg.toByteArray(), gzip = compressResponses)
            }
            else -> GrpcTestResponse.TrailersOnlyError(GrpcStatusCode.UNIMPLEMENTED, "unknown path ${req.path}")
        }
    }

    @BeforeTest
    fun setUp() {
        packageVersionCode = 10L
        updateAvailable = true
        compressResponses = false
        seenRequests.clear()

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db =
            Room
                .inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        server = AccrescentGrpcTestServer(::handleRpc).also { it.start() }
        api = AccrescentApi(baseUrl = server.baseUrl)
        repo = AccrescentRepository(ctx, db, api)
    }

    @AfterTest
    fun tearDown() {
        repo.shutdown()
        server.close()
        db.close()
    }

    @Test
    fun `listApps maps the first page and keeps its token over real HTTP2`() =
        runBlocking {
            val page = repo.listApps()
            assertEquals(listOf("app.beta", "app.alpha"), page.apps.map { it.packageName })
            assertEquals("p2", page.nextPageToken)
            assertEquals(AppSource.ACCRESCENT, page.apps.first().source)
            assertEquals("Beta summary", page.apps.first().summary)
            assertEquals("https://example.org/app.beta.png", page.apps.first().iconUrl)

            val wire = seenRequests.single()
            assertEquals("POST", wire.headers[":method"])
            assertEquals("application/grpc", wire.headers["content-type"])
            assertEquals("trailers", wire.headers["te"])
        }

    @Test
    fun `allListings paginates to the end and sorts by name`() =
        runBlocking {
            val all = repo.allListings()
            assertEquals(listOf("Alpha", "Beta", "Gamma"), all.map { it.name })
            // Second call serves the cache: same result without another page load.
            assertEquals(all, repo.allListings())
        }

    @Test
    fun `search matches name package and summary over the full catalogue`() =
        runBlocking {
            assertEquals(listOf("app.gamma"), repo.search("amm").map { it.packageName })
            assertEquals(listOf("app.beta"), repo.search("APP.BETA").map { it.packageName })
            assertEquals(listOf("app.alpha"), repo.search("alpha summary").map { it.packageName })
            assertTrue(repo.search("nonexistent").isEmpty())
        }

    @Test
    fun `details merges listing package info and trust signer`() =
        runBlocking {
            db.accrescentTrustDao().upsertAll(
                listOf(AccrescentTrustEntity("app.alpha", "AB".repeat(32), 3L)),
            )
            val details = repo.details("app.alpha")
            assertEquals("Alpha", details?.name)
            assertEquals(10L, details?.versionCode)
            assertEquals("1.10", details?.versionName)
            assertEquals(listOf("ab".repeat(32)), details?.expectedSigners?.map { it.lowercase() })
        }

    @Test
    fun `details for a missing app fails soft to null`() =
        runBlocking {
            assertNull(repo.details("app.missing"))
        }

    @Test
    fun `api maps Trailers-Only NOT_FOUND and trailing-HEADERS FAILED_PRECONDITION with percent decoding`() =
        runBlocking {
            val notFound =
                assertFailsWith<AccrescentNotFoundException> {
                    api.getAppListing("app.missing", listOf("en"))
                }
            assertEquals("no such app + café", notFound.message)

            val attrs =
                DeviceAttributesProvider(
                    ApplicationProvider.getApplicationContext<Context>(),
                ).deviceAttributes()
            val incompat =
                assertFailsWith<IncompatibleDeviceException> {
                    api.getAppDownloadInfo("app.incompatible", attrs)
                }
            assertEquals("no build for device + ABI", incompat.message)
        }

    @Test
    fun `gzip-compressed gRPC response frames round-trip over HTTP2`() =
        runBlocking {
            compressResponses = true
            val page = repo.listApps()
            assertEquals(listOf("app.beta", "app.alpha"), page.apps.map { it.packageName })
            val info = api.getAppPackageInfo("app.alpha")
            assertEquals(10L, info.versionCode)
            assertEquals("1.10", info.versionName)
        }

    @Test
    fun `concurrent RPCs multiplex over one pooled HTTP2 connection`() =
        runBlocking {
            val results =
                (1..4)
                    .map { i -> async { api.getAppListing("app.$i", listOf("en")) } }
                    .awaitAll()
            assertEquals(listOf("app.1", "app.2", "app.3", "app.4"), results.map { it.appId })
            assertEquals(1, server.acceptedConnections.get(), "concurrent gRPC calls must share 1 HTTP/2 socket")
        }

    @Test
    fun `downloadInfo maps split urls and sizes`() =
        runBlocking {
            val splits = repo.downloadInfo("app.alpha")
            assertEquals(listOf(AccrescentSplit("https://example.org/base.apk", 123L)), splits)
        }

    @Test
    fun `updateInfo uses the package info version when it is newer`() =
        runBlocking {
            val update = repo.updateInfo("app.alpha", currentVersionCode = 5L)
            assertEquals(10L, update?.versionCode)
            assertEquals("1.10", update?.versionName)
            assertEquals(listOf(AccrescentSplit("https://example.org/update.apk", 55L)), update?.splits)
        }

    @Test
    fun `updateInfo falls back to current plus one when package info is not newer`() =
        runBlocking {
            packageVersionCode = 5L
            val update = repo.updateInfo("app.alpha", currentVersionCode = 5L)
            assertEquals(6L, update?.versionCode)
        }

    @Test
    fun `updateInfo is null when the service reports no update`() =
        runBlocking {
            updateAvailable = false
            assertNull(repo.updateInfo("app.alpha", currentVersionCode = 5L))
        }
}
