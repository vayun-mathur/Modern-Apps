package com.vayunmathur.communicate.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.domain.CallBlockingSettings
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Call-blocking preferences (#955): default off, persist and stream. */
@RunWith(RobolectricTestRunner::class)
class CommunicatePrefsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private suspend fun reset(prefs: CommunicatePrefs) {
        prefs.setBlockHiddenNumbers(false)
        prefs.setBlockUnsavedNumbers(false)
    }

    @Test
    fun `call blocking defaults to off`() =
        runTest {
            val prefs = CommunicatePrefs.from(DataStoreUtils.getInstance(context))
            reset(prefs)
            assertEquals(CallBlockingSettings(), prefs.callBlockingAwait())
            assertFalse(prefs.callBlocking().anyEnabled)
        }

    @Test
    fun `call blocking choices persist and stream`() =
        runTest {
            val prefs = CommunicatePrefs.from(DataStoreUtils.getInstance(context))
            reset(prefs)
            prefs.setBlockHiddenNumbers(true)
            assertEquals(
                CallBlockingSettings(blockHiddenNumbers = true),
                prefs.callBlockingAwait(),
            )
            // Read-your-writes through the synchronous mirror.
            assertEquals(
                CallBlockingSettings(blockHiddenNumbers = true),
                prefs.callBlocking(),
            )
            prefs.setBlockUnsavedNumbers(true)
            assertEquals(
                CallBlockingSettings(blockHiddenNumbers = true, blockUnsavedNumbers = true),
                prefs.callBlockingFlow().first { it.blockUnsavedNumbers },
            )
            reset(prefs)
        }
}
