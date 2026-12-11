package com.vayunmathur.everysync.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class EverysyncPrefsTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun normalizeIntervalRecoversCorruptAndMissingValues() {
        assertEquals(EverysyncPrefs.DEFAULT_INTERVAL_MINUTES, EverysyncPrefs.normalizeInterval(null))
        assertEquals(EverysyncPrefs.DEFAULT_INTERVAL_MINUTES, EverysyncPrefs.normalizeInterval(0L))
        assertEquals(EverysyncPrefs.DEFAULT_INTERVAL_MINUTES, EverysyncPrefs.normalizeInterval(-30L))
        assertEquals(EverysyncPrefs.DEFAULT_INTERVAL_MINUTES, EverysyncPrefs.normalizeInterval(14L))
        assertEquals(15L, EverysyncPrefs.normalizeInterval(15L))
        assertEquals(120L, EverysyncPrefs.normalizeInterval(120L))
    }

    @Test
    fun normalizeConflictPolicyRecoversCorruptValues() {
        assertEquals(EverysyncPrefs.CONFLICT_LWW, EverysyncPrefs.normalizeConflictPolicy(null))
        assertEquals(EverysyncPrefs.CONFLICT_LWW, EverysyncPrefs.normalizeConflictPolicy(""))
        assertEquals(EverysyncPrefs.CONFLICT_LWW, EverysyncPrefs.normalizeConflictPolicy("corrupt_value"))
        assertEquals(EverysyncPrefs.CONFLICT_LWW, EverysyncPrefs.normalizeConflictPolicy(EverysyncPrefs.CONFLICT_LWW))
        assertEquals(
            EverysyncPrefs.CONFLICT_REMOTE,
            EverysyncPrefs.normalizeConflictPolicy(EverysyncPrefs.CONFLICT_REMOTE),
        )
        assertEquals(
            EverysyncPrefs.CONFLICT_LOCAL,
            EverysyncPrefs.normalizeConflictPolicy(EverysyncPrefs.CONFLICT_LOCAL),
        )
    }

    @Test
    fun persistedCorruptValuesRecoverOnReadAndFlow() =
        runBlocking {
            val ds = DataStoreUtils.getInstance(ctx)
            ds.setLong(EverysyncPrefs.KEY_INTERVAL, 3L)
            ds.setString(EverysyncPrefs.KEY_CONFLICT, "not_a_real_policy")

            assertEquals(EverysyncPrefs.DEFAULT_INTERVAL_MINUTES, EverysyncPrefs.intervalMinutesAwait(ctx))
            assertEquals(EverysyncPrefs.DEFAULT_INTERVAL_MINUTES, EverysyncPrefs.intervalFlow(ctx).first())
            assertEquals(EverysyncPrefs.CONFLICT_LWW, EverysyncPrefs.conflictPolicyAwait(ctx))
            assertEquals(EverysyncPrefs.CONFLICT_LWW, EverysyncPrefs.conflictPolicyFlow(ctx).first())

            EverysyncPrefs.setIntervalMinutes(ctx, 45L)
            EverysyncPrefs.setWifiOnly(ctx, true)
            EverysyncPrefs.setConflictPolicy(ctx, EverysyncPrefs.CONFLICT_LOCAL)

            assertEquals(45L, EverysyncPrefs.intervalMinutesAwait(ctx))
            assertEquals(true, EverysyncPrefs.wifiOnlyAwait(ctx))
            assertEquals(EverysyncPrefs.CONFLICT_LOCAL, EverysyncPrefs.conflictPolicyAwait(ctx))
            assertEquals(EverysyncPrefs.CONFLICT_LOCAL, EverysyncPrefs.conflictPolicyFlow(ctx).first())
        }
}
