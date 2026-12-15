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
import com.vayunmathur.openassistant.domain.WakeWordState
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
    // Live from the prefs store: the voice-interaction service persists the
    // detector state asynchronously, so the toggle's status line must follow
    // the flow rather than a one-shot snapshot.
    val wakeWordEnabled by OpenAssistantPrefs.wakeWordEnabledFlow(context)
        .collectAsState(initial = OpenAssistantPrefs.wakeWordEnabledSnapshot(context))
    val wakeWordStateName by OpenAssistantPrefs.wakeWordStateFlow(context)
        .collectAsState(initial = OpenAssistantPrefs.wakeWordStateSnapshot(context) ?: "")
    // "Off" follows the toggle itself; the persisted detector state only
    // means something while the opt-in is on.
    val wakeWordState =
        if (!wakeWordEnabled) {
            WakeWordState.DISABLED
        } else {
            WakeWordState.fromStored(wakeWordStateName)
        }

    LaunchedEffect(context) {
        val persisted = OpenAssistantPrefs.systemPromptAwait(context)
        if (!userEdited) {
            systemPrompt = persisted
        }
    }

    SettingsScreen(
        state = SettingsUiState(
            memories = memories,
            systemPrompt = systemPrompt,
            wakeWordEnabled = wakeWordEnabled,
            wakeWordState = wakeWordState,
        ),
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

            override fun setWakeWordEnabled(enabled: Boolean) {
                viewModel.setWakeWordEnabled(enabled)
            }

            override fun enrollWakeWord() {
                // Prefer the framework enroll intent (it carries the
                // keyphrase/locale the detector was created with); when
                // the platform has not picked this app up as the
                // enrollment application it comes back null, and the
                // enrollment screen is opened directly — its store
                // attempt then surfaces the platform's answer honestly.
                val enrollIntent =
                    com.vayunmathur.openassistant.service.WakeWordController.createEnrollIntent()
                if (enrollIntent != null) {
                    runCatching {
                        androidx.core.content.ContextCompat.startForegroundService(context, enrollIntent)
                    }.onFailure {
                        context.startActivity(
                            android.content.Intent(
                                context,
                                KeyphraseEnrollmentActivity::class.java,
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                } else {
                    context.startActivity(
                        android.content.Intent(
                            context,
                            KeyphraseEnrollmentActivity::class.java,
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
        },
    )
}
