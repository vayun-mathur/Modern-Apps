package com.vayunmathur.openassistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.openassistant.platform.AssistantViewModel
import com.vayunmathur.openassistant.ui.LiteRTChatUi
import com.vayunmathur.openassistant.ui.OpenAssistantLoadingScreen
import com.vayunmathur.openassistant.ui.SettingsPage

@Composable
fun Navigation(assistantViewModel: AssistantViewModel) {
    // Keep conversations and memories subscribed during Route.Loading so Room
    // emits their initial snapshots before resolving to ConversationPage(0).
    assistantViewModel.conversations.collectAsState()
    assistantViewModel.memories.collectAsState()
    val hasLoaded by assistantViewModel.hasLoaded.collectAsState()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.ConversationPage(0) },
    )
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            OpenAssistantLoadingScreen(
                onOpenSettings = { backStack.add(Route.SettingsPage) },
            )
        }
        // The chat column is the list pane: its NavigationSuite drawer is permanent on
        // Expanded, and settings renders beside it as the detail pane.
        entry<Route.ConversationPage>(metadata = ListPage()) {
            LiteRTChatUi(backStack, it.id, assistantViewModel)
        }
        entry<Route.SettingsPage>(metadata = ListDetailPage()) {
            SettingsPage(backStack, assistantViewModel)
        }
    }
}
