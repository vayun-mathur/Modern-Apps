package com.vayunmathur.securemail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.platform.MailViewModel
import com.vayunmathur.securemail.platform.deleteForever
import com.vayunmathur.securemail.platform.moveTo
import com.vayunmathur.securemail.platform.moveToTrash
import com.vayunmathur.securemail.platform.restoreFromTrash
import com.vayunmathur.securemail.platform.setRead
import com.vayunmathur.securemail.ui.FolderActions
import com.vayunmathur.securemail.ui.MailBottomBar
import com.vayunmathur.securemail.ui.composerEntry
import com.vayunmathur.securemail.ui.currentTab
import com.vayunmathur.securemail.ui.mainEntries
import com.vayunmathur.securemail.ui.outEntry
import com.vayunmathur.securemail.ui.resolvedGateTarget
import com.vayunmathur.securemail.ui.resolvedRoot
import com.vayunmathur.securemail.ui.selectTab

@Composable
fun Navigation(
    viewModel: MailViewModel,
    initialRoute: Route? = null,
    onConsumeInitialRoute: () -> Unit = {},
) {
    val state = viewModel.state
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val outbox by viewModel.outboxCount.collectAsState(0)

    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { resolvedRoot(state) },
    )

    LaunchedEffect(hasLoaded, state.onboarded, state.locked) {
        if (!hasLoaded) return@LaunchedEffect
        val target = resolvedGateTarget(state, backStack.last()) ?: return@LaunchedEffect
        if (backStack.last() != target) backStack.reset(target)
    }

    LaunchedEffect(hasLoaded, initialRoute, state.locked, backStack) {
        val readyForDeepLink = hasLoaded && !state.locked && backStack.last() != Route.Loading
        if (readyForDeepLink && initialRoute != null) {
            backStack.add(initialRoute)
            onConsumeInitialRoute()
        }
    }

    val folderActions = remember(viewModel, backStack) {
        FolderActions(
            onOpen = { backStack.pushOrReplace(Route.Reader(it)) },
            onCompose = { backStack.add(Route.Composer()) },
            onSetRead = viewModel::setRead,
            onTrash = viewModel::moveToTrash,
            onMoveTo = viewModel::moveTo,
            onRestore = viewModel::restoreFromTrash,
            onDeleteForever = viewModel::deleteForever,
            onEmptyTrash = viewModel::emptyTrash,
            onConsumeMessage = viewModel::dismissMessages,
            onRetry = viewModel::refresh,
            onRequestDeleteForever = { ids, emptyTrash ->
                backStack.add(Route.DeleteForeverDialog(ids, emptyTrash))
            },
        )
    }

    MainNavigation(
        backStack,
        bottomBar = {
            currentTab(backStack.last())?.let { tab ->
                MailBottomBar(selected = tab, outboxCount = outbox) { selectTab(it, backStack) }
            }
        },
    ) {
        mainEntries(viewModel, backStack, state, folderActions, context)
        composerEntry(viewModel, backStack)
        outEntry(viewModel, backStack)
    }
}
