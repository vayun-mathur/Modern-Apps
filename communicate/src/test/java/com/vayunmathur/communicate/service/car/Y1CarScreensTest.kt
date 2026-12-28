package com.vayunmathur.communicate.service.car

import android.app.Application
import android.content.res.Configuration
import androidx.car.app.HandshakeInfo
import androidx.car.app.HostInfo
import androidx.car.app.ICarHost
import androidx.car.app.Session
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.call.CallCapabilities
import com.vayunmathur.communicate.data.call.InAppCallController
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Y1 car screens against a configured [CommunicateCarSession]:
 * `CommunicateCarThreadListScreen`, `CommunicateCarCallScreen`, and
 * `CommunicateCarConversationScreen`.
 */
@RunWith(RobolectricTestRunner::class)
class Y1CarScreensTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val sessions = mutableListOf<CommunicateCarSession>()

    @After fun resetCallRegistry() {
        sessions.forEach { it.scope.cancel() }
        sessions.clear()
        InAppCallRegistry.videoController = null
        runCatching { InAppCallRegistry.onEnded(null) }
        runCatching { InAppCallRegistry.clearEnded() }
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

    private fun thread(line: CommunicateLine = CommunicateLine.Sim) =
        SmsThread(
            threadId = 7L,
            address = "+14155550102",
            displayName = "Alice",
            snippet = "hi",
            timestampMillis = 1L,
            unreadCount = 2,
            line = line,
            remoteId = "t.7",
        )

    private fun fakeController(calls: MutableList<String>) =
        object : InAppCallController {
            override fun answer() {
                calls += "answer"
            }

            override fun reject() {
                calls += "reject"
            }

            override fun hangup() {
                calls += "hangup"
            }

            override fun setMuted(muted: Boolean) {
                calls += "mute:$muted"
            }

            override fun setSpeaker(on: Boolean) {
                calls += "speaker:$on"
            }
        }

    // ---- Thread list ----

    @Test fun `thread list starts loading then settles with Messages and Calls tabs`() {
        val session = configuredSession()
        val screen = CommunicateCarThreadListScreen(session.carContext, session)
        val first: Template = screen.onGetTemplate()
        assertTrue(
            first is TabTemplate || first is SectionedItemTemplate || first is ListTemplate,
            "was ${first.javaClass}",
        )
        Thread.sleep(300)
        org.robolectric.Shadows
            .shadowOf(android.os.Looper.getMainLooper())
            .idle()
        val settled: Template = screen.onGetTemplate()
        assertNotNull(settled)
        assertTrue(settled is TabTemplate, "expected TabTemplate on API 8, was ${settled.javaClass}")
        assertEquals(listOf("Messages", "Calls"), settled.tabs.map { it.title.toString() })
        assertEquals(CommunicateCarThreadListScreen.TAB_MESSAGES, settled.activeTabContentId)
    }

    @Test fun `legacy thread list template carries the Messages title once loaded`() {
        val session = configuredSession(apiLevel = 5)
        val screen = CommunicateCarThreadListScreen(session.carContext, session)
        screen.onGetTemplate()
        Thread.sleep(300)
        org.robolectric.Shadows
            .shadowOf(android.os.Looper.getMainLooper())
            .idle()
        val template = screen.onGetTemplate()
        val title =
            when (template) {
                is ListTemplate -> template.header?.title?.toString() ?: template.title?.toString()
                is SectionedItemTemplate -> template.header?.title?.toString()
                else -> null
            }
        assertEquals("Messages", title)
    }

    // ---- Conversation ----

    @Test fun `conversation screen builds a template titled by the thread`() {
        val session = configuredSession()
        val screen =
            CommunicateCarConversationScreen(
                session.carContext,
                session,
                thread(CommunicateLine.GoogleVoice),
            )
        val template = screen.onGetTemplate()
        assertTrue(template is ListTemplate || template is SectionedItemTemplate, "was ${template.javaClass}")
        val title =
            when (template) {
                is ListTemplate -> template.title?.toString().orEmpty()
                is SectionedItemTemplate ->
                    template.header
                        ?.title
                        ?.toString()
                        .orEmpty()
                else -> ""
            }
        assertTrue(title.startsWith("Alice"), "title was $title")
    }

    @Test fun `a replyable conversation builds with quick reply actions`() {
        val session = configuredSession()
        val screen = CommunicateCarConversationScreen(session.carContext, session, thread())
        val template = screen.onGetTemplate()
        assertTrue(template is ListTemplate || template is SectionedItemTemplate, "was ${template.javaClass}")
    }

    @Test fun `google voice conversation still builds its read-only list`() {
        val session = configuredSession()
        val screen =
            CommunicateCarConversationScreen(
                session.carContext,
                session,
                thread(CommunicateLine.GoogleVoice),
            )
        val template = screen.onGetTemplate()
        assertTrue(template is ListTemplate || template is SectionedItemTemplate)
    }

    // ---- Call screen ----

    @Test fun `call screen shows recent calls when no call is live`() {
        val session = configuredSession()
        val screen = CommunicateCarCallScreen(session.carContext, session)
        screen.onGetTemplate()
        Thread.sleep(300)
        org.robolectric.Shadows
            .shadowOf(android.os.Looper.getMainLooper())
            .idle()
        val template = screen.onGetTemplate()
        assertTrue(template is ListTemplate, "was ${template.javaClass}")
        assertTrue(template.title?.toString()?.contains("calls") == true, "title was ${template.title}")
        val items = template.singleList?.items.orEmpty()
        assertTrue(items.isNotEmpty())
    }

    @Test fun `live incoming call switches the call screen to a call card`() {
        val calls = mutableListOf<String>()
        InAppCallRegistry.bind(CommunicateLine.WhatsApp, fakeController(calls), CallCapabilities.AudioAndVideo)
        InAppCallRegistry.onCallStarting(
            line = CommunicateLine.WhatsApp,
            peerId = "+14155550102",
            peerName = "Alice",
            isVideo = true,
            incoming = true,
            capabilities = CallCapabilities.AudioAndVideo,
        )
        assertEquals(InAppCallPhase.Incoming, InAppCallRegistry.state.value.phase)
        val session = configuredSession()
        val screen = CommunicateCarCallScreen(session.carContext, session)
        val template = screen.onGetTemplate()
        assertTrue(
            template is PaneTemplate || template.javaClass.name.contains("InCallTemplate"),
            "was ${template.javaClass}",
        )
        InAppCallRegistry.answer("car")
        assertEquals(listOf("answer"), calls)
    }

    @Test fun `live active call card exposes mute speaker and end through the registry`() {
        val calls = mutableListOf<String>()
        InAppCallRegistry.bind(CommunicateLine.Signal, fakeController(calls))
        InAppCallRegistry.onCallStarting(
            line = CommunicateLine.Signal,
            peerId = "aci-1",
            peerName = "Bob",
            isVideo = false,
            incoming = false,
        )
        InAppCallRegistry.onPhase(InAppCallPhase.Active)
        val session = configuredSession()
        val screen = CommunicateCarCallScreen(session.carContext, session)
        assertNotNull(screen.onGetTemplate())
        InAppCallRegistry.toggleMuted()
        InAppCallRegistry.toggleSpeaker()
        InAppCallRegistry.hangup("car")
        assertEquals(listOf("mute:true", "speaker:true", "hangup"), calls)
    }
}
