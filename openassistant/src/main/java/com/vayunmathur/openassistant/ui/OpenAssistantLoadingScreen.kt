package com.vayunmathur.openassistant.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass.Companion.WIDTH_DP_EXPANDED_LOWER_BOUND
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.ModalDrawerSheet
import com.vayunmathur.library.ui.ModalNavigationDrawer
import com.vayunmathur.library.ui.NavigationSuiteScaffold
import com.vayunmathur.library.ui.NavigationSuiteType
import com.vayunmathur.library.ui.currentWindowAdaptiveInfo
import com.vayunmathur.library.ui.rememberDrawerState
import com.vayunmathur.openassistant.R
import kotlinx.coroutines.launch

/**
 * Startup loading screen for `Route.Loading`: keeps the chat home chrome
 * (adaptive conversation drawer, top app bar with drawer button and settings
 * action, and disabled composer bar) visible with the scaffold's pull-to-refresh
 * indicator while initial Room conversations and memories load, leaving the
 * body clean with no empty-state prompt or skeleton boxes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenAssistantLoadingScreen(
    onOpenSettings: () -> Unit = {},
    composerInsets: WindowInsets = WindowInsets.navigationBars.union(WindowInsets.ime),
) {
    val adaptiveInfo = currentWindowAdaptiveInfo()
    val navType = if (adaptiveInfo.windowSizeClass.isWidthAtLeastBreakpoint(WIDTH_DP_EXPANDED_LOWER_BOUND)) {
        NavigationSuiteType.NavigationDrawer
    } else {
        NavigationSuiteType.None
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val openConversationsDesc = stringResource(R.string.cd_open_conversations)
    val openSettingsDesc = stringResource(R.string.cd_open_settings)

    NavigationSuiteScaffold(layoutType = navType, navigationSuiteItems = {}) {
        ModalNavigationDrawer(
            drawerContent = {
                ModalDrawerSheet {
                    Column(Modifier.padding(vertical = 8.dp)) {}
                }
            },
            drawerState = drawerState,
            gesturesEnabled = navType == NavigationSuiteType.None,
        ) {
            AppScaffold(
                title = stringResource(R.string.new_conversation),
                alignment = AppBarAlignment.Center,
                navigationIcon = {
                    if (navType == NavigationSuiteType.None) {
                        IconButton(
                            onClick = { scope.launch { drawerState.open() } },
                            modifier = Modifier.semantics { contentDescription = openConversationsDesc },
                        ) { IconMenu() }
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.semantics { contentDescription = openSettingsDesc },
                    ) { IconSettings() }
                },
                bottomBar = {
                    Box(
                        modifier = Modifier.fillMaxWidth().windowInsetsPadding(composerInsets),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatInput(
                            modifier = Modifier.widthIn(max = DesktopContentMaxWidth),
                            inputText = "",
                            onTextChange = {},
                            selectedImageUris = emptyList(),
                            isRecording = false,
                            onAddImage = {},
                            onRecord = {},
                            onSend = {},
                            onCancelMedia = {},
                            onRemoveImage = {},
                            enabled = false,
                        )
                    }
                },
                isRefreshing = true,
                refreshEnabled = false,
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding))
            }
        }
    }
}
