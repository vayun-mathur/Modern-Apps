package com.vayunmathur.tuner.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Tests for [TunerPrefs] corruption recovery, persistence, and [InstrumentCatalog.parseOrNull]. */
@RunWith(RobolectricTestRunner::class)
class TunerPrefsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val validIds = setOf("guitar-standard", "ukulele-gcea", "piano")

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun sanitizeInstrumentIdRecoversFromBlankAndUnknownValues() {
        assertEquals("guitar-standard", TunerPrefs.sanitizeInstrumentId(null, validIds))
        assertEquals("guitar-standard", TunerPrefs.sanitizeInstrumentId("", validIds))
        assertEquals("guitar-standard", TunerPrefs.sanitizeInstrumentId("   ", validIds))
        assertEquals("guitar-standard", TunerPrefs.sanitizeInstrumentId("corrupt-id", validIds))
        assertEquals("piano", TunerPrefs.sanitizeInstrumentId("  piano  ", validIds))
        assertEquals("ukulele-gcea", TunerPrefs.sanitizeInstrumentId("ukulele-gcea", validIds))
    }

    @Test
    fun saveAndAwaitRoundTripAndRecoverFromCorruptStoredId() =
        runBlocking {
            val ds = DataStoreUtils.getInstance(context)
            val prefs = TunerPrefs(ds, scope)

            ds.removeKeys(listOf(TunerPrefs.KEY_INSTRUMENT))
            assertEquals("guitar-standard", prefs.loadInstrumentIdAwait(validIds))

            prefs.saveInstrumentId("ukulele-gcea")
            waitUntil { prefs.loadInstrumentIdAwait(validIds) == "ukulele-gcea" }
            assertEquals("ukulele-gcea", prefs.loadInstrumentIdSnapshot(validIds))

            // Corrupt/unknown value stored on disk recovers cleanly to default.
            ds.setString(TunerPrefs.KEY_INSTRUMENT, "deleted-banjo-tuning")
            assertEquals("guitar-standard", prefs.loadInstrumentIdAwait(validIds))
            assertEquals("guitar-standard", prefs.loadInstrumentIdSnapshot(validIds))

            ds.removeKeys(listOf(TunerPrefs.KEY_INSTRUMENT))
        }

    @Test
    fun saveInstrumentIdCompletesEvenIfCallerScopeCancelsImmediately() =
        runBlocking {
            val ds = DataStoreUtils.getInstance(context)
            ds.removeKeys(listOf(TunerPrefs.KEY_INSTRUMENT))
            val ephemeralScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val prefs = TunerPrefs(ds, ephemeralScope)

            prefs.saveInstrumentId("ukulele-gcea")
            ephemeralScope.cancel()

            val reader = TunerPrefs(ds, scope)
            waitUntil { reader.loadInstrumentIdAwait(validIds) == "ukulele-gcea" }
            assertEquals("ukulele-gcea", reader.loadInstrumentIdAwait(validIds))

            ds.removeKeys(listOf(TunerPrefs.KEY_INSTRUMENT))
        }

    @Test
    fun parseOrNullHandlesMalformedAndEmptyCatalogs() {
        assertNull(InstrumentCatalog.parseOrNull("not json at all"))
        assertNull(InstrumentCatalog.parseOrNull("""{"instruments":[]}"""))
        val validJson =
            """{"instruments":[{"id":"x","familyId":"guitar","kind":"FRETTED",""" +
                """"strings":[{"openMidi":40,"label":"E"}],"fretCount":12,""" +
                """"analysis":{"minHz":80.0,"maxHz":1200.0}}]}"""
        val parsed = InstrumentCatalog.parseOrNull(validJson)
        assertNotNull(parsed)
        assertEquals("x", parsed.instruments.single().id)
    }

    private suspend fun waitUntil(predicate: suspend () -> Boolean) {
        repeat(50) {
            if (predicate()) return
            delay(20L)
        }
    }
}
