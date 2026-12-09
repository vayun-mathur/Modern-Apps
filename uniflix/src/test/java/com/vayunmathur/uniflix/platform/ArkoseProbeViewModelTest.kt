package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.data.UniflixDatabase
import com.vayunmathur.uniflix.data.UniflixRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
 * Probe-path Arkose handling: a health probe whose re-login demands an
 * Arkose challenge must store the named guidance in lastError — never the
 * raw marker JSON (which carries the one-time blob).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ArkoseProbeViewModelTest {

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
            val addons = db.addonDao().observeAllOrdered().first()
            for (addon in addons) {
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

    @Test fun probe_arkoseMarker_storesNamedTextWithoutBlob() {
        val markerJson =
            """{"siteKey":"B0217B00-2CA4-41CC-925D-1EEB57BFFC2F","apiDomain":"https://a4gds3vfh.hbomax.com/v2","blob":"blob-secret-1234"}"""
        val source = "// @uniflix-plugin id=test.max name=\"Max\" version=1.0.0\n" +
            "function probe(c){ throw new Error('ARKOSE_CHALLENGE $markerJson'); }"
        val entity = runBlocking {
            repo().upsertAddon(
                AddonEntity(
                    manifestUrl = "js:test.max", baseUrl = "", addonId = "test.max",
                    name = "Max", kind = "js", jsSource = source,
                    configJson = """{"username":"u@example.com","password":"pw"}""",
                ),
            )
            repo().addonByManifestUrl("js:test.max")!!
        }
        val vm = AddonsViewModel(app)
        vm.testAddon(AddonRow(entity, isDefault = false))
        assertTrue(
            awaitDb { repo().addonById(entity.dbId)?.lastError != null },
            "probe failure did not store lastError",
        )
        val stored = runBlocking { repo().addonById(entity.dbId)?.lastError }.orEmpty()
        assertEquals(
            "Max needs a security check — open the Max addon and Sign in again to complete it",
            stored,
        )
        assertFalse(stored.contains("blob-secret-1234"), stored)
        assertFalse(stored.contains("ARKOSE_CHALLENGE"), stored)
        assertFalse(stored.contains("siteKey"), stored)
    }
}
