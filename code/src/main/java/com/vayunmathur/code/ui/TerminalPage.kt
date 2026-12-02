package com.vayunmathur.code.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.R
import com.vayunmathur.code.Route
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.clearTerminal
import com.vayunmathur.code.platform.startTerminal
import com.vayunmathur.code.platform.terminalInterrupt
import com.vayunmathur.code.platform.terminalSend
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.library.util.NavBackStack

/**
 * A line-based terminal scoped to the open project. Scrollback above, a monospace input with
 * Run/Stop below. Not a PTY: no ANSI colours or full-screen apps, system `sh`/toybox only, and
 * only the granted external-storage tree is reachable (see [com.vayunmathur.code.platform.TerminalSession]).
 */
@Composable
fun TerminalPage(viewModel: EditorViewModel, backStack: NavBackStack<Route>) {
    val hasFolder = viewModel.rootName != null

    LaunchedEffect(Unit) { if (hasFolder) viewModel.startTerminal() }

    AppScaffold(
        title = stringResource(R.string.terminal),
        backStack = backStack,
        actions = {
            IconButton(onClick = { viewModel.terminalInterrupt() }, enabled = hasFolder) { IconStop() }
            IconButton(onClick = { viewModel.clearTerminal() }) { IconDelete() }
        },
    ) { padding ->
        TerminalContent(
            lines = viewModel.terminalLines,
            hasFolder = hasFolder,
            onRun = { viewModel.terminalSend(it) },
            modifier = Modifier.padding(padding).fillMaxSize(),
        )
    }
}
