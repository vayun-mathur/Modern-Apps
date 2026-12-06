package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.uniflix.data.UniflixDatabase
import com.vayunmathur.uniflix.data.UniflixRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/**
 * Re-import end-to-end (task area 5): importing a `.js` file whose plugin
 * id is already installed replaces its source in place — dbId, config,
 * enabled state and priority are preserved, and no second row appears.
 * Driven through the real [AddonsViewModel.addJsPlugin] over an
 * in-memory Room database, mirroring the C9 harness.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PluginReimportE2ETest {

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

    private fun pluginSource(version: String, marker: String) =
        "// @uniflix-plugin id=e2e.reimport name=\"Reimport Plugin\" version=$version\n" +
            "// $marker\n" +
            "function resolve(a){return '{}';}\nfunction servers(){return '[]';}"

    @Test fun reimport_sameId_replacesSource_preservesRowState() {
        val vm = AddonsViewModel(app)
        vm.addJsPlugin(pluginSource("1.0.0", "v1-marker"))
        assertTrue(awaitDb { repo().addonByManifestUrl("js:e2e.reimport") != null })
        val installed = runBlocking { repo().addonByManifestUrl("js:e2e.reimport") }!!

        // User state accumulated on the row: saved config + disabled.
        runBlocking {
            repo().setAddonConfig(installed.dbId, """{"username":"u","cookie":"sess=1"}""")
            repo().setAddonEnabled(installed.dbId, false)
        }

        vm.addJsPlugin(pluginSource("2.0.0", "v2-marker"))
        assertTrue(awaitDb {
            repo().addonByManifestUrl("js:e2e.reimport")?.version == "2.0.0"
        })
        val updated = runBlocking { repo().addonByManifestUrl("js:e2e.reimport") }!!
        assertEquals(1, runBlocking { repo().addonCount() })
        assertEquals(installed.dbId, updated.dbId)
        assertEquals(installed.priority, updated.priority)
        assertEquals(false, updated.enabled)
        assertEquals("""{"username":"u","cookie":"sess=1"}""", updated.configJson)
        assertTrue(updated.jsSource.contains("v2-marker"), updated.jsSource)
        assertTrue(!updated.jsSource.contains("v1-marker"), updated.jsSource)
    }
}
