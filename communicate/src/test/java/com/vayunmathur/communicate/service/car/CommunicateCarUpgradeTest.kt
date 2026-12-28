package com.vayunmathur.communicate.service.car

import android.app.Application
import android.content.res.Configuration
import androidx.car.app.HandshakeInfo
import androidx.car.app.HostInfo
import androidx.car.app.ICarHost
import androidx.car.app.Session
import androidx.car.app.model.CarColor
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.CommunicateCallLogEntry
import com.vayunmathur.communicate.data.CommunicateCallType
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.SmsMessage
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallState
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class CommunicateCarUpgradeTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val sessions = mutableListOf<CommunicateCarSession>()

    @After
    fun tearDown() {
        sessions.forEach { it.scope.cancel() }
        sessions.clear()
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun configuredSession(apiLevel: Int = 8): CommunicateCarSession {
        val session = CommunicateCarSession().also { sessions += it }
        val configure =
            Session::class.java.getDeclaredMethod(
                "configure",
                android.content.Context::class.java,
                HandshakeInfo::class.java,
                HostInfo::class.java,
                ICarHost::class.java,
                Configuration::class.java,
            )
        configure.isAccessible = true
        val carHost =
            java.lang.reflect.Proxy.newProxyInstance(
                javaClass.classLoader,
                arrayOf(ICarHost::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "asBinder" -> android.os.Binder()
                    "toString" -> "fake-car-host"
                    else -> null
                }
            } as ICarHost
        configure.invoke(
            session,
            app,
            HandshakeInfo("com.example.host", apiLevel),
            HostInfo("com.example.host", 1000),
            carHost,
            Configuration().apply {
                screenWidthDp = 800
                screenHeightDp = 480
                densityDpi = 160
            },
        )
        return session
    }

    @Test
    fun monogramInitialsColorAndBitmapAreDeterministic() {
        assertEquals("AR", CommunicateCarAvatars.monogramInitials("Alex Rivera"))
        assertEquals("M", CommunicateCarAvatars.monogramInitials("Mom"))
        assertEquals("#", CommunicateCarAvatars.monogramInitials("   "))
        assertEquals(
            CommunicateCarAvatars.monogramColor("Alex Rivera"),
            CommunicateCarAvatars.monogramColor("alex rivera"),
        )
        val bmp = CommunicateCarAvatars.monogramBitmap("Alex Rivera")
        assertEquals(128, bmp.width)
        assertEquals(128, bmp.height)
        assertNotNull(CommunicateCarAvatars.avatarIcon("Alex Rivera"))
    }

    @Test
    fun relativeTimestampsFormatGlanceably() {
        val now = FIXED_NOW_MS
        assertEquals("Just now", CommunicateCarAvatars.formatRelativeTimestamp(now - 15_000L, now))
        assertEquals("2m ago", CommunicateCarAvatars.formatRelativeTimestamp(now - 120_000L, now))
        assertEquals("3h ago", CommunicateCarAvatars.formatRelativeTimestamp(now - 3 * 3_600_000L, now))
        assertEquals("Yesterday", CommunicateCarAvatars.formatRelativeTimestamp(now - 30 * 3_600_000L, now))
        assertEquals("4d ago", CommunicateCarAvatars.formatRelativeTimestamp(now - 4 * 86_400_000L, now))
        assertEquals("", CommunicateCarAvatars.formatRelativeTimestamp(0L, now))
    }

    @Test
    fun threadConversationItemCarriesMonogramUnreadBadgeAndCallbacks() {
        val session = configuredSession(apiLevel = 8)
        val screen = CommunicateCarThreadListScreen(session.carContext, session)
        val thread =
            SmsThread(
                threadId = 42L,
                address = "+14155550100",
                displayName = "Alex Rivera",
                snippet = "On my way",
                timestampMillis = FIXED_NOW_MS - 120_000L,
                unreadCount = 3,
                line = CommunicateLine.Sim,
            )
        val item = screen.conversationItemFor(thread)
        assertEquals("Alex Rivera (3)", item.title.toString())
        assertNotNull(item.icon)
        assertEquals(1, item.messages.size)
        assertEquals(
            "On my way",
            item.messages
                .first()
                .body
                ?.toString(),
        )
    }

    @Test
    fun conversationQuickRepliesAndReadAloudScriptCoverDrivingUseCases() {
        assertEquals(
            listOf("On my way", "Can't talk right now", "Call you soon", "OK"),
            CommunicateCarConversationScreen.QUICK_REPLIES,
        )
        val script =
            CommunicateCarConversationScreen.buildReadAloudScript(
                threadTitle = "Alex Rivera",
                messages =
                    listOf(
                        SmsMessage(
                            1L,
                            10L,
                            "+14155550100",
                            "Running 5 mins late",
                            FIXED_NOW_MS - 60_000L,
                            false,
                            false,
                        ),
                        SmsMessage(2L, 10L, "+14155550100", "See you soon", FIXED_NOW_MS, true, true),
                    ),
                fallbackSnippet = "",
            )
        assertTrue(script.contains("Alex Rivera said: Running 5 mins late"))
        assertTrue(script.contains("You said: See you soon"))
    }

    @Test
    fun callCardRendersColoredActionsAndHoldSubtitle() {
        val session = configuredSession(apiLevel = 7)
        val screen = CommunicateCarCallScreen(session.carContext, session)

        val incoming =
            InAppCallState(
                phase = InAppCallPhase.Incoming,
                line = CommunicateLine.Sim,
                peerId = "+14155550199",
                peerName = "Priya Patel",
            )
        val incomingPane = screen.callCard(incoming)
        assertNotNull(incomingPane.pane.image)
        assertEquals(2, incomingPane.pane.actions.size)
        assertEquals(CarColor.GREEN, incomingPane.pane.actions[0].backgroundColor)
        assertEquals(CarColor.RED, incomingPane.pane.actions[1].backgroundColor)

        val held = incoming.copy(phase = InAppCallPhase.Active, held = true)
        assertEquals("On Hold", CommunicateCarAvatars.callStateSubtitle(held))
        val activePane = screen.callCard(held)
        assertEquals(2, activePane.pane.actions.size)
        assertEquals(CarColor.RED, activePane.pane.actions[1].backgroundColor)
        assertEquals(2, activePane.actionStrip?.actions?.size)
    }

    @Test
    fun frequentContactsRanksTopQuickDialFavorites() {
        val entries =
            listOf(
                CommunicateCallLogEntry(
                    1L,
                    "Sam",
                    "+14155550001",
                    CommunicateCallType.Outgoing,
                    FIXED_NOW_MS - 1_000L,
                    60L,
                ),
                CommunicateCallLogEntry(
                    2L,
                    "Mom",
                    "+14155550002",
                    CommunicateCallType.Incoming,
                    FIXED_NOW_MS - 2_000L,
                    90L,
                ),
                CommunicateCallLogEntry(
                    3L,
                    "Mom",
                    "+14155550002",
                    CommunicateCallType.Outgoing,
                    FIXED_NOW_MS - 3_000L,
                    120L,
                ),
                CommunicateCallLogEntry(
                    4L,
                    "Mom",
                    "+14155550002",
                    CommunicateCallType.Incoming,
                    FIXED_NOW_MS - 4_000L,
                    45L,
                ),
            )
        val favorites = CommunicateCarAvatars.frequentContacts(entries)
        assertEquals(2, favorites.size)
        assertEquals("Mom", favorites.first().displayName)
    }

    private companion object {
        const val FIXED_NOW_MS = 1_760_000_000_000L
    }
}
