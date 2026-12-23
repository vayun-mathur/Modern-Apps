package com.vayunmathur.communicate.ui.call

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.telephony.TelephonyManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.CommunicateCallLogEntry
import com.vayunmathur.communicate.data.CommunicateCallType
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.call.CallCapabilities
import com.vayunmathur.communicate.data.call.InAppCallController
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.call.InAppCallState
import com.vayunmathur.communicate.data.deviceCountryIso
import com.vayunmathur.communicate.telephony.InAppCallForegroundService
import com.vayunmathur.communicate.ui.CallLogsContent
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** UI and notification rendering tests for offline unsaved caller details. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CallerLocationUiAndNotificationTest {

    @get:Rule
    val rule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private val noopController = object : InAppCallController {
        override fun answer() = Unit
        override fun reject() = Unit
        override fun hangup() = Unit
        override fun setMuted(muted: Boolean) = Unit
        override fun setSpeaker(on: Boolean) = Unit
    }

    @BeforeTest
    fun setUp() {
        InAppCallRegistry.onEnded("reset")
        InAppCallRegistry.clearEnded()
        InAppCallRegistry.videoController = null
        InAppCallRegistry.dtmfController = null
        InAppCallRegistry.holdController = null
        InAppCallRegistry.connection = null
        val tm = app.getSystemService(TelephonyManager::class.java)
        shadowOf(tm).setNetworkCountryIso("us")
        shadowOf(tm).setSimCountryIso("us")
    }

    @Test
    fun `deviceCountryIso prefers network over sim and normalizes case`() {
        val tm = app.getSystemService(TelephonyManager::class.java)
        shadowOf(tm).setNetworkCountryIso("ae")
        shadowOf(tm).setSimCountryIso("us")
        assertEquals("AE", deviceCountryIso(app))

        shadowOf(tm).setNetworkCountryIso("")
        shadowOf(tm).setSimCountryIso("gb")
        assertEquals("GB", deviceCountryIso(app))
    }

    @Test
    fun `call header shows offline location for unsaved incoming call and hides for saved contact`() {
        val unsavedState = InAppCallState(
            phase = InAppCallPhase.Incoming,
            line = CommunicateLine.Sim,
            peerId = "+14155550109",
            peerName = "+14155550109",
        )
        rule.setContent { CallHeader(state = unsavedState, showMonogram = true) }
        rule.onNodeWithText("+14155550109").assertIsDisplayed()
        rule.onNodeWithText("San Francisco, CA · United States").assertIsDisplayed()
    }

    @Test
    fun `call header hides offline location when caller is a saved contact`() {
        val savedState = InAppCallState(
            phase = InAppCallPhase.Incoming,
            line = CommunicateLine.Sim,
            peerId = "+14155550109",
            peerName = "Aisha Rahman",
        )
        rule.setContent { CallHeader(state = savedState, showMonogram = true) }
        rule.onNodeWithText("Aisha Rahman").assertIsDisplayed()
        rule.onNodeWithText("San Francisco, CA · United States").assertDoesNotExist()
    }

    @Test
    fun `call header shows toll free cue for unsaved toll free caller`() {
        val tollFreeState = InAppCallState(
            phase = InAppCallPhase.Incoming,
            line = CommunicateLine.GoogleVoice,
            peerId = "+18005550199",
            peerName = "+18005550199",
        )
        rule.setContent { CallHeader(state = tollFreeState, showMonogram = true) }
        rule.onNodeWithText("Toll-free · United States").assertIsDisplayed()
    }

    @Test
    fun `call logs show offline details for unsaved rows only`() {
        val entries = listOf(
            CommunicateCallLogEntry(
                id = 1L,
                displayName = "Alice",
                phoneNumber = "+14155550102",
                type = CommunicateCallType.Incoming,
                timestampMillis = 1_785_566_000_000L,
                durationSeconds = 65L,
            ),
            CommunicateCallLogEntry(
                id = 2L,
                displayName = null,
                phoneNumber = "+97145550100",
                type = CommunicateCallType.Missed,
                timestampMillis = 1_785_560_000_000L,
                durationSeconds = 0L,
            ),
        )
        rule.setContent { CallLogsContent(entries = entries, onCall = {}, onDelete = {}) }
        rule.onNodeWithText("Alice").assertIsDisplayed()
        rule.onNodeWithText("+14155550102").assertIsDisplayed()
        rule.onNodeWithText("San Francisco, CA · United States").assertDoesNotExist()
        rule.onNodeWithText("+97145550100").assertIsDisplayed()
        rule.onNodeWithText("Dubai · United Arab Emirates").assertIsDisplayed()
    }

    @Test
    fun `incoming call notification carries caller details for unsaved number only`() {
        InAppCallRegistry.bind(CommunicateLine.WhatsApp, noopController, CallCapabilities.AudioOnly)
        InAppCallRegistry.onCallStarting(
            line = CommunicateLine.WhatsApp,
            peerId = "14155550109@s.whatsapp.net",
            peerName = "+14155550109",
            isVideo = false,
            incoming = true,
        )
        val service = Robolectric.setupService(InAppCallForegroundService::class.java)
        service.onStartCommand(null, 0, 1)
        val unsavedNotification = shadowOf(service).lastForegroundNotification
        assertNotNull(unsavedNotification)
        assertEquals(
            "San Francisco, CA · United States",
            unsavedNotification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
        service.onDestroy()

        // Saved contact must not attach unsaved caller details to the notification.
        InAppCallRegistry.onEnded("reset")
        InAppCallRegistry.clearEnded()
        InAppCallRegistry.bind(CommunicateLine.Signal, noopController, CallCapabilities.AudioOnly)
        InAppCallRegistry.onCallStarting(
            line = CommunicateLine.Signal,
            peerId = "+14155550109",
            peerName = "Pat Lee",
            isVideo = false,
            incoming = true,
        )
        val savedService = Robolectric.setupService(InAppCallForegroundService::class.java)
        savedService.onStartCommand(null, 0, 2)
        val savedNotification = shadowOf(savedService).lastForegroundNotification
        assertNotNull(savedNotification)
        // CallStyle defaults EXTRA_TEXT to "Incoming call" when no unsaved caller details are attached.
        assertEquals(
            "Incoming call",
            savedNotification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
        savedService.onDestroy()
        assertNotNull(app.getSystemService(NotificationManager::class.java))
    }
}
