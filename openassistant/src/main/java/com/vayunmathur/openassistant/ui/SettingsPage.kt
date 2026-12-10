package com.vayunmathur.openassistant.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.openassistant.Route
import com.vayunmathur.openassistant.data.Memory
import com.vayunmathur.openassistant.platform.AssistantViewModel
import com.vayunmathur.openassistant.util.InferenceService
import kotlinx.coroutines.launch

/** Binds [AssistantViewModel] and the nav back stack to the stateless [SettingsScreen]. */
@Composable
fun SettingsPage(backStack: NavBackStack<Route>, viewModel: AssistantViewModel) {
    val memories by viewModel.memories.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ds = remember(context) { DataStoreUtils.getInstance(context) }

    var userEdited by remember { mutableStateOf(false) }
    var systemPrompt by remember {
        mutableStateOf(
            ds.getString(InferenceService.KEY_SYSTEM_PROMPT)
                ?: InferenceService.DEFAULT_SYSTEM_PROMPT
        )
    }

    LaunchedEffect(ds) {
        val persisted = ds.getStringAwait(InferenceService.KEY_SYSTEM_PROMPT)
        if (!userEdited && persisted != null) {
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
                scope.launch { ds.setString(InferenceService.KEY_SYSTEM_PROMPT, prompt) }
            }
            override fun resetSystemPrompt() {
                userEdited = true
                systemPrompt = InferenceService.DEFAULT_SYSTEM_PROMPT
                scope.launch {
                    ds.setString(
                        InferenceService.KEY_SYSTEM_PROMPT,
                        InferenceService.DEFAULT_SYSTEM_PROMPT
                    )
                }
            }
        },
    )
}


