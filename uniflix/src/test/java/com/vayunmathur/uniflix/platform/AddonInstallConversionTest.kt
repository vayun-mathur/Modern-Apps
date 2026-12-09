package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.uniflix.data.UniflixDatabase
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.fakeHttpResponse
import com.vayunmathur.uniflix.data.uniflixTransport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/**
 * Cross-kind install: installing an id that already exists as the other
 * kind converts that single row (kind + source columns) instead of adding
 * a duplicate or leaving a hybrid row.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AddonInstallConversionTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: UniflixDatabase

    @BeforeTest fun setUp() {
        FakeAndroidKeyStore.install()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
        com.vayunmathur.library.util.databases[UniflixDatabase::class] = db
        UniflixRepository.resetInstanceForTest()
    }

    @AfterTest fun tearDown() {
        uniflixTransport = null
        runBlocking {
            for (addon in db.addonDao().observeAllOrdered().first()) {
                db.addonDao().deleteById(addon.dbId)
            }
        }
    }

    private fun repo() = UniflixRepository.get(app)

    private fun awaitDb(cond: suspend () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (runBlocking { cond() }) return true
            Thread.sleep(20)
        }
        return runBlocking { cond() }
    }

    private fun jsSource(id: String, version: String) =
        "// @uniflix-plugin id=$id name=\"Converted\" version=$version\n" +
            "function resolve(a){return '{}';}\nfunction servers(){return '[]';}"

    @Test fun jsThenUrlSameId_convertsSingleRowToHttp() {
        val vm = AddonsViewModel(app)
        vm.addJsPlugin(jsSource("shared.id", "1.0.0"))
        assertTrue(awaitDb { repo().addonByAddonId("shared.id") != null })
        val jsRow = runBlocking { repo().addonByAddonId("shared.id") }!!
        runBlocking { repo().setAddonConfig(jsRow.dbId, """{"username":"u"}""") }

        uniflixTransport = {
            fakeHttpResponse(
                200,
                """{"id":"shared.id","name":"Converted","version":"2.0",""" +
                    """"resources":["stream"],"types":["movie","series"]}""",
            )
        }
        vm.addByUrl("https://addons.example.com/shared/manifest.json")
        assertTrue(awaitDb { repo().addonByAddonId("shared.id")?.kind == "http" })

        val row = runBlocking { repo().addonByAddonId("shared.id") }!!
        assertEquals(1, runBlocking { repo().addonCount() })
        assertEquals(jsRow.dbId, row.dbId)
        assertEquals("http", row.kind)
        assertEquals("", row.jsSource)
        assertEquals("https://addons.example.com/shared", row.baseUrl)
        assertEquals("2.0", row.version)
        assertEquals("""{"username":"u"}""", row.configJson)
    }

    @Test fun addByUrl_firstAddReportsAdded_reAddReportsUpdated() {
        uniflixTransport = {
            fakeHttpResponse(
                200,
                """{"id":"shared.id","name":"Converted","version":"1.0",""" +
                    """"resources":["stream"],"types":["movie","series"]}""",
            )
        }
        val seen = mutableListOf<String>()
        val collectJob = kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
            com.vayunmathur.library.util.AppMessages.messages.collect { seen += it.text }
        }
        try {
            val vm = AddonsViewModel(app)
            vm.addByUrl("https://addons.example.com/shared/manifest.json")
            assertTrue(awaitDb { repo().addonByAddonId("shared.id") != null })
            assertTrue(awaitMessage(seen, "Added Converted v1.0"))
            vm.addByUrl("https://addons.example.com/shared/manifest.json")
            assertTrue(awaitMessage(seen, "Updated Converted v1.0"))
            assertEquals(1, runBlocking { repo().addonCount() })
        } finally {
            collectJob.cancel()
        }
    }

    private fun awaitMessage(seen: List<String>, text: String): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (text in seen) return true
            Thread.sleep(20)
        }
        return text in seen
    }

    @Test fun urlThenJsSameId_convertsSingleRowToJs() {
        uniflixTransport = {
            fakeHttpResponse(
                200,
                """{"id":"shared.id","name":"Converted","version":"1.0",""" +
                    """"resources":["stream"],"types":["movie","series"]}""",
            )
        }
        val vm = AddonsViewModel(app)
        vm.addByUrl("https://addons.example.com/shared/manifest.json")
        assertTrue(awaitDb { repo().addonByAddonId("shared.id") != null })
        val httpRow = runBlocking { repo().addonByAddonId("shared.id") }!!

        vm.addJsPlugin(jsSource("shared.id", "2.0.0"))
        assertTrue(awaitDb { repo().addonByAddonId("shared.id")?.kind == "js" })

        val row = runBlocking { repo().addonByAddonId("shared.id") }!!
        assertEquals(1, runBlocking { repo().addonCount() })
        assertEquals(httpRow.dbId, row.dbId)
        assertEquals("js", row.kind)
        assertEquals("", row.baseUrl)
        assertEquals("js:shared.id", row.manifestUrl)
        assertTrue(row.jsSource.contains("resolve"), row.jsSource)
        assertEquals("2.0.0", row.version)
    }
}
