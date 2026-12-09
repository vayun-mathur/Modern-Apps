package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.data.UniflixDatabase
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.uniflixTransport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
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
 * M5: disabling the current default addon clears the stored default, so
 * the star never sits on a disabled addon that resolve silently skips.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AddonDefaultClearTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val repo get() = UniflixRepository.get(app)

    @BeforeTest fun setUp() {
        FakeAndroidKeyStore.install()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val db = Room.inMemoryDatabaseBuilder(app, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
        com.vayunmathur.library.util.databases[UniflixDatabase::class] = db
        UniflixRepository.resetInstanceForTest()
    }

    @AfterTest fun tearDown() { uniflixTransport = null }

    private fun await(timeoutMs: Long = 10_000, cond: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (runBlocking { cond() }) return
            Thread.sleep(20)
        }
        assertTrue(runBlocking { cond() }, "condition not met")
    }

    @Test fun disablingDefaultClearsStoredDefault() = runBlocking {
        val first = repo.installAddon(
            AddonEntity(
                manifestUrl = "https://a.example/manifest.json", baseUrl = "https://a.example",
                addonId = "a", name = "Alpha",
            ),
        )
        val second = repo.installAddon(
            AddonEntity(
                manifestUrl = "https://b.example/manifest.json", baseUrl = "https://b.example",
                addonId = "b", name = "Beta",
            ),
        )
        val vm = AddonsViewModel(app)
        val collectJob = CoroutineScope(Dispatchers.Main).launch { vm.addons.collect {} }
        try {
            await { vm.addons.first().size == 2 }
            val rows = vm.addons.first()
            val alpha = rows.first { it.entity.dbId == first.dbId }
            val beta = rows.first { it.entity.dbId == second.dbId }
            vm.setDefault(alpha)
            await { vm.addons.first().first { it.entity.dbId == first.dbId }.isDefault }
            // Disabling a non-default addon leaves the default alone.
            vm.setEnabled(beta, false)
            await { !vm.addons.first().first { it.entity.dbId == second.dbId }.entity.enabled }
            assertTrue(vm.addons.first().first { it.entity.dbId == first.dbId }.isDefault)
            // Disabling the default clears it.
            val alphaNow = vm.addons.first().first { it.entity.dbId == first.dbId }
            vm.setEnabled(alphaNow, false)
            await {
                val row = vm.addons.first().first { it.entity.dbId == first.dbId }
                !row.entity.enabled && !row.isDefault
            }
            assertEquals(false, vm.addons.first().any { it.isDefault })
        } finally {
            collectJob.cancel()
        }
    }
}
