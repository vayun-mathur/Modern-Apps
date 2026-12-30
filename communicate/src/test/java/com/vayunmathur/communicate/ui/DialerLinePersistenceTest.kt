package com.vayunmathur.communicate.ui

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.provider.ContactsContract
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.data.FakeContactsProvider
import com.vayunmathur.communicate.data.FakeContactsState
import com.vayunmathur.communicate.data.LineChoice
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceSession
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowRoleManager
import org.robolectric.shadows.ShadowSubscriptionManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Dialer line selection persistence and data-only SIM hiding across restarts (issue #1052).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DialerLinePersistenceTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun setUp() {
        FakeContactsState.reset()
        Robolectric.setupContentProvider(FakeContactsProvider::class.java, ContactsContract.AUTHORITY)
        shadowOf(context).grantPermissions(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
        )
        val roleShadow = Shadow.extract<ShadowRoleManager>(context.getSystemService(RoleManager::class.java))
        roleShadow.addHeldRole(RoleManager.ROLE_DIALER)
        roleShadow.addAvailableRole(RoleManager.ROLE_DIALER)
        runBlocking {
            CommunicatePrefs.get(context).setDialerSelectedLineKey(null)
            GoogleVoiceSession.get(context).signOut()
        }
    }

    @AfterTest
    fun tearDown() {
        runBlocking {
            CommunicatePrefs.get(context).setDialerSelectedLineKey(null)
            GoogleVoiceSession.get(context).signOut()
        }
        val roleShadow = Shadow.extract<ShadowRoleManager>(context.getSystemService(RoleManager::class.java))
        roleShadow.removeHeldRole(RoleManager.ROLE_DIALER)
    }

    private fun subInfo(
        subId: Int,
        slot: Int,
        display: String,
        number: String?,
    ): SubscriptionInfo =
        ShadowSubscriptionManager.SubscriptionInfoBuilder
            .newBuilder()
            .setId(subId)
            .setSimSlotIndex(slot)
            .setDisplayName(display)
            .apply { number?.let { setNumber(it) } }
            .buildSubscriptionInfo()

    private fun waitForText(
        text: String,
        timeoutMs: Long = 10_000,
    ) {
        rule.waitUntil(timeoutMs) {
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `resolveDialerLineChoice respects local then persisted then GoogleVoice then first`() {
        val work = LineChoice.Sim(1, "Work")
        val mint = LineChoice.Sim(2, "Mint")
        val gv = LineChoice.GoogleVoice
        val choices = listOf(work, mint, gv)

        assertNull(resolveDialerLineChoice(emptyList(), null, null))
        assertEquals(gv, resolveDialerLineChoice(choices, null, null))
        assertEquals(work, resolveDialerLineChoice(listOf(work, mint), null, null))
        // Persisted SIM choice is NOT overridden by Google Voice.
        assertEquals(mint, resolveDialerLineChoice(choices, null, "sim:2"))
        // Local tap overrides stale persisted key immediately.
        assertEquals(work, resolveDialerLineChoice(choices, "sim:1", "sim:2"))
        // Removed/missing persisted SIM falls back to Google Voice, then first choice.
        assertEquals(gv, resolveDialerLineChoice(choices, null, "sim:99"))
        assertEquals(work, resolveDialerLineChoice(listOf(work, mint), null, "sim:99"))
    }

    @Test
    fun `dialer hides data-only SIM and remembers selected SIM across restart with GV signed in`() {
        val sm = context.getSystemService(SubscriptionManager::class.java)!!
        shadowOf(sm).setReadPhoneNumbersPermission(true)
        shadowOf(sm).setPhoneNumber(1, "")
        shadowOf(sm).setPhoneNumber(2, "+14155550199")
        shadowOf(sm).setActiveSubscriptionInfoList(
            listOf(
                subInfo(subId = 1, slot = 0, display = "MA Project", number = ""),
                subInfo(subId = 2, slot = 1, display = "Mint", number = "+14155550199"),
            ),
        )
        runBlocking {
            GoogleVoiceSession.get(context).save(
                cookieHeader = "SAPISID=abc123; other=1",
                apiKey = "key-1",
                authUser = "0",
            )
        }

        var generation by mutableIntStateOf(0)
        rule.setContent {
            key(generation) {
                DialerScreen()
            }
        }

        // Default with no saved preference selects Google Voice.
        waitForText("Google Voice")
        rule.onNodeWithText("Google Voice").performClick()
        rule.waitForIdle()

        // Data-only MA Project SIM is hidden; Mint is offered.
        rule.onNodeWithText("MA Project").assertDoesNotExist()
        rule.onNodeWithText("Mint").assertIsDisplayed().performClick()
        rule.waitForIdle()

        // Selection is persisted to CommunicatePrefs.
        rule.waitUntil(10_000) {
            runBlocking { CommunicatePrefs.get(context).dialerSelectedLineKeyAwait() } == "sim:2"
        }

        // Simulate a full restart / new composition (rememberSaveable state cleared).
        generation++
        rule.waitForIdle()

        // Mint stays selected and is NOT clobbered back to Google Voice.
        waitForText("Mint")
        rule.onNodeWithText("Mint").assertIsDisplayed()
        rule.onNodeWithText("Google Voice").assertDoesNotExist()
    }
}
