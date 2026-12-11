package com.vayunmathur.games.hub.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.hub.data.HubPrefs
import com.vayunmathur.sdk.controller.ControllerHostInfo
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class PlayOnTvSessionTest {
    @Test
    fun sessionLifecycleAndDelegationDoNotCrash() =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val session = PlayOnTvSession.create(ctx)
            assertNotNull(session.state)
            assertNotNull(session.state.value)
            // Delegation when not joined/paired should be dropped/no-op in client, not crash.
            session.proveCode("123456")
            session.join("Ada")
            session.sendInput(1L, listOf(0f, 0f, 0f, 0f, 0f, 0f), 0, 0)
            session.leave()
            session.rescan()
            session.connect(ControllerHostInfo("tvx", "tvx", "TV", "127.0.0.1", 1, 1, "kart"))
            session.close()
        }

    @Test
    fun secondSessionReusesPersistedSenderId() =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val s1 = PlayOnTvSession.create(ctx)
            val firstId = s1.senderId
            s1.close()
            val s2 = PlayOnTvSession.create(ctx)
            assertEquals(firstId, s2.senderId)
            assertNotNull(s2.state.value)
            s2.close()
        }

    @Test
    fun hubPrefsPersistsValidDeviceKeysAndRejectsEmptyOnes() =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val prefs = HubPrefs(ctx)
            val key = byteArrayOf(1, 2, 3, 4)
            prefs.saveDeviceKey("tv-living", key)
            prefs.saveDeviceKey("tv-empty", byteArrayOf())
            prefs.saveDeviceKey("   ", key)
            val loaded = prefs.loadAllDeviceKeys()
            assertContentEquals(key, loaded["tv-living"])
            assertNull(loaded["tv-empty"])
        }
}
