package com.vayunmathur.cast.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.cast.domain.CastDevice
import com.vayunmathur.cast.protocol.VideoCodec
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CastPrefsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `target round trips and sender id is stable`() =
        runTest {
            val device = CastDevice(id = "tv-9", friendlyName = "Den TV", host = "10.0.0.9", port = 4321)
            CastPrefs.setTarget(context, device)
            val read = CastPrefs.target(context)
            assertEquals("tv-9", read?.id)
            assertEquals("Den TV", read?.friendlyName)
            assertEquals("10.0.0.9", read?.host)
            assertEquals(4321, read?.port)

            val first = CastPrefs.senderId(context)
            val second = CastPrefs.senderId(context)
            assertTrue(first.isNotBlank())
            assertEquals(first, second)
        }

    @Test
    fun `device key round trips per receiver and rejects malformed lengths`() =
        runTest {
            assertNull(CastPrefs.deviceKey(context, "never-paired"))
            val key = ByteArray(32) { (it * 3).toByte() }
            CastPrefs.rememberDeviceKey(context, "tv-a", key)
            assertTrue(key.contentEquals(CastPrefs.deviceKey(context, "tv-a")))
            assertNull(CastPrefs.deviceKey(context, "tv-b"))

            // Malformed key lengths are rejected on write and treated as absent on read.
            CastPrefs.rememberDeviceKey(context, "tv-bad-write", ByteArray(4) { 1 })
            assertNull(CastPrefs.deviceKey(context, "tv-bad-write"))
            DataStoreUtils.getInstance(context).setByteArray("cast_paired_tv-corrupt", ByteArray(8) { 2 })
            assertNull(CastPrefs.deviceKey(context, "tv-corrupt"))
        }

    @Test
    fun `corrupt persisted target port recovers to null`() =
        runTest {
            val store = DataStoreUtils.getInstance(context)
            store.setString("cast_target_id", "tv-bad-port")
            store.setString("cast_target_host", "10.0.0.9")
            store.setLong("cast_target_port", 0L)
            assertNull(CastPrefs.target(context))
        }

    @Test
    fun `demoted codecs accumulate per receiver, ignore unknown names, and clear`() =
        runTest {
            assertTrue(CastPrefs.demotedCodecs(context, "tv-d").isEmpty())
            CastPrefs.demoteCodec(context, "tv-d", VideoCodec.Av1)
            CastPrefs.demoteCodec(context, "tv-d", VideoCodec.Hevc)
            CastPrefs.demoteCodec(context, "tv-d", VideoCodec.Av1)
            assertEquals(setOf(VideoCodec.Av1, VideoCodec.Hevc), CastPrefs.demotedCodecs(context, "tv-d"))
            assertTrue(CastPrefs.demotedCodecs(context, "other").isEmpty())
            CastPrefs.clearDemotedCodecs(context, "tv-d")
            assertTrue(CastPrefs.demotedCodecs(context, "tv-d").isEmpty())

            DataStoreUtils.getInstance(context).setString("cast_demoted_codecs_tv-junk", "NOPE,Av1,??")
            assertEquals(setOf(VideoCodec.Av1), CastPrefs.demotedCodecs(context, "tv-junk"))
        }

    @Test
    fun `notification ask flag persists`() =
        runTest {
            assertFalse(CastPrefs.hasAskedNotifications(context))
            CastPrefs.markNotificationsAsked(context)
            assertTrue(CastPrefs.hasAskedNotifications(context))
        }
}
