package com.vayunmathur.communicate.service

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import android.service.quicksettings.Tile
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.domain.CallBlockingMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Quick Settings tile tests for [CallBlockingTileService]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CallBlockingTileServiceTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun idleMain() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private suspend fun awaitMode(prefs: CommunicatePrefs, expected: CallBlockingMode) {
        var waited = 0
        while (prefs.callBlockingModeAwait() != expected && waited < 5_000) {
            idleMain()
            delay(25)
            waited += 25
        }
        idleMain()
        assertEquals(expected, prefs.callBlockingModeAwait())
    }

    @Test
    fun `manifest declares CallBlockingTileService with quick settings permission`() {
        val info = app.packageManager.getServiceInfo(
            ComponentName(app, CallBlockingTileService::class.java),
            0,
        )
        assertTrue(info.exported)
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", info.permission)
    }

    @Test
    fun `tile reflects active mode subtitle and toggles cleanly between off and last active mode`() =
        runBlocking {
            val prefs = CommunicatePrefs.get(app)
            prefs.dataStore.removeKeys(
                listOf(
                    CommunicatePrefs.KEY_CALL_BLOCKING_MODE,
                    CommunicatePrefs.KEY_LAST_ACTIVE_CALL_BLOCKING_MODE,
                    CommunicatePrefs.KEY_BLOCK_HIDDEN_NUMBERS,
                    CommunicatePrefs.KEY_BLOCK_UNSAVED_NUMBERS,
                ),
            )

            val service = Robolectric.buildService(CallBlockingTileService::class.java).create().get()
            service.onTileAdded()
            service.onStartListening()
            idleMain()
            delay(50)
            idleMain()

            // Initial state: OFF -> inactive tile with "Off" subtitle.
            assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
            assertEquals("Call blocking", service.qsTile.label.toString())
            assertEquals("Off", service.qsTile.subtitle.toString())

            // Tap from initial OFF -> turns on BLOCK_NON_CONTACTS by default.
            service.onClick()
            awaitMode(prefs, CallBlockingMode.BLOCK_NON_CONTACTS)
            assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
            assertEquals("Block non-contacts", service.qsTile.subtitle.toString())

            // Tap again -> turns OFF and remembers BLOCK_NON_CONTACTS.
            service.onClick()
            awaitMode(prefs, CallBlockingMode.OFF)
            assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
            assertEquals("Off", service.qsTile.subtitle.toString())

            // Switch to BLOCK_HIDDEN via prefs, then onStartListening reflects it.
            prefs.setCallBlockingMode(CallBlockingMode.BLOCK_HIDDEN)
            service.onStartListening()
            idleMain()
            delay(50)
            idleMain()
            assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
            assertEquals("Block hidden numbers", service.qsTile.subtitle.toString())

            // Tap from BLOCK_HIDDEN -> OFF, then tap again -> restores BLOCK_HIDDEN.
            service.onClick()
            awaitMode(prefs, CallBlockingMode.OFF)
            assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
            assertEquals("Off", service.qsTile.subtitle.toString())

            service.onClick()
            awaitMode(prefs, CallBlockingMode.BLOCK_HIDDEN)
            assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
            assertEquals("Block hidden numbers", service.qsTile.subtitle.toString())

            CallBlockingTileService.requestRefresh(app)
            prefs.setCallBlockingMode(CallBlockingMode.OFF)
            // No controller.destroy(): Robolectric's ShadowTileService mishandles Service.onDestroy.
        }
}
