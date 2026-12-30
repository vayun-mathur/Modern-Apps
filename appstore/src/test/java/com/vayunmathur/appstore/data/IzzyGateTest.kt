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
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * IzzyOnDroid mirror sync: the first-party mirror on `static.maproj.org` pre-filters
 * upstream listings against reproducibility logs before signing and publishing, so
 * the client imports verified rows directly from `entry.jar` + `index-v2.json` and
 * tags them reproducible without contacting any third-party host.
 */
@RunWith(RobolectricTestRunner::class)
class IzzyGateTest {

    private lateinit var server: HttpServer
    private lateinit var work: File
    private lateinit var db: AppDatabase
    private lateinit var provider: FDroidAppProvider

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
        work = File.createTempFile("izzy-mirror", "dir").let { it.delete(); it.mkdirs(); it }
        val index = izzyIndexBytes()
        val (signedBytes, fingerprint) = createSignedEntryJar(index)
        val repoUrl = startIzzyServer(index, signedBytes)
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        provider = FDroidAppProvider(
            db,
            ctx,
            RepoDescriptor(
                url = repoUrl,
                displayName = "Izzy Test",
                pinnedFingerprint = fingerprint,
                source = AppSource.IZZY,
                preFilteredReproducible = true,
            ),
        )
    }

    private fun izzyIndexBytes(): ByteArray = """
            {"packages": {"com.example.izzyapp": {
              "metadata": {"name": {"en-US": "Izzy App"}},
              "versions": {"v1": {
                "added": 1000,
                "file": {"name": "/izzy_1.apk", "sha256": "${"aa".repeat(32)}", "size": 10},
                "manifest": {"versionName": "1.0", "versionCode": 1,
                             "usesSdk": {"targetSdkVersion": 35}}
              }}
            }}}
        """.trimIndent().toByteArray()

    private fun createSignedEntryJar(index: ByteArray): Pair<ByteArray, String> {
        val entryJson =
            """{"index": {"name": "index-v2.json", "sha256": "${ApkCertificates.sha256(index)}"}}"""
        val entryJar = File(work, "entry-unsigned.jar")
        JarOutputStream(entryJar.outputStream()).use { out ->
            out.putNextEntry(JarEntry("entry.json"))
            out.write(entryJson.toByteArray())
            out.closeEntry()
        }
        val keystore = File(work, "ks.jks")
        runTool(
            "keytool", "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-keysize", "2048",
            "-validity", "3650", "-keystore", keystore.absolutePath,
            "-storepass", "changeit", "-keypass", "changeit", "-dname", "CN=Izzy Test",
        )
        val signedJar = File(work, "entry.jar")
        runTool(
            "jarsigner", "-keystore", keystore.absolutePath, "-storepass", "changeit",
            "-signedjar", signedJar.absolutePath, entryJar.absolutePath, "test",
        )
        val ks = KeyStore.getInstance(KeyStore.getDefaultType())
        keystore.inputStream().use { ks.load(it, "changeit".toCharArray()) }
        val fingerprint = ApkCertificates.sha256(ks.getCertificate("test").encoded)
        return signedJar.readBytes() to fingerprint
    }

    private fun startIzzyServer(index: ByteArray, signedBytes: ByteArray): String {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/repo/entry.jar") { exchange ->
            exchange.sendResponseHeaders(200, signedBytes.size.toLong())
            exchange.responseBody.use { it.write(signedBytes) }
        }
        server.createContext("/repo/index-v2.json") { exchange ->
            exchange.sendResponseHeaders(200, index.size.toLong())
            exchange.responseBody.use { it.write(index) }
        }
        server.start()
        return "http://127.0.0.1:${server.address.port}/repo"
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
        db.close()
        work.deleteRecursively()
    }

    @Test
    fun `pre-filtered izzy mirror imports verified rows tagged reproducible without external fetches`() = runTest {
        assertEquals(1, provider.syncIntoDb())
        val row = db.cachedAppDao().byPackage("com.example.izzyapp")
        assertNotNull(row)
        assertEquals(AppSource.IZZY.name, row.source)
        assertTrue(row.reproducible)
        assertEquals(1, provider.lastReproducibleCount)
    }
}
