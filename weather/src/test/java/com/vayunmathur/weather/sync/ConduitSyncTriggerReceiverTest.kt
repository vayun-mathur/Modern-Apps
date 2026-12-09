package com.vayunmathur.weather.sync

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.Shadows
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@RunWith(AndroidJUnit4::class)
class ConduitSyncTriggerReceiverTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        Shadows.shadowOf(ctx.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, false)
    }

    @Test
    fun receiverIgnoresTriggerOnWatchFormFactor() {
        Shadows.shadowOf(ctx.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        val receiver = ConduitSyncTriggerReceiver()
        val intent =
            Intent(ConduitSync.ACTION).putExtra(
                ConduitSync.EXTRA_APP_ID,
                ConduitSyncTriggerHandler.APP_ID,
            )
        // Outside sendBroadcast, goAsync() returns null in Robolectric; reaching
        // the publish branch would NPE on pending.finish(). Returning cleanly
        // verifies the FormFactor.isWatch guard short-circuits on watches.
        receiver.onReceive(ctx, intent)
        assertEquals(0, WearWeatherSync.get(ctx).state.value.lastPublishedLocationCount)
    }

    @Test
    fun awaitBoundAndPublishReturnsFalseImmediatelyWhenWatchAppAbsent() =
        runTest {
            val sync = WearWeatherSync.get(ctx)
            // Watch conduit package is not installed in Robolectric, so start()
            // reports NotInstalled and awaitBoundAndPublish() returns false
            // without waiting out the full timeout.
            assertFalse(sync.awaitBoundAndPublish(timeoutMs = 5_000L))
            // Calling start() repeatedly is synchronized and safe.
            sync.start()
            sync.start()
        }
}
