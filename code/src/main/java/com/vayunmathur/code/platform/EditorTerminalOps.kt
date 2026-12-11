package com.vayunmathur.code.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.code.R
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private const val TERMINAL_OPS_TAG = "EditorTerminalOps"
internal const val TERMINAL_SCROLLBACK = 2000

/** Starts a shell in the open project directory off the main thread if one isn't already running. */
fun EditorViewModel.startTerminal() {
    if (terminal != null || terminalStartJob?.isActive == true) return
    val dir = rootDir ?: return
    terminalStartJob =
        viewModelScope.launch {
            // Clear the session reference when its shell exits, otherwise startTerminal keeps
            // early-returning on the dead session and every later command is silently swallowed
            // by a process that no longer exists. The identity check keeps a stale exit from a
            // killed session (see terminalInterrupt) from clearing its replacement.
            var session: TerminalSession? = null
            val started =
                try {
                    withContext(Dispatchers.IO) {
                        TerminalSession(
                            dir = dir,
                            onLine = { line -> appendTerminalLine(line) },
                            onExit = {
                                if (terminal === session) {
                                    terminal = null
                                    terminalRunning = false
                                }
                            },
                            onError = {
                                val message = context.getString(R.string.error_terminal_write)
                                appendTerminalLine(message)
                                AppMessages.show(message)
                            },
                        ).also { session = it }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.error(TERMINAL_OPS_TAG, "Could not start shell", e)
                    val message = "Could not start shell: ${e.message}"
                    appendTerminalLine(message)
                    AppMessages.show(message)
                    pendingTerminalCommands.clear()
                    return@launch
                } catch (e: SecurityException) {
                    Log.error(TERMINAL_OPS_TAG, "Permission denied starting shell", e)
                    val message = "Could not start shell: ${e.message}"
                    appendTerminalLine(message)
                    AppMessages.show(message)
                    pendingTerminalCommands.clear()
                    return@launch
                }
            if (rootDir != dir) {
                started.close()
                pendingTerminalCommands.clear()
                return@launch
            }
            terminal = started
            terminalRunning = true
            while (pendingTerminalCommands.isNotEmpty()) {
                started.send(pendingTerminalCommands.removeFirst())
            }
        }
}

fun EditorViewModel.terminalSend(command: String) {
    appendTerminalLine("$ $command")
    val active = terminal
    if (active != null) {
        active.send(command)
        return
    }
    if (rootDir != null) {
        pendingTerminalCommands.addLast(command)
        startTerminal()
    }
}

/** Line-based shells can't deliver a real SIGINT, so "stop" kills and restarts the shell. */
fun EditorViewModel.terminalInterrupt() {
    terminalStartJob?.cancel()
    terminalStartJob = null
    pendingTerminalCommands.clear()
    terminal?.close()
    terminal = null
    terminalRunning = false
    appendTerminalLine("^C")
    startTerminal()
}

fun EditorViewModel.clearTerminal() {
    terminalLines.clear()
}

internal fun EditorViewModel.appendTerminalLine(line: String) {
    terminalLines.add(line)
    while (terminalLines.size > TERMINAL_SCROLLBACK) terminalLines.removeAt(0)
}
