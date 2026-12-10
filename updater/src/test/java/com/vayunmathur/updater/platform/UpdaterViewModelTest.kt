package com.vayunmathur.updater.platform

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.DataStoreUtils
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class UpdaterViewModelTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val store get() = DataStoreUtils.getInstance(app)
    private val fetchCount = AtomicInteger(0)

    @BeforeTest
    fun setUp() = runBlocking {
        TestSysProps.setRunningBuild(dateUtcSeconds = 1000L)
        store.setBoolean(UpdaterPreferences.AUTO_INSTALL, true)
        store.setBoolean(UpdaterPreferences.METERED_ALLOWED, false)
        store.setLong(UpdaterPreferences.LAST_CHECKED, 0L)
        store.setString(UpdaterPreferences.AVAILABLE_BUILD, "")
        store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, 0L)
        Unit
    }

    @AfterTest
    fun tearDown() {
        UpdateChecker.connectionOverride = null
        TestSysProps.reset()
    }

    private fun awaitState(vm: UpdaterViewModel, condition: (UpdaterUiState) -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition(vm.state)) return
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun fakeBody(body: String) {
        UpdateChecker.connectionOverride = { url ->
            fetchCount.incrementAndGet()
            FakeHttpsConnection(URL(url), 200, body.toByteArray())
        }
    }

    @Test
    fun `init loads the running build and the stored settings`() = runBlocking {
        store.setBoolean(UpdaterPreferences.AUTO_INSTALL, false)
        store.setBoolean(UpdaterPreferences.METERED_ALLOWED, true)
        store.setLong(UpdaterPreferences.LAST_CHECKED, 777L)
        val vm = UpdaterViewModel(app)
        awaitState(vm) { it.currentBuild == "2026090500" && it.lastCheckedMillis == 777L }
        assertTrue(vm.hasLoaded.value)
        assertEquals("2026090500", vm.state.currentBuild)
        assertFalse(vm.state.autoInstall)
        assertTrue(vm.state.meteredAllowed)
        assertEquals(777L, vm.state.lastCheckedMillis)
        assertFalse(vm.state.checking)
        assertNull(vm.state.available)
    }

    @Test
    fun `init restores an available update found before a restart`() = runBlocking {
        // The exact state a background check that found 2026090700 leaves behind, read by a
        // ViewModel created after the process died. Before the fix this restored only the
        // timestamp, so the screen claimed the still-old build was up to date.
        store.setLong(UpdaterPreferences.LAST_CHECKED, 777L)
        store.setString(UpdaterPreferences.AVAILABLE_BUILD, "2026090700")
        store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, 2000L)
        val vm = UpdaterViewModel(app)
        awaitState(vm) { it.available != null }
        assertEquals("2026090700", vm.state.available?.build)
        assertEquals(2000L, vm.state.available?.buildDateUtcSeconds)
        assertEquals(777L, vm.state.lastCheckedMillis)
    }

    @Test
    fun `init drops a persisted update that is no longer newer than the running build`() = runBlocking {
        // After the reboot into the found build, its date (1000) no longer beats the
        // running build's date (1000), so the persisted entry must not be offered again.
        store.setString(UpdaterPreferences.AVAILABLE_BUILD, "2026090700")
        store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, 1000L)
        val vm = UpdaterViewModel(app)
        awaitState(vm) { it.currentBuild == "2026090500" }
        assertNull(vm.state.available)
        repeat(100) {
            if (store.getStringAwait(UpdaterPreferences.AVAILABLE_BUILD).isNullOrEmpty()) return@runBlocking
            Thread.sleep(20)
        }
        assertTrue(store.getStringAwait(UpdaterPreferences.AVAILABLE_BUILD).isNullOrEmpty())
    }

    @Test
    fun `init does not restore a persisted update that names the running build itself`() = runBlocking {
        // A persisted entry naming the build already running (2026090500) with a later
        // stored date must not be restored as an available update to itself, and the
        // stale entry is dropped like any other no-longer-newer one.
        store.setString(UpdaterPreferences.AVAILABLE_BUILD, "2026090500")
        store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, 2000L)
        val vm = UpdaterViewModel(app)
        awaitState(vm) { it.currentBuild == "2026090500" }
        assertNull(vm.state.available)
        repeat(100) {
            if (store.getStringAwait(UpdaterPreferences.AVAILABLE_BUILD).isNullOrEmpty()) return@runBlocking
            Thread.sleep(20)
        }
        assertTrue(store.getStringAwait(UpdaterPreferences.AVAILABLE_BUILD).isNullOrEmpty())
    }

    @Test
    fun `init does not restore a persisted update when the running build cannot be read`() = runBlocking {
        // The persisted entry names 2026090700, but with the running build unreadable
        // there is no way to know it is still newer: the device may already have
        // rebooted into exactly that build. Before the fix the restore passed
        // `current == null` straight through, so the screen offered 2026090700 as an
        // update even while running it. The entry itself must survive (a later init
        // that can read the build may still judge it newer), just not be offered.
        TestSysProps.set("ro.build.version.incremental", "")
        store.setLong(UpdaterPreferences.LAST_CHECKED, 777L)
        store.setString(UpdaterPreferences.AVAILABLE_BUILD, "2026090700")
        store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, 2000L)
        val vm = UpdaterViewModel(app)
        awaitState(vm) { it.lastCheckedMillis == 777L }
        assertTrue(vm.hasLoaded.value)
        assertNull(vm.state.available)
        assertEquals("2026090700", store.getStringAwait(UpdaterPreferences.AVAILABLE_BUILD))
        assertEquals(2000L, store.getLongAwait(UpdaterPreferences.AVAILABLE_BUILD_DATE))
    }

    @Test
    fun `check now surfaces an available update and stamps the check time`() {
        fakeBody("2026090700 2000 shiba stable")
        val vm = UpdaterViewModel(app)
        awaitState(vm) { it.currentBuild == "2026090500" }
        val before = System.currentTimeMillis()
        vm.checkNow()
        assertTrue(vm.state.checking)
        // A second tap while a check is in flight is a no-op.
        vm.checkNow()
        awaitState(vm) { !it.checking && it.available != null }
        assertEquals("2026090700", vm.state.available?.build)
        assertTrue(vm.state.lastCheckedMillis >= before)
        assertNull(vm.state.lastFailure)
        assertEquals(1, fetchCount.get())
        runBlocking {
            assertTrue((store.getLongAwait(UpdaterPreferences.LAST_CHECKED) ?: 0L) >= before)
            assertEquals("2026090700", store.getStringAwait(UpdaterPreferences.AVAILABLE_BUILD))
            assertEquals(2000L, store.getLongAwait(UpdaterPreferences.AVAILABLE_BUILD_DATE))
        }
    }

    @Test
    fun `check now clears the update when the device is up to date`() = runBlocking {
        store.setString(UpdaterPreferences.AVAILABLE_BUILD, "2026090700")
        store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, 2000L)
        fakeBody("2026090500 1000 shiba stable")
        val vm = UpdaterViewModel(app)
        awaitState(vm) { it.currentBuild == "2026090500" }
        vm.checkNow()
        awaitState(vm) { !it.checking && it.lastCheckedMillis > 0L }
        assertNull(vm.state.available)
        assertNull(vm.state.lastFailure)
        assertTrue(store.getStringAwait(UpdaterPreferences.AVAILABLE_BUILD).isNullOrEmpty())
        assertEquals(0L, store.getLongAwait(UpdaterPreferences.AVAILABLE_BUILD_DATE) ?: 0L)
    }

    @Test
    fun `check now records the failure reason verbatim`() {
        fakeBody("<html>portal</html>")
        val vm = UpdaterViewModel(app)
        awaitState(vm) { it.currentBuild == "2026090500" }
        vm.checkNow()
        awaitState(vm) { !it.checking && it.lastFailure != null }
        assertTrue(vm.state.lastFailure!!.contains("metadata line"), vm.state.lastFailure)
        assertNull(vm.state.available)
    }

    @Test
    fun `a failed check does not become up to date after a restart`() {
        fakeBody("<html>portal</html>")
        val vm = UpdaterViewModel(app)
        awaitState(vm) { it.currentBuild == "2026090500" }
        vm.checkNow()
        awaitState(vm) { !it.checking && it.lastFailure != null }
        assertEquals(0L, vm.state.lastCheckedMillis)
        runBlocking {
            assertEquals(0L, store.getLongAwait(UpdaterPreferences.LAST_CHECKED) ?: 0L)
        }
        // A fresh ViewModel (the post-restart one) must not read a stamped time and
        // report the device up to date: no check has ever succeeded.
        val restarted = UpdaterViewModel(app)
        awaitState(restarted) { it.currentBuild == "2026090500" }
        assertEquals(0L, restarted.state.lastCheckedMillis)
        assertNull(restarted.state.available)
    }

    @Test
    fun `toggles update state immediately and persist`() = runBlocking {
        val vm = UpdaterViewModel(app)
        awaitState(vm) { it.currentBuild == "2026090500" }
        vm.setAutoInstall(false)
        assertFalse(vm.state.autoInstall)
        vm.setMeteredAllowed(true)
        assertTrue(vm.state.meteredAllowed)
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (store.getBooleanAwait(UpdaterPreferences.AUTO_INSTALL, true) == false &&
                store.getBooleanAwait(UpdaterPreferences.METERED_ALLOWED, false)
            ) return@runBlocking
            Thread.sleep(20)
        }
        assertFalse(store.getBooleanAwait(UpdaterPreferences.AUTO_INSTALL, true))
        assertTrue(store.getBooleanAwait(UpdaterPreferences.METERED_ALLOWED, false))
        assertNotNull(vm.state)
    }
}
