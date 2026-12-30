package com.vayunmathur.appstore.data.installer

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.DownloadCache
import com.vayunmathur.appstore.data.SplitFile
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.security.VerificationResult
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * Accrescent installs through [InstallCoordinator] via the F-Droid v2 mirror
 * direct-URL path: a missing download URL refuses before downloading, a 404
 * split fails the row, a signer mismatch rejects with Accrescent's signer
 * origin, and a split-APK set whose archive signer and SHA-256 match the signed
 * mirror index verifies and commits in one session.
 */
@RunWith(RobolectricTestRunner::class)
class InstallCoordinatorAccrescentTest {

    private lateinit var http: HttpServer
    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var coordinator: InstallCoordinator
    private lateinit var context: Context

    private val baseBytes = "accrescent-mirror-base-bytes".toByteArray()
    private val splitBytes = "accrescent-mirror-split-bytes!".toByteArray()

    private fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it) }

    private fun certHash(): String {
        val der = android.util.Base64.decode(CERT_A, android.util.Base64.DEFAULT)
        return sha256Hex(der)
    }

    @BeforeTest
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/base.apk") { exchange ->
            exchange.sendResponseHeaders(200, baseBytes.size.toLong())
            exchange.responseBody.use { it.write(baseBytes) }
        }
        http.createContext("/split.apk") { exchange ->
            exchange.sendResponseHeaders(200, splitBytes.size.toLong())
            exchange.responseBody.use { it.write(splitBytes) }
        }
        http.start()

        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        scope = CoroutineScope(Dispatchers.Unconfined)
        coordinator = InstallCoordinator(
            context = context,
            db = db,
            play = PlayRepository(context),
            scope = scope,
            ownSigningCertificates = { emptySet() },
        )
    }

    @AfterTest
    fun tearDown() {
        http.stop(0)
        scope.cancel()
        db.close()
    }

    private fun signingInfo(): SigningInfo {
        val der = android.util.Base64.decode(CERT_A, android.util.Base64.DEFAULT)
        val signingInfo = SigningInfo()
        val setSignatures = Shadows.shadowOf(signingInfo).javaClass
            .getDeclaredMethod("setSignatures", Array<Signature>::class.java)
        setSignatures.isAccessible = true
        setSignatures.invoke(Shadows.shadowOf(signingInfo), arrayOf(Signature(der)))
        return signingInfo
    }

    private fun registerArchive(pkg: String, staged: File) {
        val info = PackageInfo().apply {
            packageName = pkg
            @Suppress("DEPRECATION")
            versionCode = 7
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                sourceDir = staged.absolutePath
                targetSdkVersion = 35
            }
            this.signingInfo = signingInfo()
        }
        val shadow = Shadows.shadowOf(context.packageManager)
        val setter = shadow.javaClass.methods.first { it.name == "setPackageArchiveInfo" }
        setter.invoke(shadow, staged.absolutePath, info)
    }

    private fun mirrorApp(
        id: String,
        apkUrl: String? = "http://127.0.0.1:${http.address.port}/base.apk",
        splitUrl: String? = "http://127.0.0.1:${http.address.port}/split.apk",
        expectedSigners: List<String> = listOf(certHash()),
        apkSha256: String? = sha256Hex(baseBytes),
    ) = UnifiedApp(
        packageName = id,
        source = AppSource.ACCRESCENT,
        name = id,
        versionCode = 7L,
        repoUrl = DefaultRepos.ACCRESCENT.url,
        apkUrl = apkUrl,
        sizeBytes = baseBytes.size.toLong(),
        apkSha256 = apkSha256,
        expectedSigners = expectedSigners,
        containsSplit = splitUrl != null,
        splitFiles = splitUrl?.let {
            listOf(
                SplitFile(
                    fileName = "/$id-config.arm64_v8a.apk",
                    url = it,
                    sha256 = sha256Hex(splitBytes),
                    size = splitBytes.size.toLong(),
                ),
            )
        }.orEmpty(),
    )

    @Test
    fun `missing download url refuses before downloading`() = runBlocking {
        val outcome = coordinator.install(mirrorApp("app.nourl", apkUrl = null, splitUrl = null))
        assertFalse(outcome.started)
        val reason = (outcome.verification as VerificationResult.Rejected).reason
        assertTrue(reason.contains("no download"), reason)
        assertTrue(coordinator.stages.value["app.nourl"] is InstallStage.Failed)
    }

    @Test
    fun `a split that 404s fails the row`() = runBlocking {
        val outcome = coordinator.install(
            mirrorApp(
                "app.missing-file",
                splitUrl = "http://127.0.0.1:${http.address.port}/nope.apk",
            ),
        )
        assertFalse(outcome.started)
        assertTrue(coordinator.stages.value["app.missing-file"] is InstallStage.Failed)
    }

    @Test
    fun `signer mismatch rejects with Accrescent signer origin`() = runBlocking {
        val pkg = "app.wrongsigner"
        registerArchive(pkg, File(context.cacheDir, DownloadCache.apkName(pkg)))
        registerArchive(pkg, File(context.cacheDir, DownloadCache.splitApkName(pkg, 0)))

        val outcome = coordinator.install(mirrorApp(pkg, expectedSigners = listOf("00".repeat(32))))
        assertFalse(outcome.started)
        val reason = (outcome.verification as VerificationResult.Rejected).reason
        assertTrue(reason.contains("Accrescent's signed app list"), reason)
    }

    @Test
    fun `a split set matching the mirror index signer and hashes verifies and commits`() = runBlocking {
        val pkg = "app.verified"
        registerArchive(pkg, File(context.cacheDir, DownloadCache.apkName(pkg)))
        registerArchive(pkg, File(context.cacheDir, DownloadCache.splitApkName(pkg, 0)))

        val outcome = coordinator.install(mirrorApp(pkg))
        assertTrue(outcome.started, "install did not start: ${outcome.verification}")
        assertEquals(InstallStage.Installing, coordinator.stages.value[pkg])
    }

    private companion object {
        const val CERT_A = "MIICvTCCAaWgAwIBAgIED3lFmDANBgkqhkiG9w0BAQsFADAPMQ0wCwYDVQQDEwRUZXN0MB4XDTI2MTEwNzAyNTAyNFoXDTM2MTEwNDAyNTAyNFowDzENMAsGA1UEAxMEVGVzdDCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBALS7Wkz9gUndEJscrbEZgQHPQh7aVHnWFIXpw7yMZpLlI7QUBg8x8jZPJeHbWJXws/IW66dod0/QmqrG4y21i1KIQW5xwIPo3s3Igrs9ZnO05kd9Um9sgrcagAd4CjnUI0Um10AIogP6Bz6rUFL8WGDNvACq22bJDRaKVVIno7FuwgGQY+7Jrn73B4rQjyOM+PJtAnxNGBcDUVXa6CCGhU9DT/eYCtnjKlOVF8Pmflwe4LlrfYRqq7wJm2d+I6cZHwMX2coH9BwymuRCT4s6NnYkQZVYAvy8BFVI3jvK+Q259oDKDDZBLp+fHs9cUHJQ2TwnKH5rFH7tYXIwvkHgG5ECAwEAAaMhMB8wHQYDVR0OBBYEFM8ej83GSYbEXAs4JDW/shyQY5x1MA0GCSqGSIb3DQEBCwUAA4IBAQCboZxi2u+lovXniEQCy31XZhU+vKXr+u1lyHKREgy88rcDrXquapNJX0XpaJBSLFEc180j3Fr6vWst0JynJxjq7dFHqf7wDSLJQDysXEDEUr2+H6Edkjbw8Lju88uXrD7v7BgHSxsn1ffZ02FfzFKF6zC4M7pp2FkJj/1CdtW4JbfcH2RWqht8k7YSAvWgPm2hzroQzMHe3BxGsSj0t9+9F5GdBtZdnG+/i8iBcOvmk+r7p0xkWuH7qaZmcGqNrX9m31FnZMp9OWkwkCqc8yncKDJ89P810JAcVL6Fp0cBrUMACkNAH5nIpDxAfV1mDp0FW8mDYuW1qnNxg0zdPfWX"
    }
}
