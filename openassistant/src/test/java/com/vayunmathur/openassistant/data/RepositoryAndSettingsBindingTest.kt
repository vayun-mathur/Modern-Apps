package com.vayunmathur.openassistant.data

import android.app.Application
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.openassistant.Route
import com.vayunmathur.openassistant.ui.SettingsPage
import com.vayunmathur.openassistant.platform.AssistantViewModel
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(qualifiers = "w411dp-h2000dp")
class RepositoryAndSettingsBindingTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val memory = Memory("lives in Lisbon", id = 8L)
    private val deleted = mutableListOf<Memory>()

    @BeforeTest fun setUp() {
        FakeAndroidKeyStore.install()
        deleted.clear()
    }

    @Test fun repositoryDelegatesToDaos() {
        val repo = OpenAssistantRepository.get(app)
        // Flow getters build DAO flows without opening the encrypted database.
        assertNotNull(repo.conversationsFlow())
        assertNotNull(repo.conversationByIdFlow(1L))
        assertNotNull(repo.messagesForConversationFlow(1L))
        assertNotNull(repo.memoriesFlow())
        assertNotNull(repo.conversationDaoRef)
        assertNotNull(repo.messageDaoRef)
        assertNotNull(repo.memoryDaoRef)
        // Verify repository CRUD methods delegate cleanly to the Room DAOs.
        runBlocking {
            val convId = repo.upsertConversation(Conversation("delegation"))
            val conv = assertNotNull(repo.getConversation(convId))
            assertEquals("delegation", conv.title)

            val msgId = repo.upsertMessage(Message(convId, "x", "user"))
            assertEquals("x", repo.getMessage(msgId)?.text)
            assertTrue(repo.getMessagesForConversation(convId).any { it.id == msgId })

            val memId = repo.upsertMemory(Memory("likes coffee"))
            assertTrue(repo.getAllMemories().any { it.id == memId })

            repo.deleteMessage(Message(convId, "x", "user", id = msgId))
            repo.deleteMessageById(msgId)
            repo.deleteMemory(Memory("likes coffee", id = memId))
            repo.deleteMemoryById(memId)
            repo.deleteConversation(conv)
        }
    }

    @Test fun settingsPageEditsPromptDeletesMemoryAndResets() {
        val vm = AssistantViewModel(
            app, OpenAssistantRepository.get(app),
            memoriesSource = flowOf(listOf(memory)),
            memoryDeleter = { deleted += it },
        )
        Shadows.shadowOf(app).clearStartedServices()
        val stack = NavBackStack(arrayOf<Route>(Route.ConversationPage(1L), Route.SettingsPage))
        rule.setContent { DynamicTheme { SettingsPage(stack, vm) } }
        rule.onNodeWithText("Settings").assertExists()
        rule.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("lives in Lisbon"))
        rule.onNodeWithText("lives in Lisbon").assertExists()
        // Edit the prompt, then reset restores the default text.
        rule.onNode(hasSetTextAction()).performTextReplacement("be terse")
        rule.onNodeWithText("be terse").assertExists()
        rule.onNodeWithText("Reset to default").performClick()
        // Delete the memory via its icon button.
        rule.onNode(hasClickAction() and hasAnyDescendant(hasContentDescription("Delete")), useUnmergedTree = true)
            .performClick()
        assertEquals(listOf(memory), deleted)
        assertEquals(2, stack.backStack.size)
    }

    @Test fun prefsFallbackAndRoundTrip() = runBlocking {
        OpenAssistantPrefs.setSystemPrompt(app, "   ")
        assertEquals("", OpenAssistantPrefs.additionalPromptAwait(app))
        assertEquals(OpenAssistantPrefs.defaultSystemPrompt, OpenAssistantPrefs.systemPromptAwait(app))

        // Legacy stored copy of the full built-in prompt normalizes to empty rather than duplicating it.
        OpenAssistantPrefs.dataStore(app)
            .setString(OpenAssistantPrefs.KEY_SYSTEM_PROMPT, OpenAssistantPrefs.defaultSystemPrompt)
        assertEquals("", OpenAssistantPrefs.additionalPromptAwait(app))
        assertEquals(OpenAssistantPrefs.defaultSystemPrompt, OpenAssistantPrefs.systemPromptAwait(app))

        OpenAssistantPrefs.setSystemPrompt(app, "custom concise prompt")
        assertEquals("custom concise prompt", OpenAssistantPrefs.additionalPromptAwait(app))
        assertEquals(
            "${OpenAssistantPrefs.defaultSystemPrompt}\n\nAdditional user instructions:\ncustom concise prompt",
            OpenAssistantPrefs.systemPromptAwait(app),
        )

        OpenAssistantPrefs.resetSystemPrompt(app)
        assertEquals("", OpenAssistantPrefs.additionalPromptAwait(app))
        assertEquals(OpenAssistantPrefs.defaultSystemPrompt, OpenAssistantPrefs.systemPromptAwait(app))
    }
}
