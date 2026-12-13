package com.vayunmathur.appstore.data

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import com.vayunmathur.appstore.data.security.ApkCertificates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.InetSocketAddress
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Parallel offline repo sync and source-precedence guarantees:
 *  - enabled repos fetch/verify/parse concurrently (a two-party barrier inside
 *    the loopback server proves both requests overlap in flight);
 *  - DB writes apply in strict precedence order (higher-priority Modern Apps
 *    wins shared package names even when Proprietary finishes downloading later);
 *  - an unchanged higher-priority repo's cached rows stay protected when a
 *    lower-priority repo publishes a new index containing the same package.
 */
@RunWith(RobolectricTestRunner::class)
class CatalogParallelSyncTest {
    private lateinit var server: HttpServer
    private lateinit var work: File
    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var fingerprint: String
    private lateinit var propDescriptor: RepoDescriptor
    private lateinit var modernDescriptor: RepoDescriptor

    private val propEntry = AtomicReference<ByteArray>()
    private val propIndex = AtomicReference<ByteArray>()
    private val modernEntry = AtomicReference<ByteArray>()
    private val modernIndex = AtomicReference<ByteArray>()
    private val propV2Hits = AtomicInteger(0)
    private val modernV2Hits = AtomicInteger(0)

    @Volatile
    private var entryBarrier: CountDownLatch? = null

    @Volatile
    private var propV2Gate: CountDownLatch? = null

    private fun pkg(
        pkgName: String,
        displayName: String,
        file: String,
    ): String =
        """
        "$pkgName": {
          "metadata": {"name": {"en-US": "$displayName"}},
          "versions": {"v1": {
            "added": 1000,
            "file": {"name": "/$file", "sha256": "${"aa".repeat(32)}", "size": 10},
            "manifest": {"versionName": "1.0", "versionCode": 1,
                         "usesSdk": {"targetSdkVersion": 35}}
          }}
        }
        """.trimIndent()

    private fun indexJson(vararg entries: String): ByteArray =
        """{"packages": {${entries.joinToString(",")}}}""".toByteArray()

    private fun signEntryFor(
        indexBytes: ByteArray,
        stem: String,
    ): ByteArray {
        val entryJson =
            """{"index": {"name": "index-v2.json", "sha256": "${ApkCertificates.sha256(indexBytes)}"}}"""
        val unsigned = File(work, "$stem-unsigned.jar")
        JarOutputStream(unsigned.outputStream()).use { out ->
            out.putNextEntry(JarEntry("entry.json"))
            out.write(entryJson.toByteArray())
            out.closeEntry()
        }
        val keystore = File(work, "ks.jks")
        if (!keystore.exists()) {
            runTool(
                "keytool",
                "-genkeypair",
                "-alias",
                "test",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                "3650",
                "-keystore",
                keystore.absolutePath,
                "-storepass",
                "changeit",
                "-keypass",
                "changeit",
                "-dname",
                "CN=Parallel Test",
            )
        }
        val signed = File(work, "$stem.jar").apply { delete() }
        runTool(
            "jarsigner",
            "-keystore",
            keystore.absolutePath,
            "-storepass",
            "changeit",
            "-signedjar",
            signed.absolutePath,
            unsigned.absolutePath,
            "test",
        )
        return signed.readBytes()
    }

    private fun runTool(
        tool: String,
        vararg args: String,
    ) {
        val exe = File(System.getProperty("java.home"), "bin/$tool")
        val process =
            ProcessBuilder(listOf(exe.absolutePath) + args)
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.readAllBytes().decodeToString()
        assertEquals(0, process.waitFor(), "$tool failed: $output")
    }

    @BeforeTest
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        work =
            File.createTempFile("catalog-parallel", "dir").let {
                it.delete()
                it.mkdirs()
                it
            }
        db =
            Room
                .inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        scope = CoroutineScope(Dispatchers.IO)

        val propBytes =
            indexJson(
                pkg("com.example.shared", "Shared Proprietary", "shared_prop.apk"),
                pkg("com.example.prop_only", "Prop Only", "prop_only.apk"),
            )
        val modernBytes =
            indexJson(
                pkg("com.example.shared", "Shared Modern", "shared_modern.apk"),
                pkg("com.example.modern_only", "Modern Only", "modern_only.apk"),
            )
        propIndex.set(propBytes)
        modernIndex.set(modernBytes)
        propEntry.set(signEntryFor(propBytes, "prop-entry"))
        modernEntry.set(signEntryFor(modernBytes, "modern-entry"))

        val ks = KeyStore.getInstance(KeyStore.getDefaultType())
        File(work, "ks.jks").inputStream().use { ks.load(it, "changeit".toCharArray()) }
        fingerprint = ApkCertificates.sha256(ks.getCertificate("test").encoded)

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/proprietary/entry.jar") { exchange ->
            entryBarrier?.let { barrier ->
                barrier.countDown()
                assertTrue(barrier.await(5, TimeUnit.SECONDS), "repos did not fetch concurrently")
            }
            val bytes = propEntry.get()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/proprietary/index-v2.json") { exchange ->
            propV2Hits.incrementAndGet()
            propV2Gate?.await(5, TimeUnit.SECONDS)
            val bytes = propIndex.get()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/modern/entry.jar") { exchange ->
            entryBarrier?.let { barrier ->
                barrier.countDown()
                assertTrue(barrier.await(5, TimeUnit.SECONDS), "repos did not fetch concurrently")
            }
            val bytes = modernEntry.get()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/modern/index-v2.json") { exchange ->
            modernV2Hits.incrementAndGet()
            val bytes = modernIndex.get()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            // Release Proprietary only after Modern finishes serving so Modern parses first.
            propV2Gate?.countDown()
        }
        server.start()

        val base = "http://127.0.0.1:${server.address.port}"
        propDescriptor =
            RepoDescriptor(
                url = "$base/proprietary",
                displayName = "Proprietary Test",
                pinnedFingerprint = fingerprint,
                source = AppSource.PROPRIETARY,
                supportsReproducibilityFeed = false,
            )
        modernDescriptor =
            RepoDescriptor(
                url = "$base/modern",
                displayName = "Modern Test",
                pinnedFingerprint = fingerprint,
                source = AppSource.MODERN_APPS,
                supportsReproducibilityFeed = false,
            )
    }

    @AfterTest
    fun tearDown() {
        entryBarrier?.countDown()
        propV2Gate?.countDown()
        scope.cancel()
        server.stop(0)
        db.close()
        work.deleteRecursively()
    }

    @Test
    fun `sync fetches enabled repos in parallel and preserves precedence order`(): Unit =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val catalog =
                CatalogRepository(
                    context = ctx,
                    db = db,
                    scope = scope,
                    descriptors = listOf(propDescriptor, modernDescriptor),
                )
            entryBarrier = CountDownLatch(2)
            propV2Gate = CountDownLatch(1)

            val steps = mutableListOf<SyncStep>()
            val report = catalog.sync(setOf(AppSource.PROPRIETARY, AppSource.MODERN_APPS)) { steps += it }

            assertFalse(report.anyFailed, "report=$report")
            assertEquals(2, report.proprietaryCount)
            assertEquals(2, report.modernCount)
            assertEquals(listOf(SyncStep.PROPRIETARY, SyncStep.MODERN_APPS), steps)

            val shared = db.cachedAppDao().byPackage("com.example.shared")
            assertNotNull(shared)
            assertEquals(AppSource.MODERN_APPS.name, shared.source)
            assertEquals("Shared Modern", shared.name)
            assertNotNull(db.cachedAppDao().byPackage("com.example.prop_only"))
            assertNotNull(db.cachedAppDao().byPackage("com.example.modern_only"))
        }

    @Test
    fun `updating lower priority repo preserves unchanged higher priority repo rows`(): Unit =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val catalog =
                CatalogRepository(
                    context = ctx,
                    db = db,
                    scope = scope,
                    descriptors = listOf(propDescriptor, modernDescriptor),
                )
            val first = catalog.sync(setOf(AppSource.PROPRIETARY, AppSource.MODERN_APPS))
            assertFalse(first.anyFailed)
            assertEquals(1, propV2Hits.get())
            assertEquals(1, modernV2Hits.get())

            // Publish a new Proprietary index while Modern Apps stays unchanged.
            val updatedProp =
                indexJson(
                    pkg("com.example.shared", "Shared Proprietary V2", "shared_prop_v2.apk"),
                    pkg("com.example.prop_only", "Prop Only", "prop_only.apk"),
                    pkg("com.example.prop_v2", "Prop V2", "prop_v2.apk"),
                )
            propIndex.set(updatedProp)
            propEntry.set(signEntryFor(updatedProp, "prop-entry-v2"))

            val second = catalog.sync(setOf(AppSource.PROPRIETARY, AppSource.MODERN_APPS))
            assertFalse(second.anyFailed)
            assertEquals(2, propV2Hits.get(), "changed Proprietary index must download")
            assertEquals(1, modernV2Hits.get(), "unchanged Modern Apps index must be skipped")

            // Proprietary's new row arrived, yet Modern Apps kept ownership of the shared package.
            assertNotNull(db.cachedAppDao().byPackage("com.example.prop_v2"))
            val shared = db.cachedAppDao().byPackage("com.example.shared")
            assertNotNull(shared)
            assertEquals(AppSource.MODERN_APPS.name, shared.source)
            assertEquals("Shared Modern", shared.name)
        }
}
