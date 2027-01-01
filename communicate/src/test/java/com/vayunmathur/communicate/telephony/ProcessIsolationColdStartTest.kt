package com.vayunmathur.communicate.telephony

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.call.WebRtcInit
import com.vayunmathur.communicate.data.call.WebRtcProcessClient
import com.vayunmathur.communicate.data.googlevoice.call.GoogleVoiceCallManager
import com.vayunmathur.communicate.data.signal.SignalAuthData
import com.vayunmathur.communicate.data.signal.SignalClient
import com.vayunmathur.communicate.data.signal.SignalDatabase
import com.vayunmathur.communicate.data.signal.e2e.SignalE2E
import com.vayunmathur.communicate.data.whatsapp.WhatsAppEvent
import com.vayunmathur.communicate.data.whatsapp.WhatsAppProtocol
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppCallManager
import com.vayunmathur.communicate.service.RoomRawProtocolStore
import com.vayunmathur.communicate.service.WebRtcProcessService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Deterministic cold-start and manifest verification for `:webrtc` process isolation, plus
 * regression check that the removed `SignalCryptoIsolatedService` and `SignalNetProcessService`
 * helper processes are no longer declared in the merged manifest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProcessIsolationColdStartTest {

    private companion object {
        const val FIXED_OWN_JID = "15550001111@s.whatsapp.net"
        const val FIXED_STANZA_ID = "stanza-fixed-01"
    }

    private val noopWaBridge = object : WhatsAppCallManager.Bridge {
        override val ownJid: String = FIXED_OWN_JID
        override fun newId(): String = FIXED_STANZA_ID
        override suspend fun sendCallStanza(node: WhatsAppProtocol.Node): Boolean = false
        override suspend fun encryptCallKey(
            toJid: String,
            paddedCallKey: ByteArray,
        ): List<WhatsAppProtocol.ParticipantEnc> = emptyList()
        override suspend fun decryptCallKey(
            senderJid: String,
            encType: String,
            ciphertext: ByteArray,
        ): ByteArray? = null
        override fun emit(event: WhatsAppEvent) = Unit
        override fun resolveName(jid: String): String? = null
    }

    @Test
    fun startupInits_leaveWebRtcHelperProcessCold() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)

        WebRtcProcessClient.init(app)
        GoogleVoiceCallManager.init(app)
        WhatsAppCallManager.init(app, noopWaBridge)
        SignalClient.init(app)

        // Constructing SignalE2E and RoomRawProtocolStore must trigger zero helper-process binds.
        val db = Room.inMemoryDatabaseBuilder(app, SignalDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        try {
            val store = RoomRawProtocolStore(db)
            val e2e = SignalE2E(db, SignalAuthData(phoneNumber = "+15550001111"))
            assertNotNull(store)
            assertNotNull(e2e)
        } finally {
            db.close()
        }

        assertEquals(0, WebRtcProcessClient.bindAttemptCount())
        assertFalse(WebRtcProcessClient.isBound)
        assertTrue(shadowApp.boundServiceConnections.isEmpty())
        assertFalse(WebRtcInit.isInitialized())
    }

    @Test
    fun mergedManifest_declaresOnlyWebRtcHelperService() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pm = app.packageManager

        val webrtc = pm.getServiceInfo(
            ComponentName(app, WebRtcProcessService::class.java),
            PackageManager.MATCH_DISABLED_COMPONENTS,
        )
        assertFalse(webrtc.exported)
        assertEquals("${app.packageName}:webrtc", webrtc.processName)

        assertFailsWith<PackageManager.NameNotFoundException> {
            pm.getServiceInfo(
                ComponentName(app.packageName, "com.vayunmathur.communicate.service.SignalCryptoIsolatedService"),
                PackageManager.MATCH_DISABLED_COMPONENTS,
            )
        }
        assertFailsWith<PackageManager.NameNotFoundException> {
            pm.getServiceInfo(
                ComponentName(app.packageName, "com.vayunmathur.communicate.service.SignalNetProcessService"),
                PackageManager.MATCH_DISABLED_COMPONENTS,
            )
        }
    }
}
