package com.vayunmathur.openassistant.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.openassistant.Route
import com.vayunmathur.openassistant.data.Memory
import com.vayunmathur.openassistant.data.OpenAssistantPrefs
import com.vayunmathur.openassistant.platform.AssistantViewModel

/** Binds [AssistantViewModel] and the nav back stack to the stateless [SettingsScreen]. */
@Composable
fun SettingsPage(backStack: NavBackStack<Route>, viewModel: AssistantViewModel) {
    val memories by viewModel.memories.collectAsState()
    val context = LocalContext.current

    var userEdited by rememberSaveable { mutableStateOf(false) }
    var systemPrompt by rememberSaveable {
        mutableStateOf(OpenAssistantPrefs.systemPromptSnapshot(context))
    }

    LaunchedEffect(context) {
        val persisted = OpenAssistantPrefs.systemPromptAwait(context)
        if (!userEdited) {
            systemPrompt = persisted
        }
    }

    SettingsScreen(
        state = SettingsUiState(memories = memories, systemPrompt = systemPrompt),
        actions = object : SettingsActions {
            override fun back() = backStack.pop()

            override fun deleteMemory(memory: Memory) = viewModel.deleteMemory(memory)

            override fun setSystemPrompt(prompt: String) {
                userEdited = true
                systemPrompt = prompt
                viewModel.saveSystemPrompt(prompt)
            }

            override fun resetSystemPrompt() {
                userEdited = true
                systemPrompt = OpenAssistantPrefs.defaultSystemPrompt
                viewModel.saveSystemPrompt(OpenAssistantPrefs.defaultSystemPrompt)
            }
        },
    )
}
