package com.vayunmathur.appstore.data

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import com.vayunmathur.appstore.data.security.ApkCertificates
import java.io.File
import java.net.InetSocketAddress
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * One pre-filtered first-party repo's import into the shared catalogue, against
 * a loopback signed repo: rows are replaced per repo, the repo's fingerprint and
 * last-sync are recorded, pre-filtered mirrors tag rows reproducible without any
 * extra index-v1 or third-party HTTP fetches, targetSdk filtering remains active
 * as defense-in-depth, a verified-but-empty index keeps previous rows, and a
 * failed sync leaves the cache untouched.
 */
@RunWith(RobolectricTestRunner::class)
class FDroidAppProviderSyncTest {

    private lateinit var server: HttpServer
    private lateinit var work: File
    private lateinit var db: AppDatabase
    private lateinit var provider: FDroidAppProvider
    private val servedIndex = AtomicReference<ByteArray>()
    private val entryRequests = AtomicInteger(0)
    private val v2Requests = AtomicInteger(0)
    private lateinit var repoUrl: String

    private fun indexWith(vararg packages: String): String =
        """{"packages": {${packages.joinToString(",")}}}"""

    /** Deterministic per-package signer fingerprint for the fixture index. */
    private fun signerFor(name: String): String =
        name.hashCode().toUInt().toString(16).padStart(8, '0').repeat(8)

    private fun pkg(name: String, file: String, targetSdk: Int = 35): String = """
        "com.example.$name": {
          "metadata": {"name": {"en-US": "$name"}},
          "versions": {"v1": {
            "added": 1000,
            "file": {"name": "/$file", "sha256": "${"aa".repeat(32)}", "size": 10},
            "manifest": {"versionName": "1.0", "versionCode": 1,
                         "usesSdk": {"targetSdkVersion": $targetSdk},
                         "signer": {"sha256": ["${signerFor(name)}"]}}
          }}
        }
    """.trimIndent()

    /** Sign [content] as [entryName] with the test keystore; returns the jar bytes. */
    private fun signJar(entryName: String, content: ByteArray, stem: String): ByteArray {
        val unsigned = File(work, "$stem-unsigned.jar")
        JarOutputStream(unsigned.outputStream()).use { out ->
            out.putNextEntry(JarEntry(entryName))
            out.write(content)
            out.closeEntry()
        }
        val keystore = File(work, "ks.jks")
        if (!keystore.exists()) {
            runTool(
                "keytool", "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "3650", "-keystore", keystore.absolutePath,
                "-storepass", "changeit", "-keypass", "changeit", "-dname", "CN=FDroid Test",
            )
        }
        val signed = File(work, "$stem.jar")
        signed.delete()
        runTool(
            "jarsigner", "-keystore", keystore.absolutePath, "-storepass", "changeit",
            "-signedjar", signed.absolutePath, unsigned.absolutePath, "test",
        )
        return signed.readBytes()
    }

    private fun runTool(tool: String, vararg args: String) {
        val exe = File(System.getProperty("java.home"), "bin/$tool")
        val process = ProcessBuilder(listOf(exe.absolutePath) + args)
            .redirectErrorStream(true).start()
        val output = process.inputStream.readAllBytes().decodeToString()
        assertEquals(0, process.waitFor(), "$tool failed: $output")
    }

    @BeforeTest
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        work = File.createTempFile("fdroid-provider", "dir").let { it.delete(); it.mkdirs(); it }
        servedIndex.set(indexWith(pkg("alpha", "alpha_1.apk")).toByteArray())

        val entryJson = """{"index": {"name": "index-v2.json", "sha256": "${ApkCertificates.sha256(servedIndex.get())}"}}"""
        rebuildEntry(entryJson)
    }

    private fun rebuildEntry(entryJson: String) {
        File(work, "entry.jar").writeBytes(signJar("entry.json", entryJson.toByteArray(), "entry"))
        val keystore = File(work, "ks.jks")
        val ks = KeyStore.getInstance(KeyStore.getDefaultType())
        keystore.inputStream().use { ks.load(it, "changeit".toCharArray()) }
        val fingerprint = ApkCertificates.sha256(ks.getCertificate("test").encoded)

        if (!::server.isInitialized) {
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/repo/entry.jar") { exchange ->
                entryRequests.incrementAndGet()
                val bytes = File(work, "entry.jar").readBytes()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.createContext("/repo/index-v2.json") { exchange ->
                v2Requests.incrementAndGet()
                val bytes = servedIndex.get()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            repoUrl = "http://127.0.0.1:${server.address.port}/repo"
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            provider = FDroidAppProvider(
                db,
                ctx,
                RepoDescriptor(
                    url = repoUrl,
                    displayName = "Test Repo",
                    pinnedFingerprint = fingerprint,
                    source = AppSource.FDROID,
                    preFilteredReproducible = true,
                ),
            )
        }
    }

    /** Point the signed entry at a new index, as a repo publish would. */
    private fun serveIndex(json: String) {
        servedIndex.set(json.toByteArray())
        val entryJson = """{"index": {"name": "index-v2.json", "sha256": "${ApkCertificates.sha256(servedIndex.get())}"}}"""
        rebuildEntry(entryJson)
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
        db.close()
        work.deleteRecursively()
    }

    @Test
    fun `sync imports rows, marks pre-filtered mirror reproducible, and records repo fingerprint`() = runTest {
        assertEquals(1, provider.syncIntoDb())
        assertEquals(1, provider.lastReproducibleCount)
        val row = db.cachedAppDao().byPackage("com.example.alpha")
        assertNotNull(row)
        assertEquals("alpha", row.name)
        assertEquals(repoUrl, row.repoUrl)
        assertTrue(row.reproducible)
        val repo = db.repoDao().all().single { it.url == repoUrl }
        assertTrue(repo.lastSync > 0L)
        assertEquals(64, repo.fingerprint?.length)
    }

    @Test
    fun `a later sync replaces only this repos rows`() = runTest {
        provider.syncIntoDb()
        db.cachedAppDao().upsert(
            UnifiedApp("com.example.other", AppSource.MODERN_APPS, "Other").toEntity(),
        )
        serveIndex(indexWith(pkg("beta", "beta_1.apk")))
        assertEquals(1, provider.syncIntoDb())
        assertNull(db.cachedAppDao().byPackage("com.example.alpha"))
        assertNotNull(db.cachedAppDao().byPackage("com.example.beta"))
        assertNotNull(db.cachedAppDao().byPackage("com.example.other"))
    }

    @Test
    fun `targetSdk floor remains enforced as defense-in-depth`() = runTest {
        serveIndex(
            indexWith(
                pkg("modern", "modern_1.apk", targetSdk = 35),
                pkg("legacy", "legacy_1.apk", targetSdk = 28),
            ),
        )
        assertEquals(1, provider.syncIntoDb())
        assertNotNull(db.cachedAppDao().byPackage("com.example.modern"))
        assertNull(db.cachedAppDao().byPackage("com.example.legacy"))
    }

    @Test
    fun `a verified but empty index keeps the cached rows`() = runTest {
        provider.syncIntoDb()
        serveIndex("""{"packages": {}}""")
        assertEquals(0, provider.syncIntoDb())
        assertNotNull(db.cachedAppDao().byPackage("com.example.alpha"))
    }

    @Test
    fun `a failed sync throws and leaves the cache untouched`() = runTest {
        provider.syncIntoDb()
        // Publish a new signed entry hash whose served index bytes do not match.
        servedIndex.set("{}".toByteArray())
        rebuildEntry("""{"index": {"name": "index-v2.json", "sha256": "${"ff".repeat(32)}"}}""")
        assertFailsWith<Exception> { provider.syncIntoDb() }
        assertNotNull(db.cachedAppDao().byPackage("com.example.alpha"))
    }

    @Test
    fun `unchanged entry hash skips downloading index-v2`() = runTest {
        assertEquals(1, provider.syncIntoDb())
        assertEquals(1, entryRequests.get())
        assertEquals(1, v2Requests.get())

        // Second sync with the same signed entry.json hash must verify entry.jar
        // and skip index-v2.json completely.
        assertEquals(1, provider.syncIntoDb())
        assertEquals(2, entryRequests.get())
        assertEquals(1, v2Requests.get(), "index-v2.json should be skipped when hash matches")
        assertNotNull(db.cachedAppDao().byPackage("com.example.alpha"))
    }

    @Test
    fun `unchanged entry hash still downloads when cached rows are absent`() = runTest {
        assertEquals(1, provider.syncIntoDb())
        assertEquals(1, v2Requests.get())

        // Clearing Room (or restoring a catalogue-stripped backup) forces a full fetch.
        db.cachedAppDao().clearAll()
        assertEquals(1, provider.syncIntoDb())
        assertEquals(2, v2Requests.get(), "index-v2.json must download when cache is empty")
        assertNotNull(db.cachedAppDao().byPackage("com.example.alpha"))
    }
}
