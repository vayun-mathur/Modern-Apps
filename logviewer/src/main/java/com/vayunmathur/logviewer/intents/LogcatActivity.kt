package com.vayunmathur.logviewer.intents

import android.content.Context
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogDocument
import com.vayunmathur.logviewer.domain.LogLevel
import com.vayunmathur.logviewer.platform.LogLoadResult
import com.vayunmathur.logviewer.platform.LogViewerController
import com.vayunmathur.logviewer.platform.LogViewerViewModel
import com.vayunmathur.logviewer.platform.LogcatFilters
import com.vayunmathur.logviewer.platform.LogcatReader
import com.vayunmathur.logviewer.ui.LogViewerPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/**
 * Shows the device log, or one app's slice of it.
 *
 * Reached through `ACTION_LOGCAT` and `ACTION_PKG_LOGCAT`, both guarded by
 * `com.vayunmathur.logviewer.SHOW_LOGCAT` (signature|privileged), so only another privileged app
 * signed with the same key can open it. There is no launcher entry: the log is something another
 * system surface sends the user to, not something to browse to.
 *
 * Changing a filter re-reads the log in this same window; the active filters live in the
 * ViewModel, so they survive rotation.
 */
class LogcatActivity : MaActivity() {
    private val viewModel: LogViewerViewModel by viewModels()

    // One instance, not one per recomposition of setContent's lambda.
    private val actions by lazy { Actions() }

    private var targetPackage: String? = null

    override fun onCreateBeforeContent() {
        val launchRequest = LogViewerIntents.parseLogcatIntent(intent)
        if (launchRequest == null) {
            viewModel.start(
                loader = { LogLoadResult.Unavailable() },
                chrome = { LogViewerViewModel.Chrome() },
            )
            return
        }
        // Set by the framework for ACTION_PKG_LOGCAT, and by the error report's "Show log" button.
        targetPackage = launchRequest.targetPackage

        val initial =
            viewModel.savedLogcatFilters()
                ?: LogcatFilters(LogcatReader.DEFAULT_BUFFERS, LogLevel.Verbose, filterRegex = "")
        viewModel.start(loader = loader(initial), chrome = chrome(initial))
    }

    @Composable
    override fun Content() {
        LogViewerPage(
            viewModel = viewModel,
            actions = actions,
            onFinish = { finishAndRemoveTask() },
        )
    }

    private fun loader(filters: LogcatFilters): suspend () -> LogLoadResult {
        val context: Context = applicationContext
        val request =
            LogcatReader.Request(
                targetPackage = targetPackage,
                buffers = filters.buffers,
                level = filters.level,
                filterRegex = filters.filterRegex,
            )
        return { runInterruptible(Dispatchers.IO) { LogcatReader.read(context, request) } }
    }

    private fun chrome(filters: LogcatFilters): suspend (LogDocument) -> LogViewerViewModel.Chrome =
        {
            LogViewerViewModel.Chrome(logcat = filters)
        }

    private fun reload(edit: LogcatFilters.() -> LogcatFilters) {
        val current = viewModel.state.value.logcat ?: return
        val next = current.edit()
        if (next == current) return
        viewModel.reload(next, loader(next), chrome(next))
    }

    private inner class Actions : LogViewerController(this@LogcatActivity, viewModel) {
        override fun setBuffers(buffers: List<String>) = reload { copy(buffers = buffers) }

        override fun setLevel(level: LogLevel) = reload { copy(level = level) }

        override fun setFilter(regex: String) {
            // Keep the current log and filter when the new one cannot compile: reloading
            // would replace a good log with a failed load over a typo.
            if (!LogcatReader.isValidFilterRegex(regex)) {
                AppMessages.show(getString(R.string.error_invalid_filter_regex))
                return
            }
            reload { copy(filterRegex = regex) }
        }
    }
}
