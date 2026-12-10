package com.vayunmathur.openassistant.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.openassistant.Navigation
import com.vayunmathur.openassistant.data.Conversation
import com.vayunmathur.openassistant.data.Memory
import com.vayunmathur.openassistant.data.Message
import com.vayunmathur.openassistant.data.OpenAssistantRepository
import com.vayunmathur.openassistant.platform.AssistantViewModel
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class OpenAssistantLoadingScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun loadingScreenShowsHomeChromeWithoutEmptyState() {
        var openedSettings = false
        rule.setContent {
            DynamicTheme {
                OpenAssistantLoadingScreen(onOpenSettings = { openedSettings = true })
            }
        }
        rule.onNodeWithText("New Conversation").assertIsDisplayed()
        rule.onNodeWithText("Ask anything").assertDoesNotExist()
        rule.onNodeWithText("No memories yet.").assertDoesNotExist()
        rule.onNode(
            hasClickAction() and hasAnyDescendant(hasContentDescription("Menu")),
            useUnmergedTree = true,
        ).assertExists()
        rule.onNode(
            hasClickAction() and hasAnyDescendant(hasContentDescription("Settings")),
            useUnmergedTree = true,
        ).performClick()
        assertTrue(openedSettings)
    }

    @Test
    fun navigationHoldsLoadingUntilConversationsAndMemoriesEmitEvenWhenEmpty() {
        FakeAndroidKeyStore.install()
        val conversationsFlow = MutableSharedFlow<List<Conversation>>(replay = 1)
        val memoriesFlow = MutableSharedFlow<List<Memory>>(replay = 1)
        val vm = AssistantViewModel(
            app,
            OpenAssistantRepository.get(app),
            conversationsSource = conversationsFlow,
            memoriesSource = memoriesFlow,
            messagesSource = { MutableStateFlow(emptyList<Message>()) },
            conversationSource = { flowOf(null) },
        )
        Shadows.shadowOf(app).clearStartedServices()

        rule.setContent { DynamicTheme { Navigation(vm) } }
        rule.waitForIdle()

        assertFalse(vm.hasLoaded.value)
        rule.onNodeWithText("New Conversation").assertIsDisplayed()
        rule.onNodeWithText("Ask anything").assertDoesNotExist()

        conversationsFlow.tryEmit(emptyList())
        rule.waitForIdle()
        assertFalse(vm.hasLoaded.value)
        rule.onNodeWithText("Ask anything").assertDoesNotExist()

        memoriesFlow.tryEmit(emptyList())
        rule.waitUntil(timeoutMillis = 5_000) { vm.hasLoaded.value }
        rule.waitForIdle()

        assertTrue(vm.hasLoaded.value)
        rule.onNodeWithText("Ask anything").assertIsDisplayed()
    }
}
