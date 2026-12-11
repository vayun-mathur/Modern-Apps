package com.vayunmathur.library.wearlink.conduit

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.os.Message
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import com.vayunmathur.library.wearlink.findfamily.wearRegionFor
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WearLinkAuditRegressionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun wearRegionForHandlesPartialNullCoordinatesSafely() {
        val people =
            listOf(
                WearPerson(id = 1L, name = "Unlocated", latE7 = null, lonE7 = 100),
                WearPerson(id = 2L, name = "HalfNull", latE7 = 100, lonE7 = null),
                WearPerson(id = 3L, name = "Self", latE7 = 374_220_000, lonE7 = -1_220_840_000, isSelf = true),
                WearPerson(id = 4L, name = "Peer", latE7 = 374_230_000, lonE7 = -1_220_830_000),
            )
        val region = wearRegionFor(people)
        assertTrue(region.hasCenter)
        assertEquals(374_220_000, region.centerLatE7)
        assertEquals(-1_220_840_000, region.centerLonE7)
        assertTrue(region.radiusM >= 200)
    }

    @Test
    fun clientNodeIsolatesThrowingListenerCallbacks() {
        val received = mutableListOf<String>()
        val listener =
            object : WearLinkListener {
                override fun onMessage(
                    path: String,
                    body: ByteArray,
                ) {
                    if (path == "/notes/boom") throw IllegalStateException("listener crash")
                    received.add("msg:$path")
                }

                override fun onData(
                    path: String,
                    body: ByteArray,
                ) {
                    if (path == "/notes/boom-data") throw IllegalStateException("data crash")
                    received.add("data:$path")
                }
            }
        val client = WearLinkClientNode(context, "notes", listener)

        fun msg(
            what: Int,
            path: String,
        ): Message =
            Message.obtain(null, what).apply {
                data =
                    Bundle().apply {
                        putString(ConduitProtocol.KEY_PATH, path)
                        putByteArray(ConduitProtocol.KEY_BODY, byteArrayOf(1))
                    }
            }

        assertTrue(client.handleConduitMessage(msg(ConduitProtocol.MSG_ON_MESSAGE, "/notes/boom")))
        assertTrue(client.handleConduitMessage(msg(ConduitProtocol.MSG_ON_MESSAGE, "/notes/ok")))
        assertTrue(client.handleConduitMessage(msg(ConduitProtocol.MSG_ON_DATA, "/notes/boom-data")))
        assertTrue(client.handleConduitMessage(msg(ConduitProtocol.MSG_ON_DATA, "/notes/ok-data")))
        assertEquals(listOf("msg:/notes/ok", "data:/notes/ok-data"), received)
    }

    @Test
    fun openOnPhoneLauncherHandlesActivityNotFoundException() {
        val throwingContext =
            object : ContextWrapper(context) {
                override fun startActivity(intent: Intent?) {
                    throw ActivityNotFoundException("No activity to handle $intent")
                }
            }
        val launched = OpenOnPhoneLauncher.launch(throwingContext, Any::class.java, "entity-not-found")
        assertFalse(launched)
    }
}
