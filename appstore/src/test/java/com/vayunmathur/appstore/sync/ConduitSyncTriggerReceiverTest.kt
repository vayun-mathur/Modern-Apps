package com.vayunmathur.appstore.sync

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConduitSyncTriggerReceiverTest {

    @Test
    fun `handler fires only on phone for matching action and appstore appId`() {
        var calls = 0
        assertFalse(
            ConduitSyncTriggerHandler.handle(
                isWatch = true,
                action = ConduitSync.ACTION,
                appId = ConduitSyncTriggerHandler.APP_ID,
            ) { calls++ },
        )
        assertFalse(
            ConduitSyncTriggerHandler.handle(
                isWatch = false,
                action = "com.example.WRONG",
                appId = ConduitSyncTriggerHandler.APP_ID,
            ) { calls++ },
        )
        assertFalse(
            ConduitSyncTriggerHandler.handle(
                isWatch = false,
                action = ConduitSync.ACTION,
                appId = "notes",
            ) { calls++ },
        )
        assertFalse(
            ConduitSyncTriggerHandler.handle(
                isWatch = false,
                action = ConduitSync.ACTION,
                appId = null,
            ) { calls++ },
        )
        assertEquals(0, calls)

        assertTrue(
            ConduitSyncTriggerHandler.handle(
                isWatch = false,
                action = ConduitSync.ACTION,
                appId = "appstore",
            ) { calls++ },
        )
        assertEquals(1, calls)
    }

    @Test
    fun `manifest declares ConduitSyncTriggerReceiver exported under CONDUIT permission`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val intent = Intent(ConduitSync.ACTION).setPackage(app.packageName)
        val receivers = app.packageManager.queryBroadcastReceivers(intent, 0)
        val match = receivers.firstOrNull {
            it.activityInfo.name == ConduitSyncTriggerReceiver::class.java.name
        }
        assertNotNull(match, "ConduitSyncTriggerReceiver must be declared in AndroidManifest.xml")
        assertTrue(match.activityInfo.exported, "ConduitSyncTriggerReceiver must be exported")
        assertEquals(ConduitSync.PERMISSION, match.activityInfo.permission)
    }
}
