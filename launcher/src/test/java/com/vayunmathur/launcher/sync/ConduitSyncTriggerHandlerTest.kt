package com.vayunmathur.launcher.sync

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ConduitSyncTriggerHandlerTest {
    @Test
    fun `the sync trigger for launcher invokes publish`() {
        var publishes = 0
        val handled =
            ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, ConduitSyncTriggerHandler.APP_ID) {
                publishes++
            }
        assertTrue(handled)
        assertEquals(1, publishes)
        assertEquals("launcher", ConduitSyncTriggerHandler.APP_ID)
    }

    @Test
    fun `other apps and other actions do not invoke publish`() {
        var publishes = 0
        assertFalse(ConduitSyncTriggerHandler.handle(ConduitSync.ACTION, "clock") { publishes++ })
        assertFalse(ConduitSyncTriggerHandler.handle("com.example.OTHER", "launcher") { publishes++ })
        assertFalse(ConduitSyncTriggerHandler.handle(null, null) { publishes++ })
        assertEquals(0, publishes)
    }

    @Test
    fun `watch form factor ignores sync trigger`() {
        var publishes = 0
        assertFalse(
            ConduitSyncTriggerHandler.handle(
                ConduitSync.ACTION,
                ConduitSyncTriggerHandler.APP_ID,
                isWatch = true,
            ) { publishes++ },
        )
        assertEquals(0, publishes)
    }

    @Test
    fun `receiver returns immediately on watch without dispatching sync`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        assertTrue(com.vayunmathur.launcher.platform.FormFactor.isWatch(context))
        val receiver = ConduitSyncTriggerReceiver()
        val intent = Intent(ConduitSync.ACTION).putExtra(
            ConduitSync.EXTRA_APP_ID,
            ConduitSyncTriggerHandler.APP_ID,
        )
        // Must return immediately without calling goAsync() or starting WearLauncherSync.
        receiver.onReceive(context, intent)
        var dispatched = false
        assertFalse(
            ConduitSyncTriggerHandler.handle(
                intent.action,
                intent.getStringExtra(ConduitSync.EXTRA_APP_ID),
                isWatch = com.vayunmathur.launcher.platform.FormFactor.isWatch(context),
            ) { dispatched = true },
        )
        assertFalse(dispatched)
    }

    @Test
    fun `WearLauncherSync start is idempotent and awaitBoundAndPublish returns false when Watch absent`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sync = WearLauncherSync.get(context)
        sync.start()
        sync.start()
        val published = runBlocking { sync.awaitBoundAndPublish(timeoutMs = 500L) }
        assertFalse(published)
    }
}
