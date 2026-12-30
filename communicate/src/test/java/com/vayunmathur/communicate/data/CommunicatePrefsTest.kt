package com.vayunmathur.communicate.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.domain.CallBlockingMode
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Call-blocking preferences: mode persistence, legacy migration, tile toggle, and blocklist. */
@RunWith(RobolectricTestRunner::class)
class CommunicatePrefsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private suspend fun clearBlockingKeys(prefs: CommunicatePrefs) {
        prefs.dataStore.removeKeys(
            listOf(
                CommunicatePrefs.KEY_CALL_BLOCKING_MODE,
                CommunicatePrefs.KEY_LAST_ACTIVE_CALL_BLOCKING_MODE,
                CommunicatePrefs.KEY_BLOCK_HIDDEN_NUMBERS,
                CommunicatePrefs.KEY_BLOCK_UNSAVED_NUMBERS,
            ),
        )
    }

    @Test
    fun `call blocking defaults to off and last active defaults to block non contacts`() =
        runTest {
            val prefs = CommunicatePrefs.from(DataStoreUtils.getInstance(context))
            clearBlockingKeys(prefs)
            assertEquals(CallBlockingMode.OFF, prefs.callBlockingModeAwait())
            assertFalse(prefs.callBlockingMode().isActive)
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.lastActiveCallBlockingModeAwait())
        }

    @Test
    fun `call blocking mode persists, mirrors synchronously, and streams`() =
        runTest {
            val prefs = CommunicatePrefs.from(DataStoreUtils.getInstance(context))
            clearBlockingKeys(prefs)

            prefs.setCallBlockingMode(CallBlockingMode.BLOCK_HIDDEN)
            assertEquals(CallBlockingMode.BLOCK_HIDDEN, prefs.callBlockingModeAwait())
            assertEquals(CallBlockingMode.BLOCK_HIDDEN, prefs.callBlockingMode())
            assertEquals(CallBlockingMode.BLOCK_HIDDEN, prefs.lastActiveCallBlockingModeAwait())

            prefs.setCallBlockingMode(CallBlockingMode.BLOCK_NON_CONTACTS)
            assertEquals(
                CallBlockingMode.BLOCK_NON_CONTACTS,
                prefs.callBlockingModeFlow().first { it == CallBlockingMode.BLOCK_NON_CONTACTS },
            )
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.lastActiveCallBlockingMode())

            clearBlockingKeys(prefs)
        }

    @Test
    fun `legacy boolean keys migrate seamlessly when call_blocking_mode is unset`() =
        runTest {
            val prefs = CommunicatePrefs.from(DataStoreUtils.getInstance(context))

            // legacy (false, false) -> OFF
            clearBlockingKeys(prefs)
            assertEquals(CallBlockingMode.OFF, prefs.callBlockingModeAwait())
            assertEquals(CallBlockingMode.OFF, prefs.callBlockingModeFlow().first())

            // legacy (blockUnknown = false, blockHidden = true) -> BLOCK_HIDDEN
            clearBlockingKeys(prefs)
            prefs.dataStore.setBoolean(CommunicatePrefs.KEY_BLOCK_HIDDEN_NUMBERS, true)
            assertEquals(CallBlockingMode.BLOCK_HIDDEN, prefs.callBlockingModeAwait())
            assertEquals(CallBlockingMode.BLOCK_HIDDEN, prefs.callBlockingMode())
            assertEquals(CallBlockingMode.BLOCK_HIDDEN, prefs.callBlockingModeFlow().first())

            // legacy (blockUnknown = true, blockHidden = false) -> BLOCK_NON_CONTACTS
            clearBlockingKeys(prefs)
            prefs.dataStore.setBoolean(CommunicatePrefs.KEY_BLOCK_UNSAVED_NUMBERS, true)
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.callBlockingModeAwait())
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.callBlockingMode())
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.callBlockingModeFlow().first())

            // legacy (blockUnknown = true, blockHidden = true) -> BLOCK_NON_CONTACTS
            clearBlockingKeys(prefs)
            prefs.dataStore.setBoolean(CommunicatePrefs.KEY_BLOCK_HIDDEN_NUMBERS, true)
            prefs.dataStore.setBoolean(CommunicatePrefs.KEY_BLOCK_UNSAVED_NUMBERS, true)
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.callBlockingModeAwait())
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.callBlockingMode())

            // Explicit new key overrides legacy keys.
            prefs.setCallBlockingMode(CallBlockingMode.OFF)
            assertEquals(CallBlockingMode.OFF, prefs.callBlockingModeAwait())
            assertEquals(CallBlockingMode.OFF, prefs.callBlockingMode())
            // Switching active -> OFF preserved the previous active mode for tile restore.
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.lastActiveCallBlockingModeAwait())

            clearBlockingKeys(prefs)
        }

    @Test
    fun `toggleCallBlockingMode cycles cleanly and remembers last active mode`() =
        runTest {
            val prefs = CommunicatePrefs.from(DataStoreUtils.getInstance(context))
            clearBlockingKeys(prefs)

            // Initial OFF -> BLOCK_NON_CONTACTS -> OFF -> BLOCK_NON_CONTACTS
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.toggleCallBlockingMode())
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.callBlockingModeAwait())
            assertEquals(CallBlockingMode.OFF, prefs.toggleCallBlockingMode())
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.lastActiveCallBlockingModeAwait())
            assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, prefs.toggleCallBlockingMode())

            // Switch to BLOCK_HIDDEN, then toggle OFF -> BLOCK_HIDDEN
            prefs.setCallBlockingMode(CallBlockingMode.BLOCK_HIDDEN)
            assertEquals(CallBlockingMode.OFF, prefs.toggleCallBlockingMode())
            assertEquals(CallBlockingMode.BLOCK_HIDDEN, prefs.lastActiveCallBlockingModeAwait())
            assertEquals(CallBlockingMode.BLOCK_HIDDEN, prefs.toggleCallBlockingMode())

            clearBlockingKeys(prefs)
        }

    @Test
    fun `blocked numbers round-trip, dedupe by canonical number, and remove`() = runTest {
        val prefs = CommunicatePrefs.from(DataStoreUtils.getInstance(context))
        prefs.removeBlockedNumber("+14155550102")
        assertEquals(emptySet(), prefs.blockedNumbersAwait())

        assertEquals("+14155550102", prefs.addBlockedNumber("+1 (415) 555-0102"))
        // Same number in another format is already blocked, not duplicated.
        prefs.addBlockedNumber("4155550102")
        assertEquals(setOf("+14155550102"), prefs.blockedNumbersAwait())
        assertEquals(setOf("+14155550102"), prefs.blockedNumbers())

        assertEquals(null, prefs.addBlockedNumber("not a number"))
        assertEquals(null, prefs.addBlockedNumber(""))

        prefs.removeBlockedNumber("415-555-0102")
        assertEquals(emptySet(), prefs.blockedNumbersAwait())
        assertEquals(emptySet(), prefs.blockedNumbersFlow().first())
    }

    @Test
    fun `dialer selected line defaults to null, persists, streams, and clears`() =
        runTest {
            val prefs = CommunicatePrefs.from(DataStoreUtils.getInstance(context))
            prefs.dataStore.removeKeys(listOf(CommunicatePrefs.KEY_DIALER_SELECTED_LINE))

            assertNull(prefs.dialerSelectedLineKeyAwait())
            assertNull(prefs.dialerSelectedLineKey())
            assertNull(prefs.dialerSelectedLineKeyFlow().first())

            prefs.setDialerSelectedLineKey("sim:2")
            assertEquals("sim:2", prefs.dialerSelectedLineKeyAwait())
            assertEquals("sim:2", prefs.dialerSelectedLineKey())
            assertEquals("sim:2", prefs.dialerSelectedLineKeyFlow().first { it == "sim:2" })

            prefs.setDialerSelectedLineKey("gv")
            assertEquals("gv", prefs.dialerSelectedLineKeyAwait())
            assertEquals("gv", prefs.dialerSelectedLineKeyFlow().first { it == "gv" })

            prefs.setDialerSelectedLineKey(null)
            assertNull(prefs.dialerSelectedLineKeyAwait())
            assertNull(prefs.dialerSelectedLineKey())
            assertNull(prefs.dialerSelectedLineKeyFlow().first { it == null })

            prefs.setDialerSelectedLineKey("   ")
            assertNull(prefs.dialerSelectedLineKeyAwait())

            prefs.dataStore.removeKeys(listOf(CommunicatePrefs.KEY_DIALER_SELECTED_LINE))
        }
}
