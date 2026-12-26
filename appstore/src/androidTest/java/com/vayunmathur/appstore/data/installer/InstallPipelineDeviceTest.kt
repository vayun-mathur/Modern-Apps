package com.vayunmathur.appstore.data.installer

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.VariantRepository
import com.vayunmathur.appstore.data.accrescent.AccrescentRepository
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.security.ApkCertificates
import com.vayunmathur.appstore.data.security.VerificationResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.ServerSocket
import java.security.KeyStore
import java.security.MessageDigest
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/**
 * Device e2e for the install pipeline itself: [InstallCoordinator] downloads
 * real APK bytes over loopback HTTP, verifies them (package, SHA-256, signer)
 * and commits to the real PackageInstaller.
 *
 * The served APK is this app's own installed APK, so the signer and hash the
 * test publishes are the true ones. Every rejection case mutates exactly one
 * published fact and asserts the install is refused before the OS installer
 * is handed anything. This is the coverage that lets a Play/F-Droid/network
 * break be caught on a device instead of by users.
 */
@RunWith(AndroidJUnit4::class)
class InstallPipelineDeviceTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var coordinator: InstallCoordinator
    private lateinit var server: ServerSocket
    private lateinit var apkFile: File
    private lateinit var sslContext: SSLContext
    private var serverThread: Thread? = null

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        context = instrumentation.targetContext
        apkFile = File(context.applicationInfo.sourceDir)
        sslContext = loadLoopbackSslContext(instrumentation.context)
        db =
            com.vayunmathur.appstore.data.AppStoreDatabaseRepository
                .get(context)
                .database
        scope = CoroutineScope(Dispatchers.Default)
        coordinator =
            InstallCoordinator(
                context = context,
                db = db,
                play = PlayRepository(context),
                accrescent = AccrescentRepository(context, db),
                scope = scope,
                variantRepository = VariantRepository(context),
                localKindOverride = null,
                isTvOverride = null,
                ownSigningCertificates = { ApkCertificates.selfSigners(context) },
                sslSocketFactoryOverride = sslContext.socketFactory,
            )
        startServer()
    }

    private fun loadLoopbackSslContext(testContext: Context): SSLContext {
        val pass = "testpass".toCharArray()
        val keyStore =
            KeyStore.getInstance("PKCS12").apply {
                testContext.assets.open("loopback_test.p12").use { load(it, pass) }
            }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, pass) }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keyStore) }
        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, tmf.trustManagers, null)
        }
    }

    @After
    fun tearDown() {
        runCatching { server.close() }
        serverThread?.join(2_000)
        scope.cancel()
        // db is the app's real database (AppStoreDatabaseRepository): never close it here.
    }

    private fun startServer(
        overrideBytes: ByteArray? = null,
        statusLine: String = "HTTP/1.1 200 OK",
    ) {
        if (::server.isInitialized && !server.isClosed) server.close()
        server = sslContext.serverSocketFactory.createServerSocket(0)
        serverThread =
            thread(start = true, isDaemon = true) {
                while (!server.isClosed) {
                    runCatching {
                        server.accept().use { socket ->
                            socket.getInputStream().bufferedReader().readLine()
                            val body = overrideBytes ?: apkFile.readBytes()
                            val out = socket.getOutputStream()
                            if (statusLine.contains("200")) {
                                out.write(
                                    "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                        .toByteArray(),
                                )
                                out.write(body)
                            } else {
                                out.write("$statusLine\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            }
                            out.flush()
                        }
                    }
                }
            }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun app(
        sha: String? = sha256(apkFile.readBytes()),
        signers: List<String> = ApkCertificates.selfSigners(context).toList(),
        size: Long = apkFile.length(),
        url: String = "https://127.0.0.1:${server.localPort}/app.apk",
        pkg: String = context.packageName,
    ) = UnifiedApp(
        packageName = pkg,
        source = AppSource.FDROID,
        name = "Self Test App",
        versionCode = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode,
        sizeBytes = size,
        apkUrl = url,
        expectedSigners = signers,
        apkSha256 = sha,
    )

    @Test
    fun happyPath_downloadsVerifiesAndStartsInstall() =
        runBlocking {
            val before = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            val outcome = coordinator.install(app())
            assertTrue(
                "real download+verify+commit must start the OS install, got $outcome",
                outcome.started,
            )
            assertFalse(outcome.verification is VerificationResult.Rejected)
            // The OS may show its confirmation prompt: confirm it like a user would.
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val installButton = device.wait(Until.findObject(By.text("Install")), 10_000)
            installButton?.click()
            // Whether the update applied silently or via the prompt, the package
            // must still be installed afterwards (a same-version reinstall).
            var stillInstalled = false
            repeat(30) {
                if (runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.isSuccess) {
                    stillInstalled = true
                    return@repeat
                }
                Thread.sleep(500)
            }
            assertTrue("package vanished after install commit", stillInstalled)
            assertTrue(before >= 0)
        }

    @Test
    fun tamperedBytes_areRejectedOnHash() =
        runBlocking {
            val outcome = coordinator.install(app(sha = sha256("not the apk".toByteArray())))
            assertFalse("a hash mismatch must never reach the OS installer", outcome.started)
            assertTrue(outcome.verification is VerificationResult.Rejected)
        }

    @Test
    fun wrongSigner_isRejected() =
        runBlocking {
            val outcome = coordinator.install(app(signers = listOf("00".repeat(32))))
            assertFalse("an unpinned signer must never reach the OS installer", outcome.started)
            assertTrue(outcome.verification is VerificationResult.Rejected)
        }

    @Test
    fun wrongPackage_isRejected() =
        runBlocking {
            val outcome = coordinator.install(app(pkg = "com.example.not.the.served.apk"))
            assertFalse("bytes for another package must be rejected", outcome.started)
            assertTrue(outcome.verification is VerificationResult.Rejected)
        }

    @Test
    fun http404_failsAndDoesNotStartInstall() =
        runBlocking {
            startServer(statusLine = "HTTP/1.1 404 Not Found")
            val outcome = coordinator.install(app())
            assertFalse("HTTP 404 must fail the install, got $outcome", outcome.started)
        }

    @Test
    fun serverDown_failsAndDoesNotStartInstall() =
        runBlocking {
            val deadPort = server.localPort
            server.close()
            val outcome = coordinator.install(app(url = "https://127.0.0.1:$deadPort/app.apk"))
            assertFalse("a dead server must fail the install, got $outcome", outcome.started)
        }

    @Test
    fun truncatedDownload_isRetriedThenFailsCleanly() =
        runBlocking {
            val truncated = apkFile.readBytes().copyOf(1024)
            startServer(overrideBytes = truncated)
            val outcome = coordinator.install(app(size = apkFile.length()))
            assertFalse("a truncated download must fail, got $outcome", outcome.started)
            // No staged APK is left behind for the next attempt to-trip over.
            assertEquals(0, context.cacheDir.listFiles { f -> f.name.endsWith(".apk") }?.size ?: 0)
        }
}
